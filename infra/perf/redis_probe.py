"""Disposable cache-aside probe. No business API, account or inventory is cached."""
import json
import os
import secrets
import threading
import time
from argparse import Namespace
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pymysql
import redis
from redis.backoff import NoBackoff
from redis.retry import Retry

from baseline import docker
from read_cache import Cache
from seed import run

READS = {
    "plant": "SELECT id,name,region,CAST(capacity_kw AS CHAR) FROM plant WHERE id=1",
    "generation": """SELECT MONTH(hour_at),COUNT(*),CAST(SUM(generation_kwh) AS CHAR)
      FROM generation_hourly WHERE plant_id=1 AND hour_at>='2025-01-01' AND hour_at<'2026-01-01'
        AND data_status='COMPLETE' AND generation_kwh IS NOT NULL
      GROUP BY MONTH(hour_at) ORDER BY MONTH(hour_at)""",
}
EDITS = {
    "plant": "UPDATE plant SET name=CONCAT(name,'!') WHERE id=1",
    "generation": """UPDATE generation_hourly SET generation_kwh=generation_kwh+1
      WHERE plant_id=1 AND hour_at='2025-01-01 12:00:00'""",
}


def check(test, label):
    if not test:
        raise RuntimeError(label)


def probe(compose, db):
    def connect():
        client = redis.Redis(host="127.0.0.1", port=port(compose, "cache", 6379),
                             password=os.environ["CACHE_PROBE_PASSWORD"],
                             socket_timeout=0.25, socket_connect_timeout=0.25,
                             retry=Retry(NoBackoff(), 0))
        client.ping()
        return client

    def query(statement):
        with db.cursor() as cur:
            cur.execute(statement)
            return [list(row) for row in cur.fetchall()]

    def measure(read, expected):
        timings, sources = [], Counter()
        for _ in range(200):
            start = time.perf_counter_ns()
            value, source = read()
            timings.append(time.perf_counter_ns() - start)
            check(value == expected, "response mismatch")
            sources[source] += 1
        return {"p95_ms": round(sorted(timings)[189] / 1e6, 4), "sources": dict(sources),
                "hit_pct": sources["hit"] / 2, "db_selects": 200 - sources["hit"]}

    cache = Cache(connect())
    results = {}
    old = {}
    for key, statement in READS.items():
        calls = Counter()

        def load():
            calls["db"] += 1
            return query(statement)

        for _ in range(10):
            expected = load()
            cache.get(key, load)
        cache.invalidate(key)
        calls.clear()
        direct = measure(lambda: (load(), "db"), expected)
        check(calls["db"] == 200, "DB baseline")
        calls.clear()
        cached = measure(lambda: cache.get(key, load), expected)
        check(calls["db"] == cached["db_selects"] == 1, "cache miss count")
        query(EDITS[key])  # Connection uses autocommit.
        check(cache.invalidate(key), "invalidation failed")
        fresh = load()
        check(fresh != expected and cache.get(key, load) == (fresh, "miss"), "stale read")
        old[key] = fresh

        # All workers hit the same expired key. Count actual loader invocations.
        cache.client.pexpire(key, 10)
        time.sleep(0.05)
        check(not cache.client.exists(key), "TTL did not expire")
        barrier = threading.Barrier(16, timeout=10)
        calls.clear()

        def reader(_):
            barrier.wait()
            return cache.get(key, load)

        with ThreadPoolExecutor(16) as pool:
            burst = list(pool.map(reader, range(16)))
        check(all(row == fresh for row, _ in burst) and calls["db"] == 1, "stampede")
        results[key] = {"direct": direct, "cached": cached,
                        "burst": dict(Counter(src for _, src in burst)), "invalidated": True}

    # Stop only the private Redis container, then model recovery with stale keys.
    compose("stop", "cache")
    for key, statement in READS.items():
        check(cache.get(key, lambda: query(statement)) == (old[key], "fallback"), "read outage")
        query(EDITS[key])
        check(not cache.invalidate(key), "unexpected availability")
        check(cache.get(key, lambda: query(statement)) == (query(statement), "fallback"), "write outage")
    compose("start", "cache")
    for attempt in range(30):
        try:
            cache.client = connect()
            break
        except redis.RedisError:
            if attempt == 29:
                raise
            time.sleep(0.2)
    for key, statement in READS.items():
        cache.client.set(key, json.dumps(old[key]), ex=60)
        fresh = query(statement)
        check(old[key] != fresh and cache.get(key, lambda: query(statement)) == (fresh, "miss"),
              "stale after restart")
        results[key]["outage_and_recovery"] = True

    # Reconcile actual seeded balances and inventory against both ledgers.
    mismatch = query("""
      SELECT COUNT(*) FROM account a JOIN
        (SELECT account_id,SUM(delta_krw) balance FROM cash_entry GROUP BY account_id) c
        ON a.id=c.account_id WHERE a.balance_krw<>c.balance
      UNION ALL SELECT COUNT(*) FROM holding h JOIN
        (SELECT account_id,plant_id,SUM(delta_units) units FROM unit_entry GROUP BY account_id,plant_id) u
        USING(account_id,plant_id) WHERE h.quantity<>u.units
    """)
    check(mismatch == [[0], [0]], "cash or inventory mismatch")
    results["ledger_mismatches"] = mismatch
    return results


def port(compose, service, container_port):
    return int(compose("port", service, str(container_port)).rsplit(":", 1)[1])


if __name__ == "__main__":
    project = "sunnytech-cache-" + secrets.token_hex(8)
    os.environ["CACHE_PROBE_PASSWORD"] = secrets.token_hex(24)
    os.environ["PERF_DB_PASSWORD"] = secrets.token_hex(24)

    def compose(*args):
        return docker(project, "-f", "redis.compose.yaml", *args)

    try:
        compose("up", "-d", "--wait", "api", "cache")
        compose("stop", "api")
        run(Namespace(members=400, plants=4, trades=400, hours=8760, seed=140,
                      reset=False, verify=False), project)
        with pymysql.connect(host="127.0.0.1", port=port(compose, "mysql", 3306),
                             user="perf", password=os.environ["PERF_DB_PASSWORD"],
                             database="sunnytech_perf", autocommit=True) as db:
            results = probe(compose, db)
        print(results)
        with Path("cache-results.json").open("x", encoding="utf8") as out:
            json.dump(results, out, indent=2)
            out.write("\n")
    finally:
        compose("down", "--volumes")
