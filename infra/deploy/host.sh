#!/bin/bash
# SSM passes only validated digests and a fixed host type. Never trace credentials.
set -euo pipefail
umask 077
host=$1
digest=$2
batch=$3
[[ $host == app || $host == ai ]]
for value in "$digest" "$batch"; do [[ $value =~ ^sha256:[0-9a-f]{64}$ ]]; done
exec 9>/run/sunnytech-deploy.lock
flock -n 9
cd /opt/sunnytech/production
envfile=/etc/sunnytech/$host.env
worker=/etc/sunnytech/batch-image.env
service=ai
key=AI_DIGEST
if [[ $host == app ]]; then service=api; key=API_DIGEST; fi
repo=ghcr.io/sunnytech-kr/sunnytech
compose() { docker compose --env-file "$envfile" -f "$host.yaml" "$@"; }
up() { compose up -d --no-deps --pull never --wait --wait-timeout 240 "$service"; }
tmp=$(mktemp -d /run/sunnytech-release.XXXXXXXX)
changed=0
resume=0
finish() {
  rc=$?
  trap - EXIT
  set +e
  if (( rc != 0 && changed )); then
    echo "Restoring previous $service configuration"
    cp -p "$tmp/old" "$envfile"
    if [[ $host == app ]]; then cp -p "$tmp/worker" "$worker" || resume=0; fi
    up || { echo 'ROLLBACK FAILED'; resume=0; }
  fi
  if (( resume )); then systemctl start sunnytech-batch.timer || rc=1; fi
  rm -rf "$tmp"
  exit "$rc"
}
trap finish EXIT
test -f "$host.yaml"
test "$(grep -c "^$key=" "$envfile")" = 1
compose config --quiet
cp -p "$envfile" "$tmp/old"
if [[ $host == app ]]; then
  test -s /etc/sunnytech/rds.p12
  sh /etc/sunnytech/check-tls.sh
  systemctl cat sunnytech-batch.service --no-pager | grep -F '/app/rds.p12' >/dev/null
  grep -q '^BATCH_IMAGE=' "$worker"
  cp -p "$worker" "$tmp/worker"
fi
# Keep the Docker CLI and its Compose plugin on the default configuration.
aws ssm get-parameter --region ap-southeast-2 --name /sunnytech/release/ghcr --with-decryption --query Parameter.Value --output text |
  docker --config "$tmp" login ghcr.io -u "$4" --password-stdin
docker --config "$tmp" pull "$repo/$service@$digest"
if [[ $host == app ]]; then
  docker --config "$tmp" pull "$repo/batch@$batch"
  if systemctl is-active --quiet sunnytech-batch.timer; then
    resume=1
    systemctl stop sunnytech-batch.timer
  fi
  for ((n=0; n<60; n++)); do
    [[ $(systemctl show -p ActiveState --value sunnytech-batch.service) == inactive ]] && break
    sleep 5
  done
  [[ $(systemctl show -p ActiveState --value sunnytech-batch.service) == inactive ]]
fi
changed=1
sed -i.bak-release "s|^$key=.*|$key=$digest|" "$envfile"
rm -f "$envfile.bak-release"
if [[ $host == app ]]; then
  printf 'BATCH_IMAGE=%s/batch@%s\n' "$repo" "$batch" > "$worker"
fi
up
test "$(docker inspect -f '{{.Image}}' "$(compose ps -q "$service")")" = "$(docker image inspect -f '{{.Id}}' "$repo/$service@$digest")"
echo "$service healthy"
