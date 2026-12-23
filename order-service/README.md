# order-service

The service handles `POST /orders`, asks `inventory-service` to reserve stock, and calls `payment-service` after the reservation succeeds.

Both dependencies must return HTTP 201 with the requested order ID in their receipts. An inventory conflict returns HTTP 409. A failed payment returns HTTP 503 and leaves the reservation in place. Retry with the same order ID, SKU, and quantity to reuse it.

Set the downstream URLs with `TESTBED_INVENTORY_URL` and `TESTBED_PAYMENT_URL`. When running the services on the same machine, the default URLs are `http://localhost:8081` and `http://localhost:8082`.

Send `sku` as a string of 1–32 uppercase letters, digits or hyphens and `quantity` as a positive JSON integer. Numeric SKUs and fractional or quoted quantities return HTTP 400.

## Build and run

Run these commands from the service directory with JDK 25 and Docker.

```bash
./gradlew check bootJar copyTelemetryAgent
docker build -t order-service:local .
```

Run `java -jar build/libs/app.jar` to start the service locally. The default port is 8080, and Prometheus metrics are available at `/actuator/prometheus`.

Open Swagger UI at `/swagger`. View the OpenAPI contract on the same port at `/v3/api-docs` in JSON or `/v3/api-docs.yaml` in YAML.
