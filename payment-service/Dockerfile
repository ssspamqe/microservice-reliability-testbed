FROM eclipse-temurin:25.0.2_10-jre
WORKDIR /app
COPY build/libs/app.jar app.jar
COPY build/telemetry/opentelemetry-javaagent.jar opentelemetry-javaagent.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-javaagent:/app/opentelemetry-javaagent.jar", "-jar", "/app/app.jar"]
