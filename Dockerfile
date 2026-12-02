#第一阶段，编译java项目
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY . .
ARG SERVICE
RUN  mvn -B -pl ${SERVICE} -am clean package

#第二阶段，运行java项目
FROM eclipse-temurin:21-jre
ARG SERVICE
WORKDIR /app
COPY --from=builder /build/${SERVICE}/target/${SERVICE}.jar /app/service.jar
USER 10001:10001
ENTRYPOINT ["java","-jar","/app/service.jar"]
