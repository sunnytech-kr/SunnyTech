#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../infra/elk"
umask 077
init_keys() (
  [[ ! -d .private ]] || exit 0
  mkdir .private
  cd .private
  for key in ROOT KIBANA SESSION WRITER READER; do
    printf 'ELK_%s=%s\n' "$key" "$(openssl rand -hex 32)" >> credentials
  done
  openssl req -new -x509 -newkey rsa:3072 -nodes -days 365 -subj /CN=SunnyLocal     -addext basicConstraints=critical,CA:TRUE -keyout ca.key -out ca.crt
  for host in es ui; do
    san=DNS:es
    if [[ $host == ui ]]; then san=DNS:localhost,IP:127.0.0.1; fi
    openssl req -new -newkey rsa:2048 -nodes -subj "/CN=$host" -keyout "$host.key" -out "$host.csr"
    printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\n' "$san" > extensions
    openssl x509 -req -in "$host.csr" -CA ca.crt -CAkey ca.key -CAcreateserial       -days 180 -extfile extensions -out "$host.crt"
    rm "$host.csr"
  done
  rm ca.key extensions ca.srl
  # Only these individual files are mounted into non-root containers.
  chmod 444 *.crt es.key ui.key
)
compose() {
  docker compose -p sunnytech-local-release --env-file ../local/.env --env-file .private/credentials     -f ../local/compose.yaml -f compose.yaml "$@"
}
case ${1:-check} in
  check|up)
    ../../scripts/local-release.sh check >/dev/null
    init_keys
    openssl verify -CAfile .private/ca.crt -verify_hostname es .private/es.crt
    openssl verify -CAfile .private/ca.crt -verify_ip 127.0.0.1 .private/ui.crt
    compose --profile worker config --format json | python3 check_config.py
    ruby filter_test.rb
    if [[ ${1:-check} == up ]]; then
      compose up -d --build web kibana logstash
      ./smoke.sh
    fi ;;
  settlement)
    # Explicitly requested local queue processing only. Never trigger imports.
    compose --profile worker run --rm --build batch --settlement.run.enabled=true ;;
  status) compose ps -a ;;
  smoke) ./smoke.sh ;;
  down) compose --profile worker down ;;
  *) echo 'Usage: scripts/elk.sh check|up|status|smoke|settlement|down' >&2; exit 2 ;;
esac
