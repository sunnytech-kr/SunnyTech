#!/bin/bash
# Only on the app host, before enabling hop limit 2.
set -eu
install -m 0755 "$(dirname "$0")/guard.sh" /usr/local/sbin/sunnytech-imds
/usr/local/sbin/sunnytech-imds
install -d /etc/systemd/system/docker.service.d
cat >/etc/systemd/system/docker.service.d/sunnytech-imds.conf <<'END'
[Service]
ExecStartPre=/usr/local/sbin/sunnytech-imds lock
END
cat >/etc/systemd/system/sunnytech-imds.service <<'END'
[Unit]
Description=Allow IMDS only on SunnyTech API bridge port
After=docker.service
[Service]
Type=oneshot
ExecStart=/usr/local/sbin/sunnytech-imds
END
cat >/etc/systemd/system/sunnytech-imds.timer <<'END'
[Unit]
Description=Track the SunnyTech API bridge port after container changes
[Timer]
OnBootSec=2s
OnUnitInactiveSec=10s
AccuracySec=1s
[Install]
WantedBy=timers.target
END
systemctl daemon-reload
systemctl enable --now sunnytech-imds.timer
systemctl is-active sunnytech-imds.timer
systemctl show docker -p ExecStartPre |grep -o '/usr/local/sbin/sunnytech-imds lock'
set -eu
for n in sunnytech-app-api-1 sunnytech-app-edge-1 sunnytech-forwarder-filebeat-1; do
  pid=$(docker inspect -f '{{.State.Pid}}' "$n")
  code=$(nsenter -t "$pid" -n curl --noproxy '*' -s -o /dev/null -w '%{http_code}' --max-time 2 http://169.254.169.254/latest/meta-data/ || :)
  echo "$n $code"
  case "$n" in *-api-1) test "$code" = 401;; *) test "$code" = 000;; esac
done
iptables -t mangle -nvL SUNNYTECH_IMDS
