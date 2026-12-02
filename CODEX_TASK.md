# 第一阶段验收单

本项目根据本次对话新建。目标是在 Hyper-V 的 K3s 集群里，亲手完成两个 Java 服务、MySQL 和 Redis 的部署与排障。

| 阶段 | 交付与验收 |
| --- | --- |
| Java | Java 21 编译、两个可执行 JAR、自动化测试全绿 |
| 本机运行 | 两个独立 JVM 的 liveness 和 readiness 为 UP，经 HTTP 写入并查回同一个卡片 ID |
| 浏览器 | operator 登录后能创建、查询卡片和退出，未登录或退出后访问查询接口返回 401 |
| K3s 准备 | 节点 Ready，每个可调度节点都有与 Deployment 名称及标签完全一致的应用镜像 |
| 数据层 | MySQL 和 Redis 就绪，PVC Bound，真实 SQL 与带认证的 Redis PING 可用 |
| 服务层 | 四个 Deployment 均 Available，两个 Java Service 存在就绪端点 |
| 业务 | 同一 ID 首次查询回源，第二次命中 Redis，SQL 查到同一行 |
| 排障 | Redis 下线仍可查卡，恢复后再次命中。MySQL Pod 更换后原记录可查 |

执行命令与预期现象见 [主说明](README.md) 和 [K3s 手册](docs/k3s.md)。集群阶段由学习者执行。
