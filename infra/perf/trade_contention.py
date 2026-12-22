"""PERF-05: compare 16 independent accounts on one vs four plants."""
import json
import os
import re
import secrets
import subprocess

from payment import experiment
from seed import HERE
from trade_load import k6


def workload(project, mode, docker, sql, metrics):
    def run(pairs):
        command = k6(project, 1, 1)
        index = command.index("k6")
        command[index:index] = ["-e", f"CONTENTION={mode}", "-e", f"PAIRS_PER_VU={pairs}"]
        output = subprocess.check_output(command, cwd=HERE, text=True, timeout=330)
        result = json.loads(output.removeprefix("RESULT "))
        if (result["requests"] != 16 * pairs * 2 or result["dropped"]
                or result["errors"] or not result["seconds"]):
            raise RuntimeError(result)
        return result

    warm = run(10)
    before = metrics()
    result = run(100)
    after = metrics()
    result["mode"] = mode
    for name in ("Innodb_row_lock_waits", "Innodb_row_lock_time", "lock_deadlocks"):
        result[name] = after[name] - before[name]
    expected = warm["requests"] + result["requests"]
    if os.getenv("PERF_VARIANT") == "queue":
        logs = docker("logs", "--no-color", "api")
        waits = [int(v) for v in re.findall(r"PERF_QUEUE_NS=(\d+)", logs)]
        result["queue_samples"] = len(waits)
        if len(waits) == expected:
            samples = sorted(waits[warm["requests"]:])
            result["queue_p99_ms"] = samples[(99 * len(samples) - 1) // 100] / 1e6
            result["queue_mean_ms"] = sum(samples) / len(samples) / 1e6
    counts = sql("""
        SELECT COUNT(*), COUNT(DISTINCT plant_id), COUNT(DISTINCT member_id)
          FROM trade WHERE id > 2000;
        SELECT COUNT(*) FROM account a LEFT JOIN
          (SELECT account_id,SUM(delta_krw) net FROM cash_entry GROUP BY account_id) c
          ON c.account_id=a.id WHERE a.balance_krw<>COALESCE(c.net,0);
        SELECT COUNT(*) FROM holding h LEFT JOIN
          (SELECT account_id,plant_id,SUM(delta_units) net FROM unit_entry GROUP BY account_id,plant_id) u
          USING(account_id,plant_id) WHERE h.quantity<>COALESCE(u.net,0);
        SELECT COUNT(*) FROM (SELECT e.id FROM ledger_event e JOIN cash_entry c ON c.event_id=e.id
          WHERE e.trade_id>2000 GROUP BY e.id HAVING COUNT(*)=2 AND SUM(c.delta_krw)=0) t;
        SELECT COUNT(*) FROM (SELECT e.id FROM ledger_event e JOIN unit_entry u ON u.event_id=e.id
          WHERE e.trade_id>2000 GROUP BY e.id HAVING COUNT(*)=2 AND SUM(u.delta_units)=0) t;
    """)
    result["checks"] = list(map(int, counts.split()))
    if result["checks"] != [expected, 1 if mode == "hot" else 4, 16, 0, 0, expected, expected]:
        raise RuntimeError(result)
    return result


if __name__ == "__main__":
    os.environ["PERF_MEMBER_PASSWORD"] = secrets.token_urlsafe(24)
    os.environ["PERF_DB_PASSWORD"] = secrets.token_hex(24)
    for mode in ("hot", "spread"):
        print(json.dumps(experiment(mode, workload)), flush=True)
