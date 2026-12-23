# Order processing testbed

Each application service is a standalone Java 25 and Spring Boot 4 project with its own Gradle Wrapper, source code, configuration, and Dockerfile. The shared Minikube manifests are in `k8s/`, and the deployment scripts are in `scripts/`. All components run in the `testbed` namespace on the `thesis-testbed` Minikube profile.

| Service | Behavior |
|---|---|
| [order-service](order-service/README.md) | Handles `POST /orders`, reserves stock, and requests payment once the reservation succeeds. |
| [inventory-service](inventory-service/README.md) | Stores stock and reservations in PostgreSQL. Repeating a request with the same `orderId` and order details returns the existing reservation without deducting stock again. |
| [payment-service](payment-service/README.md) | Simulates successful payment and returns a stable identifier based on `orderId`. If a temporary failure occurs after stock is reserved, the client can retry the original order with the same identifier. |
| [postgres](k8s/postgres/) | Persists stock balances and inventory reservations. |
| [prometheus](k8s/prometheus/) | Scrapes HTTP, JVM, and process metrics from `/actuator/prometheus` and evaluates alert rules. |
| [grafana](k8s/grafana/) | Queries Prometheus and renders dashboards for order processing, availability, and resource use. |
| [otel-collector](k8s/otel-collector/) | Receives logs and traces from the OpenTelemetry Java agents and forwards them to OpenSearch and Jaeger, respectively. |
| [opensearch](k8s/opensearch/) | Indexes application logs in `testbed-logs`. |
| [opensearch-dashboards](k8s/opensearch-dashboards/) | Provides the Discover interface for filtering and inspecting indexed logs. |
| [jaeger](k8s/jaeger/) | Stores distributed traces in memory and displays the service and database spans for a request. |

Logs written within an active span carry `traceId` and `spanId` in OpenSearch and in the service console output.

Prometheus evaluates [three pilot rules](k8s/prometheus/alerts.yaml) every five seconds. They flag inventory heap pressure, 5xx order responses and slow successful orders. Inspect firing times through the `ALERTS` series. No automated action or external notification is configured.

## Start the testbed

You need JDK 25, a running Docker daemon, Minikube, kubectl, and access to public Gradle, Maven, and container image repositories. Run the deployment script from the repository root.

```bash
./scripts/deploy.sh
```

`deploy.sh` runs each service's Gradle Wrapper, builds the image from the service directory, loads the images into Minikube, applies the manifests, and waits for the components to become ready. It configures the `testbed-logs` index pattern and the default columns in Discover. Kubernetes commands explicitly target the `thesis-testbed` context.

## Verify the testbed manually

Run the port forwards you need in separate terminals. Each binds to the local interface by default.

```bash
kubectl --context thesis-testbed -n testbed port-forward svc/order-service 8080:8080
kubectl --context thesis-testbed -n testbed port-forward svc/inventory-service 8081:8080
kubectl --context thesis-testbed -n testbed port-forward svc/payment-service 8082:8080
kubectl --context thesis-testbed -n testbed port-forward svc/grafana 3000:3000
kubectl --context thesis-testbed -n testbed port-forward svc/opensearch-dashboards 5601:5601
kubectl --context thesis-testbed -n testbed port-forward svc/opensearch 9200:9200
kubectl --context thesis-testbed -n testbed port-forward svc/jaeger 16686:16686
```

After forwarding the ports, open Swagger UI for [orders](http://localhost:8080/swagger), [inventory](http://localhost:8081/swagger), or [payments](http://localhost:8082/swagger). Each service serves its OpenAPI contract at `/v3/api-docs` in JSON and `/v3/api-docs.yaml` in YAML.

| Field | How the testbed uses it |
|---|---|
| `orderId` | Client-generated UUID for one logical order. Inventory uses it as the reservation key, including on retries. |
| `sku` | Stock keeping unit, such as `SKU-1`. It identifies the item in the stock table. Different orders can use the same SKU. |
| `quantity` | Positive integer number of units to reserve for the selected SKU. A new reservation deducts this number from `available`, the stock balance. |
| `reservationId` | Identifier returned by inventory for a successful reservation. It equals the submitted `orderId`. |
| `paymentId` | Identifier returned by the payment simulator. It equals the submitted `orderId`. |
| `status` | The order receipt reports `COMPLETED` after the order service validates the inventory and payment receipts. |

```bash
order_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
curl -fsS http://localhost:8080/orders \
  -H 'Content-Type: application/json' \
  --data "{\"orderId\":\"$order_id\",\"sku\":\"SKU-1\",\"quantity\":1}"
curl -fsSG http://localhost:9200/testbed-logs/_search \
  --data-urlencode "q=\"$order_id\"" | jq '.hits.hits[]._source'
```

A successful order returns HTTP 201 with status `COMPLETED` and both receipt IDs equal to the requested `orderId`. Check the receipt even when readiness is `UP` and Prometheus can scrape every service. The [F4 pilot](https://github.com/ssspamqe/microservice-reliability-theses/blob/feature/init-theses/submissions/submission1/thesis1-igor-dubrovsky.md#f4-pilot) demonstrated that the order path can fail under those conditions.

Invalid input returns HTTP 400. Insufficient stock or conflicting order details return HTTP 409. An unavailable dependency or invalid downstream receipt returns HTTP 503. Retry a failed payment with the original `orderId`, `sku`, and `quantity`. Inventory logs `stock_reserved` after a successful commit and `reservation_reused` on a matching retry. In [Jaeger](http://localhost:16686), select `order-service` or look up the trace ID from the order log. Log indexing and metric collection can take a few seconds.

## Grafana dashboards

- [Service Availability](http://localhost:3000/d/testbed-service-availability) shows an uptime gauge for each service, JVM process uptime, and Prometheus scrape status. Each gauge reports the percentage of successful scrapes in the selected time range, excluding periods with no scrape samples.
- [Service Resources](http://localhost:3000/d/testbed-service-resources) shows JVM heap and non-heap memory usage combined, plus CPU usage for each service process.
- [Order Processing](http://localhost:3000/d/testbed-order-flow) shows request rate, order latency, JVM heap usage, and scrape status.

## Search service logs in Discover

`traceId` identifies the distributed trace for a request. `spanId` identifies one operation within that trace, such as the reservation call. An HTTP retry can create a new trace while keeping the same `orderId`. Use the order ID to join attempts for the same order and the trace and span IDs to connect logs to the operations that produced them.

Open [OpenSearch Dashboards → Discover](http://localhost:5601/app/discover) and use the `testbed-logs` index pattern. The table shows the timestamp, service, severity, message, trace ID, and span ID. Use a DQL filter such as `resource.service.name.keyword : "order-service"` and substitute `inventory-service` or `payment-service` to see the other services. Paste an order UUID in quotes to search across services, or use `traceId.keyword : "<trace-id>"` to find logs for a specific trace. Open that trace in Jaeger at `http://localhost:16686/trace/<trace-id>`. Expand the time range if the logs are outside the current window.

If you applied the manifests directly, run `./scripts/configure-log-search.sh` after the `opensearch-dashboards` deployment is ready.

## Testbed state

On first startup, PostgreSQL seeds `SKU-1` with 10,000 units. Reservations persist when the application restarts. Between episodes, stop the workload and reset stock and reservations independently of telemetry.

```bash
kubectl --context thesis-testbed -n testbed exec -i deploy/postgres -- \
  psql -v ON_ERROR_STOP=1 -U inventory -d inventory <<'SQL'
BEGIN;
TRUNCATE reservations;
UPDATE stock SET available = 10000 WHERE sku = 'SKU-1';
COMMIT;
SQL
```

PostgreSQL, OpenSearch, and Prometheus use persistent Minikube volumes. Jaeger stores traces in memory, so save any traces you need before restarting it. OpenSearch uses an unauthenticated local configuration, and Grafana allows anonymous viewing. Kubernetes Services are reachable inside the cluster. Use local port forwarding to reach them from your machine.

## Kubernetes manifests

Each component has a directory under [k8s/](k8s/) with separate `deployment.yaml` and `service.yaml` files. Storage claims, credentials and configuration files live alongside the component that uses them. Grafana dashboard definitions are in [grafana/dashboards/](k8s/grafana/dashboards/).

The [root Kustomization](k8s/kustomization.yaml) assembles the full testbed, sets the namespace and generates the ConfigMaps. Run this command from the repository root to preview all resources before deployment.

```bash
kubectl kustomize k8s
```

To build a service independently, run `./gradlew check bootJar copyTelemetryAgent` from its directory.
