set -eu
put() {
  curl -fsS --cacert /ca.crt -u "elastic:$ROOT_PASSWORD" -H 'Content-Type: application/json' -X PUT "https://es:9200/$1" --data-binary @- >/dev/null
}
put _ilm/policy/sunny-expire <<'JSON'
{"policy":{"phases":{"delete":{"min_age":"7d","actions":{"delete":{}}}}}}
JSON
put _index_template/sunny-http <<'JSON'
{"index_patterns":["sunny-http-*"],"template":{"settings":{"number_of_replicas":0,"index.lifecycle.name":"sunny-expire"},"mappings":{"dynamic":"strict","properties":{"@timestamp":{"type":"date"},"@version":{"type":"keyword"},"trace_id":{"type":"keyword"},"source":{"type":"keyword"},"route":{"type":"keyword"},"exception":{"type":"keyword"},"method":{"type":"keyword"},"event_id":{"type":"keyword"},"operation":{"type":"keyword"},"outcome":{"type":"keyword"},"lock_query_ms":{"type":"long"},"status":{"type":"integer"},"duration_ms":{"type":"long"}}}}}
JSON
put _security/role/sunny_writer <<'JSON'
{"cluster":["monitor"],"indices":[{"names":["sunny-http-*"],"privileges":["create_doc","auto_configure"]}]}
JSON
put _security/role/sunny_reader <<'JSON'
{"indices":[{"names":["sunny-http-*"],"privileges":["read","view_index_metadata"]}],"applications":[{"application":"kibana-.kibana","privileges":["feature_discover.read","feature_dashboard.read"],"resources":["space:default"]}]}
JSON
printf '{"password":"%s","roles":["sunny_writer"]}' "$WRITER" | put _security/user/ingest
printf '{"password":"%s","roles":["sunny_reader"]}' "$READER" | put _security/user/observer
printf '{"password":"%s"}' "$KIBANA" | put _security/user/kibana_system/_password
