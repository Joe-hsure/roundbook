FROM eclipse-temurin:21-jre
ARG SERVICE
WORKDIR /app
COPY ${SERVICE}/target/${SERVICE}.jar /app/service.jar
USER 10001:10001
ENTRYPOINT ["java","-jar","/app/service.jar"]
