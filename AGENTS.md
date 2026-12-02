# Roundbook 工程约定

- 使用 Java 21，从根目录执行 `mvn verify`。两个模块各自产出独立的 Spring Boot 可执行 JAR。
- 卡片一经创建只读。写入和权威查询归 card-service 所有。desk-service 通过 HTTP 读卡并使用 Redis 的五分钟缓存。
- 持久化环境使用 MySQL。H2 只用于自动化测试和本机冒烟，生产镜像中只复制正式 JAR。
- 原生清单位于 k8s。用户名、服务地址通过 ConfigMap 注入，口令通过 Secret 的指定键注入。
- 修改端口、路径、镜像标签或探针后同步检查手册。从 docs/k3s.md 按阶段人工验收。
