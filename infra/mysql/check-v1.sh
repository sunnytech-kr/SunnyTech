#!/usr/bin/env bash
# Compare the existing Compose DB with V1 in a separate, disposable Compose project.
set -euo pipefail
cd "$(dirname "$0")/../.."

work_dir=$(mktemp -d)
reference_project="sunnytech-v1-$(basename "$work_dir" | tr -cd '[:alnum:]' | tr '[:upper:]' '[:lower:]')"
compose=(docker compose --env-file backend/.env)
reference=(docker compose --env-file backend/.env -p "$reference_project")

cleanup() {
  MYSQL_PORT=0 "${reference[@]}" down -v >&2
  rm -rf "$work_dir"
}
trap cleanup EXIT

MYSQL_PORT=0 "${reference[@]}" up -d --wait mysql
MYSQL_PORT=0 "${reference[@]}" exec -T mysql sh -ec '
  MYSQL_PWD="$MYSQL_PASSWORD" mysql -u "$MYSQL_USER" "$MYSQL_DATABASE"
' <backend/api/src/main/resources/db/migration/V1__initial_schema.sql

dump_schema() {
  "$@" exec -T mysql sh -ec '
    # Spring Batch creates these framework tables independently of the API migrations.
    set --
    for name in JOB_INSTANCE JOB_EXECUTION JOB_EXECUTION_PARAMS STEP_EXECUTION \
      STEP_EXECUTION_CONTEXT JOB_EXECUTION_CONTEXT STEP_EXECUTION_SEQ JOB_EXECUTION_SEQ JOB_SEQ; do
      set -- "$@" "--ignore-table=$MYSQL_DATABASE.BATCH_$name"
    done
    MYSQL_PWD="$MYSQL_PASSWORD" mysqldump -u "$MYSQL_USER" \
      --no-data --no-tablespaces --skip-comments --set-gtid-purged=OFF \
      "$@" "$MYSQL_DATABASE"
  ' | sed -E 's/ AUTO_INCREMENT=[0-9]+//g'
}

MYSQL_PORT=0 dump_schema "${reference[@]}" > "$work_dir/expected.sql"
dump_schema "${compose[@]}" > "$work_dir/current.sql"
diff -u "$work_dir/expected.sql" "$work_dir/current.sql"
echo 'V1과 기존 DB의 업무 테이블 정의가 일치합니다.'
