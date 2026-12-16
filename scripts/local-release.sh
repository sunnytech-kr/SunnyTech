#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../infra/local"
umask 077
if [[ ! -e .env ]]; then
  temp=$(mktemp .env.XXXXXX)
  trap 'rm -f "$temp"' EXIT
  for key in LOCAL_ROOT_PASSWORD LOCAL_DB_PASSWORD LOCAL_AI_TOKEN; do
    value=$(openssl rand -hex 32)
    printf '%s=%s\n' "$key" "$value" >> "$temp"
  done
  ln "$temp" .env
  rm "$temp"
  trap - EXIT
fi
compose() {
  docker compose --project-name sunnytech-local-release --env-file .env -f compose.yaml "$@"
}
stats() {
  local ids
  ids=$(compose ps --quiet)
  [[ -n "$ids" ]] || { echo 'No running local release containers' >&2; return 1; }
  # Compose returns one container ID per line. Never sample unrelated services.
  docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}' $ids
}
compose config --quiet
case "${1:-up}" in
  check) compose --profile worker config --services ;;
  verify)
    docker info >/dev/null
    existing=$(compose --profile worker ps --all --quiet)
    if [[ -n "$existing" ]]; then
      echo 'Existing local release detected. Use status or stats, or run down first.' >&2
      exit 1
    fi
    trap 'compose --profile worker down' EXIT
    ../../scripts/local-release.sh up
    stats
    ;;
  up)
    compose up --build --detach --wait --wait-timeout 240 mysql ai api web
    compose ps
    migrations=$(compose exec -T mysql sh -ec '
      export MYSQL_PWD="$MYSQL_PASSWORD"
      mysql -h127.0.0.1 -u"$MYSQL_USER" -N -B sunnytech -e "
        SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL;"
    ')
    expected=$(find ../../backend/api/src/main/resources/db/migration -name 'V*__*.sql' | wc -l)
    [[ "$migrations" -eq "$expected" && "$migrations" -gt 0 ]] || {
      echo "Unexpected Flyway migration count: $migrations / $expected" >&2
      exit 1
    }
    echo "Flyway: $migrations migrations applied"
    # Refuse to start workers if a reused local volume already has pending jobs.
    queued=$(compose exec -T mysql sh -ec '
      export MYSQL_PWD="$MYSQL_PASSWORD"
      mysql -h127.0.0.1 -u"$MYSQL_USER" -N -B sunnytech -e "$1"
    ' sh "SELECT COUNT(*) FROM operation_log WHERE status='QUEUED';")
    [[ "$queued" == 0 ]] || { echo 'Expected empty local batch queues' >&2; exit 1; }
    compose up --build --no-deps --force-recreate --exit-code-from batch batch
    port=$(compose port web 80)
    python3 smoke.py "http://$port"
    ;;
  stats) stats ;;
  down) compose --profile worker down ;;
  status) compose --profile worker ps --all ;;
  logs) compose --profile worker logs --tail=80 ;;
  *) echo 'Usage: scripts/local-release.sh [up|verify|check|status|stats|logs|down]' >&2; exit 2 ;;
esac
