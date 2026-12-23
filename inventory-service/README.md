# inventory-service

The service reserves stock through `POST /reservations` and stores stock and reservations in PostgreSQL. Repeating the same request for an order returns its existing reservation.

To run the service, provide PostgreSQL and set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. On first startup, set `SPRING_SQL_INIT_MODE=always` to create the tables and seed the initial stock.

Send `sku` as a string of 1–32 uppercase letters, digits or hyphens and `quantity` as a positive JSON integer. Numeric SKUs and fractional or quoted quantities return HTTP 400.

## Build and run

Run these commands from the service directory with JDK 25 and Docker.

```bash
./gradlew check bootJar copyTelemetryAgent
docker build -t inventory-service:local .
```

Run `java -jar build/libs/app.jar --server.port=8081` alongside the other services to match the URL used by `order-service`. The standalone default is 8080. Prometheus metrics are available at `/actuator/prometheus`.

Open Swagger UI at `/swagger`. View the OpenAPI contract on the same port at `/v3/api-docs` in JSON or `/v3/api-docs.yaml` in YAML.
