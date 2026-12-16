#!/bin/bash
set -euo pipefail
systemctl enable --now amazon-ssm-agent
for attempt in 1 2 3; do
  if dnf install -y docker; then
    systemctl enable --now docker
    exit 0
  fi
  sleep 10
done
exit 1
