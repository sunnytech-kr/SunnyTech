#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../infra/elk"
umask 077
validate() {
  python3 - "${1:?private IPv4 required}" <<'PY'
import ipaddress, sys
ip = ipaddress.IPv4Address(sys.argv[1])
if not any(ip in ipaddress.ip_network(x) for x in ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16')):
    raise SystemExit('Expected RFC1918 IPv4')
PY
}
init() (
  validate "$1"
  mkdir -p .private
  [[ ! -e .private/server && ! -e .private/client ]] || { echo 'Existing keys, aborting' >&2; exit 1; }
  tmp=$(mktemp -d .private/init.XXXXXX)
  trap 'rm -rf "$tmp"' EXIT
  mkdir "$tmp/server" "$tmp/client"
  (
    cd "$tmp"
    echo "ELK_PRIVATE_IP=$1" | tee client/address >server/credentials
    for name in ROOT KIBANA SESSION WRITER READER; do
      printf 'ELK_%s=%s\n' "$name" "$(openssl rand -hex 32)" >> server/credentials
    done
    openssl req -new -x509 -nodes -newkey rsa:3072 -days 365 -subj /CN=SunnyELK -addext basicConstraints=critical,CA:TRUE -keyout ca.key -out server/ca.crt 2>ca.log
    cp server/ca.crt client/
    openssl req -new -x509 -nodes -newkey rsa:3072 -days 365 -subj /CN=SunnySender -addext basicConstraints=critical,CA:TRUE -keyout sender-ca.key -out server/sender-ca.crt 2>sender-ca.log
    for name in client es ui beats; do
      issuer=ca
      dir=server
      usage=serverAuth
      case "$name" in
        es) san=DNS:es ;;
        ui) san=DNS:localhost,IP:127.0.0.1 ;;
        beats) san=IP:$1 ;;
        client) issuer=sender-ca; dir=client; usage=clientAuth; san=DNS:filebeat ;;
      esac
      openssl genpkey -algorithm RSA -out "$dir/$name.key" 2>key.log
      openssl req -new -key "$dir/$name.key" -subj "/CN=$name" -out req.csr
      printf 'subjectAltName=%s\nextendedKeyUsage=%s\nbasicConstraints=CA:FALSE\n' "$san" "$usage" >ext
      openssl x509 -req -in req.csr -CA "server/$issuer.crt" -CAkey "$issuer.key" -CAcreateserial -days 180 -extfile ext -out "$dir/$name.crt"
    done
    rm -f server/*.srl
    cp server/sender-ca.crt client/
    chmod 444 server/*.crt server/*.key client/*.crt client/*.key
    chmod 700 client
  )
  mv "$tmp/server" "$tmp/client" .private/
)
receiver() {
  unset ELK_PRIVATE_IP
  docker compose --env-file .private/server/credentials -f receiver.yaml "$@"
}
sender() {
  export ELK_PRIVATE_IP
  ELK_PRIVATE_IP=$(sed -n 's/^ELK_PRIVATE_IP=//p' .private/client/address)
  validate "$ELK_PRIVATE_IP"
  docker compose --env-file "${APP_ENV:?absolute path to app env}" -f ../production/app.yaml -f sender.yaml "$@"
}
forwarder() {
  docker compose --env-file .private/client/address -f edge.yaml "$@"
}
case ${1:-check} in
  init) init "${2:?ELK private IPv4}" ;;
  receiver)
    ip=$(sed -n 's/^ELK_PRIVATE_IP=//p' .private/server/credentials)
    validate "$ip"
    openssl verify -CAfile .private/server/ca.crt -verify_ip "$ip" .private/server/beats.crt
    receiver up -d ;;
  sender)
    install -d -m 0750 -o 10001 -g 0 /var/log/sunnytech/{api,settlement}
    sender config --quiet
    forwarder run --rm --no-deps filebeat filebeat test config -c /etc/filebeat.yml
    forwarder run --rm --no-deps filebeat filebeat test output -c /etc/filebeat.yml
    forwarder up -d filebeat
    sender up -d --no-deps --wait api ;;
  check)
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    mkdir -p "$tmp/elk" "$tmp/production"
    cp *.yaml *.conf *.yml "$tmp/elk/"
    cp ../production/app.yaml "$tmp/production/"
    ruby filter_test.rb
    diff <(sed -n '/^filter {/,$p' pipeline/logstash.conf) <(sed -n '/^filter {/,$p' beats.conf)
    cd "$tmp/elk"
    init 10.0.1.20
    openssl verify -CAfile .private/server/ca.crt -purpose sslserver -verify_ip 10.0.1.20 .private/server/beats.crt
    openssl verify -CAfile .private/client/sender-ca.crt -purpose sslclient .private/client/client.crt
    receiver config --format json | python3 -c '
import json,sys
s=json.load(sys.stdin)["services"]
assert set(s)=={"es","setup","logstash","kibana"}
assert not s["es"].get("ports")
for k,ip,port in [("kibana","127.0.0.1",5601),("logstash","10.0.1.20",5044)]:
    p,=s[k]["ports"]
    assert p["host_ip"]==ip and p["target"]==port
assert all("/.private/server/" in v["source"] for x in s.values() for v in x["volumes"] if "/.private/" in v["source"])
'
    APP_ENV=$tmp/test.env
    for k in API_DOMAIN API_DIGEST RDS_HOST DB_USER DB_PASSWORD FLYWAY_USER FLYWAY_PASSWORD AI_PRIVATE_IP AI_SERVICE_TOKEN WEB_DOMAIN; do echo "$k=test"; done >"$APP_ENV"
    sender config --format json | python3 -c '
import json,sys
s=json.load(sys.stdin)["services"]
assert "filebeat" not in s["api"].get("depends_on",{})
assert s["api"]["environment"]["SUNNYTECH_OBSERVABILITY_FILE"]=="/access/http.json"
assert not s["api"].get("ports")
assert s["api"]["environment"]["SUNNYTECH_OBSERVABILITY_TRUSTEDGE"]=="true"
assert any(v["target"]=="/access" and v["source"]=="/var/log/sunnytech/api" for v in s["api"]["volumes"])
'
    forwarder config --format json | python3 -c '
import json,sys
mounts={v["target"]:v for v in json.load(sys.stdin)["services"]["filebeat"]["volumes"]}
for path in ("/access","/spring","/settlement"):
    assert mounts[path]["read_only"] and mounts[path]["type"]=="bind"
assert mounts["/access"]["source"].endswith("/sunny-logs")
assert mounts["/spring"]["source"]=="/var/log/sunnytech/api"
assert mounts["/settlement"]["source"]=="/var/log/sunnytech/settlement"
'
    echo 'PASS: receiver, sender, TLS and mounts' ;;
  *) echo 'usage: elk-prod.sh check | init PRIVATE_IP | receiver | sender' >&2; exit 2 ;;
esac
