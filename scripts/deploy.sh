#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
profile=thesis-testbed
kube=(kubectl --context "$profile" --namespace testbed)
services=(order-service inventory-service payment-service)

minikube status --profile "$profile" >/dev/null 2>&1 ||
  minikube start --profile "$profile" --driver docker --container-runtime=docker --keep-context

for service in "${services[@]}"; do
  (
    cd "$service"
    ./gradlew --no-daemon check bootJar copyTelemetryAgent
  )
  image="thesis-testbed/$service:local"
  docker build --tag "$image" "$service"
  # Stream the newly built image to update the local tag on every deploy.
  docker image save "$image" | minikube image load --profile "$profile" --overwrite -
done

"${kube[@]}" apply -k k8s
for service in postgres opensearch opensearch-dashboards jaeger otel-collector prometheus grafana; do
  "${kube[@]}" rollout status "deployment/$service" --timeout=300s
done
# Restart the deployments so their pods pick up the rebuilt local images.
"${kube[@]}" rollout restart deployment/order-service deployment/inventory-service deployment/payment-service
for service in "${services[@]}"; do
  "${kube[@]}" rollout status "deployment/$service" --timeout=300s
done
./scripts/configure-log-search.sh
