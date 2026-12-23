# payment-service

The service simulates payment through `POST /payments` and returns a payment identifier based on the order ID. The service runs with JDK 25.

## Build and run

Run these commands from the service directory with JDK 25 and Docker.

```bash
./gradlew check bootJar copyTelemetryAgent
docker build -t payment-service:local .
```

Run `java -jar build/libs/app.jar --server.port=8082` alongside the other services to match the URL used by `order-service`. The standalone default is 8080. Prometheus metrics are available at `/actuator/prometheus`.

Open Swagger UI at `/swagger`. View the OpenAPI contract on the same port at `/v3/api-docs` in JSON or `/v3/api-docs.yaml` in YAML.
