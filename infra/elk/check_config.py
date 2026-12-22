"""Inspect rendered Compose in memory. Never print its secrets."""
import json
import subprocess
import sys


def check(condition, message):
    if not condition:
        raise SystemExit(message)


def check_tls(name, hostname):
    certificate = subprocess.check_output(
        ["openssl", "x509", "-in", f".private/{name}.crt", "-pubkey", "-noout"]
    )
    key = subprocess.check_output(
        ["openssl", "pkey", "-in", f".private/{name}.key", "-pubout"]
    )
    check(certificate == key, f"{hostname} TLS key mismatch")


config = json.load(sys.stdin)
services = config["services"]
check(config["networks"]["logs"]["internal"], "Log network must be internal")
for name in ("es", "setup", "logstash"):
    service = services[name]
    check(not service.get("ports"), f"Exposed port on {name}")
    check(set(service["networks"]) == {"logs"}, f"Unexpected network on {name}")

ports = services["kibana"]["ports"]
check(len(ports) == 1 and ports[0]["host_ip"] == "127.0.0.1"
      and ports[0]["target"] == 5601, "Kibana must be local only")
check(services["kibana"]["environment"]["SERVER_SSL_ENABLED"] == "true", "Missing UI TLS")
es = services["es"]["environment"]
for key in ("xpack.security.enabled", "xpack.security.http.ssl.enabled"):
    check(es[key] == "true", f"Missing {key}")

for name in ("api", "logstash"):
    mounts = {mount["target"]: mount for mount in services[name]["volumes"]}
    access = mounts["/access"]
    check(access["source"] == "access" and access["type"] == "volume", "Wrong log volume")
    check(bool(access.get("read_only")) == (name == "logstash"), "Wrong log permissions")
    check("/var/run/docker.sock" not in mounts, "Docker socket mounted")

for name in ("batch", "logstash"):
    mounts = {mount["target"]: mount for mount in services[name]["volumes"]}
    logs = mounts["/settlement"]
    check(logs["source"] == "settlement-logs" and logs["type"] == "volume",
          "Wrong settlement volume")
    check(bool(logs.get("read_only")) == (name == "logstash"), "Wrong settlement permissions")

check_tls("ui", "Kibana")
check_tls("es", "Elasticsearch")
print("PASS: private network, loopback UI, TLS key pairs and log volume permissions")
