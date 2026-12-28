"""Disposable MySQL/Spring API + batch resource-budget experiment (no production I/O)."""
import argparse
import json
import os
import re
import secrets
import statistics
import threading
import time
from functools import partial
from pathlib import Path

import payment
import seed
import trade_load

HERE = seed.HERE
OVERRIDE = HERE / ".resource-budget.generated.yaml"
# Every case gets the same CPU/RAM budget. Compose run inherits the API service
# limits for the separate batch container. Never run against the production YAML.
LIMITS = """
services:
  api:
    cpus: 1.0
    mem_limit: 1g
    memswap_limit: 1g
  mysql:
    cpus: 1.0
    mem_limit: 1g
    memswap_limit: 1g
  k6:
    cpus: 0.75
    mem_limit: 512m
    memswap_limit: 512m
"""


def headers(docker, name):
    raw = docker("exec", "-T", name, "sh", "-ec",
                 "cat /sys/fs/cgroup/memory.current; cat /sys/fs/cgroup/memory.peak; "
                 "cat /sys/fs/cgroup/memory.max; cat /sys/fs/cgroup/cpu.max; "
                 "cat /sys/fs/cgroup/cpu.stat; cat /sys/fs/cgroup/memory.events")
    return raw


def snapshot(docker):
    raw = docker("exec", "-T", "api", "bash", "-ec", """
      cat /sys/fs/cgroup/memory.current
      cat /sys/fs/cgroup/memory.peak
      exec 3<>/dev/tcp/127.0.0.1/9091
      printf 'GET /actuator/prometheus HTTP/1.0\r\n\r\n' >&3
      grep -E '^hikaricp_connections_(active|pending|max|timeout_total)(\\{| )' <&3 || true
    """)
    lines = raw.splitlines()
    out = {"api_memory_current_bytes": int(lines[0]), "api_memory_peak_bytes": int(lines[1])}
    for line in lines[2:]:
        name, value = line.rsplit(" ", 1)
        out[name.split("{")[0]] = float(value)
    return out


def summarize(samples):
    if not samples:
        raise RuntimeError("No API resource observations")
    return {key: max(s[key] for s in samples if key in s)
            for key in set().union(*(s.keys() for s in samples))}


def scenario(project, size, docker, sql, metrics, *, parallelism):
    result = {"parallelism": parallelism, "budget": {"api_cpus": 1, "batch_cpus": 1,
                                                    "mysql_cpus": 1, "memory_mib_each": 1024}}
    result["api_cgroup_before"] = headers(docker, "api")
    result["mysql_cgroup_before"] = headers(docker, "mysql")
    samples, sample_errors = [], []
    finished = threading.Event()

    def observe():
        while not finished.is_set():
            try:
                samples.append(snapshot(docker))
            except Exception as exc:
                sample_errors.append(str(exc)[-300:])
            finished.wait(1.0)

    def batch(docker, size):
        logs = docker("run", "--rm", "--no-deps", "-T", "-v",
                      "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
                      "api", "sh", "-ec",
                      'java -jar /app/batch.jar "$@"; '
                      'printf "RESOURCE_BATCH_PEAK "; cat /sys/fs/cgroup/memory.peak; '
                      'printf "RESOURCE_BATCH_LIMIT "; cat /sys/fs/cgroup/memory.max; '
                      'printf "RESOURCE_BATCH_CPU "; cat /sys/fs/cgroup/cpu.max',
                      "batch", "--settlement.run.enabled=true",
                      f"--settlement.payment.chunk-size={size}",
                      f"--settlement.run.parallelism={parallelism}",
                      "--settlement.run.measure-pool=true")
        peak = re.search(r"RESOURCE_BATCH_PEAK (\d+)", logs)
        limit = re.search(r"RESOURCE_BATCH_LIMIT (\d+)", logs)
        cpu = re.search(r"RESOURCE_BATCH_CPU ([^\r\n]+)", logs)
        pool = re.search(r"SETTLEMENT_POOL acquisitions=(\d+) acquire_ns=(\d+) max_ns=(\d+) timeouts=(\d+)", logs)
        if not (peak and limit and cpu and pool):
            raise RuntimeError(logs[-1800:])
        result.update(batch_peak_bytes=int(peak[1]), batch_limit_bytes=int(limit[1]),
                      batch_cpu_limit=cpu[1],
                      batch_pool=dict(zip(("acquisitions", "acquire_ns", "max_ns", "timeouts"),
                                          map(int, pool.groups()))))
        if result["batch_limit_bytes"] != 1024**3:
            raise RuntimeError("Batch resource limit not applied")

    sampler = threading.Thread(target=observe, daemon=True)
    try:
        sampler.start()
        load = trade_load.workload(project, size, docker, sql, metrics, pilot=False, batch=batch)
    finally:
        finished.set()
        sampler.join()
    result.update(load)
    result["api_cgroup_after"] = headers(docker, "api")
    result["mysql_cgroup_after"] = headers(docker, "mysql")
    result["sample_count"] = len(samples)
    result["sample_errors"] = sample_errors
    result["sample_max"] = summarize(samples)
    completed, elapsed = sql("""
        SELECT COUNT(*),TIMESTAMPDIFF(MICROSECOND,MIN(started_at),MAX(completed_at))/1000
        FROM operation_log WHERE operation_type='SETTLEMENT_RUN' AND status='COMPLETED'
    """).split()
    result["batch_elapsed_ms"] = float(elapsed)
    result["recipients"] = 2000
    trades = result["requests"] - result["errors"] + result["warm"]
    result["ledger_ok"] = completed == "4" and result["checks"] == [trades, 0, 0, 2000, 2000, trades, trades]
    print("RESOURCE_RESULT " + json.dumps(result, ensure_ascii=False), flush=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--order", nargs="+", type=int, choices=(1, 2, 4), required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.output.exists() or OVERRIDE.exists():
        raise FileExistsError("Refusing to overwrite an existing measurement/override")
    if not args.output.parent.is_dir():
        raise FileNotFoundError(args.output.parent)
    if len(args.order) != 3 or set(args.order) != {1, 2, 4}:
        parser.error("Run each parallelism once per repetition")
    os.environ["PERF_DB_PASSWORD"] = secrets.token_hex(16)
    os.environ["PERF_MEMBER_PASSWORD"] = secrets.token_urlsafe(24)
    base_compose = seed.compose

    def limited(project):
        return [*base_compose(project), "-f", str(OVERRIDE)]

    OVERRIDE.write_text(LIMITS, encoding="utf8")
    try:
        # Existing helpers all use freshly generated, isolated project names.
        seed.compose = payment.compose = trade_load.compose = limited
        with args.output.open("x", encoding="utf8") as output:
            failed = False
            for parallelism in args.order:
                try:
                    result = payment.experiment(50, partial(scenario, parallelism=parallelism))
                except Exception as exc:
                    result = {"parallelism": parallelism, "failure": repr(exc)}
                    print("RESOURCE_RESULT " + json.dumps(result), flush=True)
                output.write(json.dumps(result, ensure_ascii=False) + "\n")
                output.flush()
                failed |= bool(result.get("failure")) or not result.get("ledger_ok", False)
            if failed:
                raise RuntimeError("At least one case failed; retain the raw results")
    finally:
        OVERRIDE.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
