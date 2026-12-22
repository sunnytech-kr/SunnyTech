"""Measure API trades during payout on a fresh fixture per scenario."""
import json
import argparse
import os
import secrets
import subprocess
from functools import partial
from pathlib import Path
from statistics import median

from payment import experiment
from seed import HERE, compose


def k6(project, rate, seconds):
    return [*compose(project), "run", "--rm", "--no-deps", "-T",
            "-e", "PERF_MEMBER_PASSWORD", "-e", "RUN_ID=" + secrets.token_hex(8),
            "-e", f"RATE={rate}", "-e", f"SECONDS_LOAD={seconds}",
            "-v", "./concurrent.js:/scripts/concurrent.js:ro",
            "k6", "run", "--quiet", "/scripts/concurrent.js"]


def workload(project, size, docker, sql, metrics, *, pilot):
    command = k6(project, 40, 30) if pilot else k6(project, 25, 45)
    warm = 0
    if not pilot:
        raw = subprocess.check_output(k6(project, 25, 5), cwd=HERE, text=True)
        warm = json.loads(raw.removeprefix("RESULT "))["requests"]
    before = metrics()
    with subprocess.Popen(command, cwd=HERE, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, encoding="utf8", errors="replace") as proc:
        for line in proc.stderr:
            if "READY" in line:
                break
        else:
            raise RuntimeError("k6 setup failed")
        if size:
            docker("run", "--rm", "--no-deps", "-T", "-v",
                   "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
                   "api", "java", "-jar", "/app/batch.jar", "--settlement.run.enabled=true",
                   f"--settlement.payment.chunk-size={size}")
        out, err = proc.communicate(timeout=90)
        if proc.returncode not in (0, 99):
            raise RuntimeError(err[-500:])
    result = json.loads(out.removeprefix("RESULT "))
    result.update(size=size, warm=warm, **{k: v-before[k] for k, v in metrics().items() if k not in ("ps","commits")})
    if size:
        rows = sql("""
          SELECT o.settlement_id,TIMESTAMPDIFF(MICROSECOND,o.started_at,o.completed_at)/1000,
                 TIMESTAMPDIFF(MICROSECOND,b.START_TIME,b.END_TIME)/1000,
                 (SELECT COUNT(*) FROM trade t JOIN dividend d ON d.account_id=t.account_id
                    AND d.settlement_id=o.settlement_id WHERE t.id>2000
                    AND t.executed_at BETWEEN p.first_pay AND p.last_pay)
          FROM operation_log o JOIN BATCH_STEP_EXECUTION b ON b.JOB_EXECUTION_ID=o.job_execution_id
          JOIN (SELECT settlement_id,MIN(paid_at) first_pay,MAX(paid_at) last_pay FROM dividend
                GROUP BY settlement_id) p ON p.settlement_id=o.settlement_id
          WHERE b.STEP_NAME='payMonthlySettlement' AND o.status='COMPLETED' ORDER BY o.settlement_id
        """).splitlines()
        result["jobs"] = [list(map(float, row.split())) for row in rows]
        if len(rows) != 4:
            raise RuntimeError(result)
        result["total_ms"], result["pay_ms"] = [median(r[i] for r in result["jobs"][1:]) for i in (1, 2)]
        result["covered"] = bool(int(sql(f"""
          SELECT MIN(paid_at) >= (SELECT MIN(executed_at) FROM trade WHERE id>{2000+warm})
             AND MAX(paid_at) <= (SELECT MAX(executed_at) FROM trade WHERE id>2000)
          FROM dividend
        """))) and all(job[3] > 0 for job in result["jobs"])
    counts = sql("""
        SELECT COUNT(*) FROM trade WHERE id>2000;
        SELECT COUNT(*) FROM account a LEFT JOIN
          (SELECT account_id,SUM(delta_krw) net FROM cash_entry GROUP BY account_id) c
          ON a.id=c.account_id WHERE a.balance_krw<>COALESCE(c.net,0);
        SELECT COUNT(*) FROM holding h LEFT JOIN
          (SELECT account_id,plant_id,SUM(delta_units) net FROM unit_entry GROUP BY account_id,plant_id) u
          USING(account_id,plant_id) WHERE h.quantity<>COALESCE(u.net,0)
          OR (h.account_id<=2000 AND (h.quantity<>1 OR h.acquisition_cost_krw<>10000));
        SELECT COUNT(*) FROM dividend;
        SELECT COUNT(DISTINCT d.account_id) FROM dividend d JOIN account a ON a.id=d.account_id
          JOIN ledger_event e ON e.dividend_id=d.id JOIN cash_entry c ON c.event_id=e.id
          JOIN cash_entry x ON x.event_id=e.id AND x.account_id<>a.id
          WHERE d.status='PAID' AND d.paid_amount_krw=347 AND a.balance_krw=9990347
          AND c.account_id=a.id AND c.delta_krw=347 AND x.delta_krw=-347;
        SELECT COUNT(*) FROM (SELECT e.id FROM ledger_event e JOIN cash_entry c ON c.event_id=e.id
          WHERE e.trade_id>2000 GROUP BY e.id HAVING COUNT(*)=2 AND SUM(c.delta_krw)=0) t;
        SELECT COUNT(*) FROM (SELECT e.id FROM ledger_event e JOIN unit_entry u ON u.event_id=e.id
          WHERE e.trade_id>2000 GROUP BY e.id HAVING COUNT(*)=2 AND SUM(u.delta_units)=0) t;
    """)
    result["checks"] = list(map(int, counts.split()))
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pilot", action="store_true", help="Run cold at 40 pairs/s for 30s")
    pilot = parser.parse_args().pilot
    os.environ["PERF_MEMBER_PASSWORD"] = secrets.token_urlsafe(24)
    path = Path("pilot-results.jsonl" if pilot else "concurrent-results.jsonl")
    with path.open("x", encoding="utf8") as output:
        for size in (0, 1, 10, 50, 100, 500):
            result = experiment(size, partial(workload, pilot=pilot))
            print(result, flush=True)
            output.write(json.dumps(result) + "\n")
            output.flush()
            trades = result["requests"] - result["errors"] + result["warm"]
            paid = 2000 if size else 0
            if result["checks"] != [trades, 0, 0, paid, paid, trades, trades]:
                raise RuntimeError("Ledger verification failed")
