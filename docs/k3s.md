# Hyper-V / K3s 第一阶段实验

起点是一台或多台 Hyper-V Linux 虚拟机组成的 K3s 实验集群。在构建机上使用 Java 21、Maven 3.9 和可以构建 Linux 镜像的 Docker。在 K3s **server 虚拟机**上使用 Bash、curl、openssl、python3，并准备项目源码。命令中的 `k` 使用这台虚拟机自己的 K3s kubeconfig。所有资源都位于 `roundbook` 命名空间。

## 1 · 认识资源，确认目标集群

| 资源或字段 | 在本项目里负责什么 | 可以观察什么 |
| --- | --- | --- |
| Namespace | 为本次实验提供名称范围 | 同一命名空间内可用短服务名 |
| ConfigMap | 保存 JDBC 地址、库名、服务地址等普通配置 | 键名映射到各容器的环境变量 |
| Secret | 单独保存 MySQL 管理口令、应用口令和 Redis 口令 | Pod 只引用需要的键。stringData 文件含明文 |
| Deployment | 为四个组件各维持一个 Pod | 删除 Pod 后会产生新 Pod；MySQL 使用 Recreate 和单副本 |
| ClusterIP Service | 为每个组件提供稳定 DNS 名与端口 | selector 匹配就绪 Pod，在 EndpointSlice 中看到端点 |
| PVC / PV | MySQL 挂载 2 GiB 的 local-path 卷 | Pod 更换、卷仍在时记录保留。卷绑定节点，节点丢失需依靠备份恢复 |
| 三类探针 | startup 给慢启动留出时间；readiness 决定流量端点；liveness 触发异常容器重启 | card 就绪检查含数据库；desk 就绪检查允许缓存降级 |
| requests / limits | requests 供调度器计算容量；limits 约束容器使用量 | CPU 受限可出现节流，内存超限可出现 OOMKilled |

在 server 虚拟机的 Bash 中定义函数。每次打开新的 Bash 终端都先执行第一行。

```bash
k() { sudo k3s kubectl "$@"; }
k config current-context
k get nodes -o wide
k get nodes -L kubernetes.io/arch
k get storageclass local-path
k get namespace roundbook --ignore-not-found
```

**验收**　节点地址与自己的 Hyper-V 虚拟机一致，计划调度的节点为 Ready，存在 local-path。下文镜像构建按常见的 amd64 虚拟机编写；若节点显示 arm64，请改为 linux/arm64。首次练习应使用未被其他项目占用的 roundbook 命名空间。四个容器合计请求 450m CPU 和 736Mi 内存，节点还需为 K3s、系统和启动峰值预留容量。

## 2 · 构建镜像，送进每个可调度节点

在**构建机的项目根目录**执行。以下命令同时适用于 PowerShell 和 Bash。先按 README 确认测试通过。

```text
mvn verify
docker build --platform linux/amd64 --build-arg SERVICE=card-service -t docker.io/roundbook/card-service:1.1.0 .
docker build --platform linux/amd64 --build-arg SERVICE=desk-service -t docker.io/roundbook/desk-service:1.1.0 .
docker image save -o roundbook-images.tar docker.io/roundbook/card-service:1.1.0 docker.io/roundbook/desk-service:1.1.0
```

将 tar 发到**每个可调度节点**。例如把下一行的 VM_USER、VM_IP 改成实际 Linux 用户和地址。在 server 上还需一份 k8s 目录，建议放到 ~/roundbook/k8s。可在构建机运行以下命令。

```text
scp roundbook-images.tar VM_USER@VM_IP:~/
ssh VM_USER@SERVER_IP "mkdir -p ~/roundbook"
scp -r k8s VM_USER@SERVER_IP:~/roundbook/
```

在每个收到 tar 的节点上执行：

```bash
sudo k3s ctr -n k8s.io images import ~/roundbook-images.tar
sudo k3s crictl images | grep roundbook
```

**验收**　每个可调度节点都有 card-service、desk-service 两个 1.1.0 镜像。应用使用 imagePullPolicy: Never，名称必须与清单一致。MySQL 和 Redis 默认从公共镜像仓库拉取；若虚拟机离线，在可联网构建机用相同平台拉取 `mysql:8.4` 与 `redis:7.4-alpine`，用同样的 save、scp、import 流程导入这两个标签。[K3s 镜像导入说明](https://docs.k3s.io/add-ons/import-images)

## 3 · 创建命名空间、配置和凭据

以下操作均在 **server 虚拟机**上执行。写入前可用 `cat` 阅读每份公开清单。Secret 使用模板，每次新实验只生成一次口令。

```bash
cd ~/roundbook
k apply -f k8s/00-namespace.yaml
k apply -f k8s/10-config.yaml
umask 077
if [ ! -e k8s/secret.local.yaml ]; then
  sed -e "s/__MYSQL_ROOT__/$(openssl rand -hex 24)/" \
      -e "s/__MYSQL_APP__/$(openssl rand -hex 24)/" \
      -e "s/__REDIS__/$(openssl rand -hex 24)/" \
      k8s/11-secret.yaml.example > k8s/secret.local.yaml
fi
k apply -f k8s/secret.local.yaml
if [ ! -e k8s/access.local.yaml ]; then
  sed -e "s/__DESK_PASSWORD__/$(openssl rand -hex 20)/" \
      -e "s/__SERVICE_PASSWORD__/$(openssl rand -hex 24)/" \
      k8s/12-access.yaml.example > k8s/access.local.yaml
fi
k apply -f k8s/access.local.yaml
k -n roundbook describe secret roundbook-access
k -n roundbook get configmap roundbook-config
k -n roundbook describe secret roundbook-passwords
```

**验收**　ConfigMap 有 5 项，Secret 有 mysql-root、mysql-app、redis 三个非空键。roundbook-access 有登录口令和服务间口令两个键。保留权限受限的本地 Secret 文件以便重复 apply。已有 MySQL 数据卷时切勿重新随机生成口令；MySQL 镜像的初始化环境变量只在首次建库时创建账号。

## 4 · 部署数据层，先验数据库和缓存

```bash
k apply --dry-run=server -f k8s/20-storage.yaml -f k8s/30-mysql.yaml -f k8s/31-redis.yaml
k apply -f k8s/20-storage.yaml
k apply -f k8s/30-mysql.yaml
k apply -f k8s/31-redis.yaml
k -n roundbook rollout status deployment/mysql --timeout=5m
k -n roundbook rollout status deployment/redis --timeout=5m
k -n roundbook get pvc,pod,svc
k -n roundbook exec deploy/mysql -- sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u "$MYSQL_USER" "$MYSQL_DATABASE" -Nse "SELECT DATABASE(), 1"'
k -n roundbook exec deploy/redis -- redis-cli ping
```

**验收**　PVC 为 Bound，两个 Pod 均为 1/1 Ready。SQL 返回 roundbook 和 1，Redis 返回 PONG。使用 WaitForFirstConsumer 的存储类在 MySQL Pod 创建前可能显示 Pending。MySQL 将数据写入挂载点 /var/lib/mysql；Redis 是可重建的缓存，关闭 AOF 和快照。[K3s 本地卷说明](https://docs.k3s.io/add-ons/storage)

## 5 · 启动 Java 服务，观察探针和服务发现

```bash
k apply --dry-run=server -f k8s/40-card-service.yaml -f k8s/41-desk-service.yaml
k apply -f k8s/40-card-service.yaml
k apply -f k8s/41-desk-service.yaml
k -n roundbook rollout status deployment/card-service --timeout=5m
k -n roundbook rollout status deployment/desk-service --timeout=5m
k -n roundbook get deployment,svc
k -n roundbook get endpointslice -o wide
k -n roundbook describe deployment card-service
```

**验收**　四个 Deployment 的 AVAILABLE 都为 1。card-service 在 8081、desk-service 在 8080 有就绪端点。desk 通过 `http://card-service:8081` 访问卡片服务，后者通过 `mysql:3306` 访问数据库。card 的存活探针只检查进程状态，就绪探针还会验证数据库连接；数据库中断时可撤下流量，进程能继续等待恢复。[Kubernetes 探针说明](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/)

## 6 · 用一张巡检卡串起四个组件

在 server 虚拟机开启两个 Bash 终端，各自定义第 1 节的 k 函数，各运行一条 port-forward 并保持运行。默认只绑定虚拟机的回环地址。

```bash
# 终端 A
k -n roundbook port-forward svc/card-service 18081:8081
# 终端 B
k -n roundbook port-forward svc/desk-service 18080:8080
```

第三个 Bash 终端检查探针。仅在自己的终端查看 operator 登录口令，服务间口令仅供两个 Java 服务使用。已有旧版集群时，保留原数据库和缓存 Secret，单独创建上面的 roundbook-access，导入两个 1.1.0 镜像并应用新版 Java Deployment。

```bash
k() { sudo k3s kubectl "$@"; }
for port in 18081 18080; do
  for probe in liveness readiness; do
    curl -fsS "http://127.0.0.1:$port/actuator/health/$probe"; echo
  done
done
k -n roundbook get secret roundbook-access -o jsonpath='{.data.desk-password}' | base64 -d; echo
```

从 Windows 浏览器访问时，在本机 PowerShell 新开终端，执行 `ssh -N -L 18080:127.0.0.1:18080 VM_USER@SERVER_IP` 并保持连接。打开 `http://127.0.0.1:18080/`，使用 operator 和上述密码登录。创建一张巡检卡，点击两次“查询卡片”。首次显示“卡片服务”，再次显示“Redis 缓存”。复制页面中的卡片 ID。

```bash
read -rp 'Paste card UUID: ' ID
k -n roundbook exec deploy/redis -- redis-cli GET "card:$ID"
k -n roundbook exec deploy/redis -- redis-cli TTL "card:$ID"
k -n roundbook exec deploy/mysql -- sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u "$MYSQL_USER" "$MYSQL_DATABASE" -e "SELECT id,instruction FROM inspection_card"' 
curl -s -o /dev/null -w '%{http_code}\n' "http://127.0.0.1:18080/lookup/$ID"
```

**验收**　四个健康响应均为 UP。Redis 有对应内容，TTL 在 1～300 秒，MySQL 有同一 UUID 和指令。浏览器已登录时可以查回卡片，独立 curl 会话查询同一 ID 返回 401。使用不存在的 UUID 时页面显示“没有找到这张巡检卡”。下一节继续用已登录的页面做实验。

## 7 · 手动制造故障，再证明恢复

**实验 A · Redis 下线。** 在第三个终端中操作，观察缓存故障的影响。缩容后需等待旧 Pod 完全消失。

```bash
k -n roundbook scale deploy/redis --replicas=0
k -n roundbook wait --for=delete pod -l app=redis --timeout=90s
k -n roundbook get endpointslice -l kubernetes.io/service-name=redis -o wide
```

此时在浏览器用同一 ID 点击“查询卡片”，应显示“卡片服务”。观察后再恢复 Redis。

```bash
k -n roundbook scale deploy/redis --replicas=1
k -n roundbook rollout status deploy/redis --timeout=3m
```

**验收**　Redis 下线时查询仍返回 200，来源变回 card-service。恢复后新 Redis 缓存为空，查询先回源再命中；若连接尚在重建，等待几秒再重复查询。

**实验 B · 更换 MySQL Pod。** 记录旧 Pod、新 Pod 和 PVC 的 UID，清除这张卡的缓存后再从页面查询，以免缓存掩盖数据丢失。

```bash
k -n roundbook get pod -l app=mysql -o custom-columns=NAME:.metadata.name,UID:.metadata.uid
k -n roundbook get pvc mysql-data -o custom-columns=PVC:.metadata.uid,PV:.spec.volumeName
k -n roundbook rollout restart deployment/mysql
k -n roundbook rollout status deployment/mysql --timeout=5m
k -n roundbook wait --for=condition=Ready pod -l app=card-service --timeout=2m
k -n roundbook get pod -l app=mysql -o custom-columns=NAME:.metadata.name,UID:.metadata.uid
k -n roundbook get pvc mysql-data -o custom-columns=PVC:.metadata.uid,PV:.spec.volumeName
k -n roundbook exec deploy/redis -- redis-cli DEL "card:$ID"
```

**验收**　MySQL Pod UID 改变，PVC UID 和 PV 名相同，页面再次查询原 ID 时显示“卡片服务”和原卡片内容。若 port-forward 因目标 Pod 更换而断开，重新执行第 6 节对应的一条转发命令。

## 卡住时，按现象缩小范围

| 现象 | 先执行 | 根据结果处理 |
| --- | --- | --- |
| ErrImageNeverPull / ImagePullBackOff | `k -n roundbook get pods -o wide`，然后 `k -n roundbook describe pod <Pod名>` | 查 Pod 所在节点。应用镜像核对节点上的完整名称、架构和标签；公共镜像核对拉取事件或离线导入 |
| Pod Pending / PVC Pending | `k -n roundbook describe pvc mysql-data` 和 `k -n roundbook get events --sort-by=.lastTimestamp` | 核查 local-path、调度事件及节点可分配内存。WaitForFirstConsumer 需有消费 PVC 的 Pod |
| CrashLoopBackOff / OOMKilled | `k -n roundbook logs <Pod名> --previous --tail=80` 和 `k -n roundbook describe pod <Pod名>` | 看上一轮退出原因、SQL 初始化、数据库认证、探针和内存限制 |
| Running 但 0/1 Ready | `k -n roundbook describe pod <Pod名>`、`k -n roundbook logs deploy/card-service --tail=80` | 观察 readiness 失败原因，重跑第 4 节的 SELECT。旧卷账号须与对应 Secret 一致 |
| 503 或无就绪端点 | `k -n roundbook get endpointslice -l kubernetes.io/service-name=card-service -o yaml` | 查 conditions.ready、Service selector、Pod 标签、targetPort，再核对 ConfigMap 的 card-url。修正注入的环境变量后滚动重启对应 Java Deployment |
| 第二次一直回源 | `k -n roundbook exec deploy/redis -- redis-cli ping`，再执行第 6 节 TTL | PONG 后核对 desk 引用的 Redis 地址和口令、两个请求是否用同一 UUID 且相距不足 5 分钟 |

## 收尾

在两个转发终端按 Ctrl+C 即可结束访问。若想保留数据并释放算力，可以把四个 Deployment 都缩容为 0。下次先恢复 mysql 和 redis，等就绪后再恢复两个 Java 服务。

```bash
k -n roundbook scale deploy/card-service deploy/desk-service --replicas=0
k -n roundbook scale deploy/mysql deploy/redis --replicas=0
k -n roundbook get deploy,pvc
```

**验收**　四个 Deployment 副本数为 0，PVC 仍为 Bound。彻底结束实验且确认可丢弃数据后，才执行 `k delete namespace roundbook`。删除命名空间会连同 PVC 一起删除，回收策略为 Delete 的卷也会被清理。
