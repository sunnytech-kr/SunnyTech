#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ ${1:-} == --production ]]; then
  [[ ${2:-} =~ ^https://[a-zA-Z0-9.-]+$ ]] || { echo 'HTTPS API origin required' >&2; exit 2; }
  . .private/server/credentials
  export ELK_PRIVATE_IP
  ca=.private/server/ca.crt
  compose=(docker compose --env-file .private/server/credentials -f receiver.yaml)
  need_edge=1
  origin=$2
else
  . .private/credentials
  ca=.private/ca.crt
  compose=(docker compose -p sunnytech-local-release --env-file ../local/.env --env-file .private/credentials -f ../local/compose.yaml -f compose.yaml)
  port=$("${compose[@]}" port web 80 | awk -F: '{print $NF}')
  need_edge=0
  origin=http://127.0.0.1:$port
fi
url=https://127.0.0.1:5601
kibana() {
  curl -fsS --cacert "$ca" -H 'kbn-xsrf: sunny' -H 'Content-Type: application/json' "$@"
}
for i in {1..90}; do
  if kibana -u "elastic:$ELK_ROOT" "$url/api/status" >/dev/null 2>&1; then break; fi
  sleep 2
done
kibana -u "elastic:$ELK_ROOT" -d '{"data_view":{"id":"sunny-http","title":"sunny-http-*","timeFieldName":"@timestamp","allowNoIndex":true},"override":true}' "$url/api/data_views/data_view" >/dev/null
kibana -u "observer:$ELK_READER" "$url/api/data_views/data_view/sunny-http" >/dev/null
id=$(curl -fsS -D - -o /dev/null "$origin/api/v1/plants?size=1&probe=DO_NOT_INDEX" | awk 'tolower($1)=="x-trace-id:" {gsub(/[\r-]/,"",$2);print $2}')
[[ $id =~ ^[0-9a-f]{32}$ ]] || { echo 'Missing trace ID' >&2; exit 1; }
"${compose[@]}" run --rm --no-deps -T -e "TRACE=$id" -e "NEED_EDGE=$need_edge" --entrypoint sh setup -ec '
  base=https://es:9200/sunny-http-*
  request() { curl -sS --cacert /ca.crt "$@"; }
  test "$(request -o /dev/null -w "%{http_code}" "$base/_search")" = 401
  matched() {
    echo "$result" | grep -q "$TRACE" &&
      echo "$result" | grep -q "\"source\":\"spring\"" &&
      echo "$result" | grep -q "\"route\":\"/api/v1/plants\"" &&
      { test "$NEED_EDGE" = 0 || echo "$result" | grep -q "\"source\":\"edge\""; }
  }
  for n in $(seq 1 45); do
    result=$(request -u "observer:$READER" "$base/_search?q=trace_id:$TRACE&filter_path=hits.hits._source")
    if matched; then break; fi
    sleep 2
  done
  matched || { echo "Missing correlated log events" >&2; exit 1; }
  if echo "$result" | grep -q DO_NOT_INDEX; then exit 1; fi
  test "$(request -u "ingest:$WRITER" -o /dev/null -w "%{http_code}" "$base/_search")" = 403
  request -u "observer:$READER" -H "Content-Type: application/json" -d "{\"index\":[{\"names\":[\"sunny-http-test\"],\"privileges\":[\"create_doc\",\"delete\"]}]}" https://es:9200/_security/user/_has_privileges | grep -q "\"create_doc\":false.*\"delete\":false\|\"delete\":false.*\"create_doc\":false"
'
echo "Verified trace $id and access controls"
