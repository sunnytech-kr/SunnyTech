#!/bin/sh
# Never print environment values. They may contain credentials.
set -eu
awk '
  /^[[:space:]]*(JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)=/ && /-Djavax[.]net[.]ssl[.]trustStore/ {
    globalStore = 1
  }
  /^[[:space:]]*SPRING_DATASOURCE_URL=/ {
    jdbc = /[?&]sslMode=VERIFY_IDENTITY(&|$)/ &&
           /[?&]trustCertificateKeyStoreUrl=file:\/app\/rds[.]p12(&|$)/ &&
           /[?&]trustCertificateKeyStoreType=PKCS12(&|$)/
  }
  END {
    if (globalStore) print "Remove the JVM-wide trustStore override from batch.env"
    if (!jdbc) print "Check JDBC VERIFY_IDENTITY and PKCS12 file:/app/rds.p12 in batch.env"
    if (globalStore || !jdbc) exit 1
  }
' "${1:-/etc/sunnytech/batch.env}" >&2
