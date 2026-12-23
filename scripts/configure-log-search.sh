#!/usr/bin/env bash
set -euo pipefail

kubectl --context thesis-testbed -n testbed exec -i deploy/opensearch-dashboards -- \
  /usr/share/opensearch-dashboards/node/bin/node - <<'JS'
const baseUrl = 'http://127.0.0.1:5601';

function post(path, body) {
  return fetch(baseUrl + path, {
    method: 'POST',
    headers: {'Content-Type': 'application/json', 'osd-xsrf': 'testbed'},
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(10_000),
  });
}

async function configureLogSearch() {
  const indexPattern = await post('/api/saved_objects/index-pattern/testbed-logs', {
    attributes: {title: 'testbed-logs', timeFieldName: '@timestamp'},
  });
  if (!indexPattern.ok && indexPattern.status !== 409) {
    throw new Error(`Creating the testbed-logs index pattern failed (${indexPattern.status}): ${await indexPattern.text()}`);
  }

  const settings = await post('/api/opensearch-dashboards/settings', {
    changes: {
      defaultIndex: 'testbed-logs',
      defaultColumns: ['resource.service.name', 'severity.text', 'body', 'traceId', 'spanId'],
    },
  });
  if (!settings.ok) {
    throw new Error(`Setting up Discover failed (${settings.status}): ${await settings.text()}`);
  }

  console.log('OpenSearch Dashboards Discover is configured for testbed-logs.');
}

configureLogSearch().catch(error => {
  console.error(error.message);
  process.exitCode = 1;
});
JS
