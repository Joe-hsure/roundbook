# 巡检手册查询台 · Roundbook

把一条你实际会做的巡检动作写成卡片，例如“检查磁盘写入延迟”。用同一张卡，观察请求在哪里落库、何时回源、何时命中缓存，以及 Pod 更换后什么还能保留。

前端随 desk-service 的 JAR 提供，由 Spring Security 验证账号。打开工作台后，可以创建巡检卡、按 ID 查询、查看来源和退出登录。浏览器会话保存在 desk-service 内存中；重启该 Pod 后需要重新登录。

```text
浏览器 ── 登录、建卡、查卡 ────────┐
                                    ▼
card-service :8081  ◀── HTTP ── desk-service :8080 ── Redis :6379
     │                       缓存未命中时回源           缓存 5 分钟
  MySQL :3306
     │
  mysql-data PVC
```

| 接口 | 行为 |
| --- | --- |
| `POST /cards` | 接收 `{"instruction":"Inspect disk latency"}`，返回 201、UUID 和去除首尾空白后的内容。长度为 1 到 240 个 Java 字符单元 |
| card-service 的 `GET /cards/{id}` | 内部账号 desk 从数据库读卡，未知 ID 返回 404。服务间口令由 CARD_SERVICE_PASSWORD 提供 |
| `GET /lookup/{id}` | 返回卡片及来源 `card-service` 或 `redis`。Redis 故障时回源，回源服务不可用且无缓存时返回 503 |
| 任一 Java 服务的 `/actuator/health/liveness` 与 `/actuator/health/readiness` | 分别观察进程存活与接流量条件 |

### 第一步 · 在 Windows 根目录验证构建

用 PowerShell 打开含顶层 `pom.xml` 的目录。需要 JDK 21 和 Maven 3.9。首次构建需要能访问所配置的 Maven 仓库。

```powershell
java -version
mvn -version
mvn verify
Get-Item .\card-service\target\card-service.jar, .\desk-service\target\desk-service.jar
```

**预期与验收**　Maven 显示使用 Java 21，两个模块均为 SUCCESS，card-service 的 5 个测试和 desk-service 的 9 个测试全部通过，两个 JAR 都存在。卡片测试使用 H2 的 MySQL 兼容模式。查询测试使用 HTTP 测试服务与 Redis 测试替身，覆盖缓存命中、过期时间、Redis 故障回退、404 和上游异常。

### 第二步 · 在本机启动两个 JVM

要亲手操作前端，请在 PowerShell 中执行：

```powershell
.\scripts\smoke.ps1 -Interactive
```

根据提示为本次运行设置密码。看到 `Open` 后，打开终端打印的地址，以 **operator** 和刚设置的密码登录。输入巡检指令，点击“创建卡片”，再点“查询卡片”；结果应包含刚输入的文字和来源“卡片服务”。点击“退出登录”后再次打开首页，应回到登录页。在终端按回车可停止两个服务，H2 内存数据随之释放。如果已设置环境变量 DESK_PASSWORD，脚本会使用该值。

仅运行自动化冒烟时，执行：

```powershell
.\scripts\smoke.ps1
```

若 Maven 使用自定义本地仓库，给脚本传 `-H2Jar '实际仓库路径\com\h2database\h2\2.3.232\h2-2.3.232.jar'`。优先使用 18081 和 18080；默认端口已占用时自动选择空闲端口。可用 `-CardPort`、`-DeskPort` 改为两个不同的空闲端口。

**预期与验收**　两个进程在回环地址启动，四个探针返回 UP；脚本创建卡片，检查跨服务查询返回相同 ID 和内容，打印 `source: card-service` 与 `PASS`，随后停止两个进程。它从测试依赖加载 H2，并将 Redis 指向不可用端口。实际 MySQL、Redis 命中和数据卷的验收在集群中完成。

### 第三步 · 在 Hyper-V 的 K3s 中手动部署

从 [K3s 分步实验手册](docs/k3s.md) 开始。手册依次介绍资源、镜像、存储、服务发现、读写验证和可恢复的故障演练。每一节都有命令、预期与通过条件。

### 本次验证记录

- Windows x64，Oracle JDK 21.0.12，Maven 3.9.16，Spring Boot 3.5.16。离线依赖构建成功，14 个测试通过，失败、错误、跳过均为 0。
- 实际启动两个 Java 进程，完成 SQL 写入与跨服务读回；同一请求在 Redis 离线时成功回源。两个应用的存活和就绪探针均已实测。浏览器中验证了登录、创建并查回中文卡片、退出并返回登录页。
- 13 个 YAML 对象（含两个 Secret 模板）通过 Kubernetes v1.32 OpenAPI 结构校验。另行检查了 Deployment 与 Service 的选择器、端口、探针、requests/limits、ConfigMap 和 Secret 引用以及 PVC 挂载。
- 使用工作区内项目生成的 JAR 运行。本机没有可用的 Docker 命令。镜像构建、真实 MySQL/Redis 联调以及 K3s 实际调度、探针和 PVC 行为留在手册中，由学习者在目标环境确认。
