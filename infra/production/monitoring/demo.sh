#!/bin/bash
# Synthetic preview DB only. Alternate one reading between its original value and +1.
set -eu
get_api() {
  exec 3<>/dev/tcp/api/8080
  printf 'GET /api/v1/%s HTTP/1.0\r\nHost: api\r\nConnection: close\r\n\r\n' "$1" >&3
  cat <&3 >/dev/null
  exec 3>&-
}
while true; do
  mysql -h mysql -uperf sunnytech_perf -e "UPDATE generation_hourly g JOIN preview_reading p ON g.id=p.id
    SET g.generation_kwh=IF(g.generation_kwh=p.kwh,p.kwh+1,p.kwh)"
  for i in {1..5}; do
    get_api 'plants?size=1'
    get_api 'plants/1/generation?from=2025-01-01&to=2026-01-01&granularity=DAILY'
    get_api 'plants/1/generation?from=2025-01-01&to=2026-01-01&granularity=MONTHLY'
    sleep 3
  done
done
