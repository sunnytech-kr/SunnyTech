#!/bin/bash
# Install before Docker starts. Only the verified API bridge port may reach IMDS.
set -euo pipefail
exec 9>/run/sunnytech-imds.lock
flock -w 8 9
chain=SUNNYTECH_IMDS
ipt() { iptables -w 5 -t mangle "$@"; }
if ! ipt -S "$chain" >/dev/null 2>&1; then
  ipt -N "$chain"
fi
ipt -C "$chain" -j DROP 2>/dev/null || ipt -A "$chain" -j DROP
ipt -C FORWARD -d 169.254.169.254/32 -j "$chain" 2>/dev/null ||
  ipt -I FORWARD 1 -d 169.254.169.254/32 -j "$chain"

api_port() {
  local info pid image project service idx port
  info=$(docker inspect -f '{{.State.Pid}} {{.Config.Image}} {{index .Config.Labels "com.docker.compose.project"}} {{index .Config.Labels "com.docker.compose.service"}}' sunnytech-app-api-1) || return 1
  read -r pid image project service <<<"$info"
  [[ $pid =~ ^[1-9][0-9]*$ && $project == sunnytech-app && $service == api &&
     $image =~ ^ghcr\.io/sunnytech-kr/sunnytech/api@sha256:[0-9a-f]{64}$ ]] || return 1
  idx=$(nsenter -t "$pid" -n ip -o link show eth0 | sed -nE 's/^[0-9]+: eth0@if([0-9]+):.*/\1/p') || return 1
  [[ $idx =~ ^[0-9]+$ ]] || return 1
  port=$(ip -o link | awk -v id="$idx:" '$1==id {split($2,a,"@");print a[1]}') || return 1
  [[ $port =~ ^veth[0-9a-f]+$ ]] || return 1
  echo "$port"
}
port=
if [[ ${1:-} != lock ]]; then
  port=$(api_port 2>/dev/null) || port=
fi
if [[ -n $port ]] && ipt -C "$chain" -m physdev --physdev-in "$port" -j RETURN 2>/dev/null; then
  exit 0
fi
# Replace only this chain. Leave Docker and host firewall rules intact.
{
  echo '*mangle'
  echo "-F $chain"
  if [[ -n $port ]]; then
    echo "-A $chain -m physdev --physdev-in $port -j RETURN"
  fi
  echo "-A $chain -j DROP"
  echo COMMIT
} | iptables-restore -w 5 --noflush
