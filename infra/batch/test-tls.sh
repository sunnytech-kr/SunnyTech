#!/bin/sh
set -eu
cd "$(dirname "$0")"
url=$(grep '^SPRING_DATASOURCE_URL=' ../IMAGES.md)
printf '%s\n' "$url" | sh check-tls.sh -
reject() {
  if result=$(printf '%s\n' "$@" | sh check-tls.sh - 2>&1); then
    echo "Invalid batch TLS configuration accepted" >&2
    exit 1
  fi
  case "$result" in
    *dummy-secret*) exit 1 ;;
  esac
}
reject "$url" "JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/app/truststore -Djavax.net.ssl.trustStorePassword=dummy-secret"
reject "$url" "JDK_JAVA_OPTIONS=-Djavax.net.ssl.trustStore=/app/truststore"
reject "$(echo "$url" | sed 's/VERIFY_IDENTITY/REQUIRED/')"
reject "$(echo "$url" | sed 's/rds.p12/truststore/')"
reject "SPRING_DATASOURCE_PASSWORD=dummy-secret"
