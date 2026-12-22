"""Compare cumulative payout SQL optimizations on disposable MySQL 8.4 databases."""
import argparse
import hashlib
import json
import os
import secrets
from functools import partial
from pathlib import Path
from statistics import median

from payment import experiment
from trade_load import workload

MODES = ("single", "accounts", "cash", "bulk")


def counters(sql):
    rows = sql("""
        SHOW GLOBAL STATUS WHERE Variable_name IN
          ('Com_select','Com_insert','Com_update','Com_delete');
    """, True)
    return {key: int(value) for key, value in (row.split() for row in rows.splitlines())}


def check_ledger(sql, recipients=500):
    # Expected per-person payout for each fixed seed-140 fixture (#156).
    amount = {500: 347, 1000: 345, 5000: 332}[recipients]
    members = 4 * recipients
    # Reconstruct every account balance in posting order, including opening entries.
    mismatch = sql(f"""
        SELECT COUNT(*) FROM (
          SELECT balance_after_krw, SUM(delta_krw) OVER (
            PARTITION BY account_id ORDER BY id ROWS UNBOUNDED PRECEDING) running_balance
          FROM cash_entry
        ) c WHERE balance_after_krw<>running_balance;
        SELECT COUNT(*) FROM settlement WHERE status='COMPLETED' AND paid_total_krw={amount * recipients};
        SELECT COUNT(*) FROM dividend;
        SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND';
    """)
    if mismatch.splitlines() != ["0", "4", str(members), str(members)]:
        raise RuntimeError(f"Ledger counts: {mismatch}")
    rows = sql(f"""
        SELECT d.settlement_id,d.account_id,d.paid_amount_krw,a.balance_krw,
               x.account_id,x.delta_krw,x.balance_after_krw,c.delta_krw
        FROM dividend d JOIN settlement s ON s.id=d.settlement_id
        JOIN account a ON a.id=d.account_id
        JOIN ledger_event e ON e.dividend_id=d.id AND e.kind='DIVIDEND'
        JOIN cash_entry x ON x.event_id=e.id
        JOIN account b ON b.id=x.account_id AND b.kind='BUSINESS' AND b.plant_id=s.plant_id
        JOIN cash_entry c ON c.event_id=e.id AND c.account_id=a.id AND c.id>x.id
        WHERE d.status='PAID' AND d.scheduled_amount_krw={amount} AND d.paid_amount_krw={amount}
          AND x.delta_krw=-{amount} AND c.delta_krw={amount} AND a.balance_krw=9990000+{amount}
        ORDER BY d.settlement_id,e.id
    """)
    ids = [int(line.split()[1]) for line in rows.splitlines()]
    if len(set(ids)) != members or len(ids) != members:
        raise RuntimeError(f"Unexpected recipient count: {len(ids)}")
    return hashlib.sha256(rows.encode()).hexdigest()


def scenario(project, size, docker, sql, metrics, *, mode, concurrent, recipients):
    result = {"mode": mode, "chunk": size, "concurrent": concurrent, "recipients": recipients}

    def run(docker, size):
        before = counters(sql)
        logs = docker("run", "--rm", "--no-deps", "-T", "-v",
                      "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
                      "api", "sh", "-ec",
                      'java -jar /app/batch.jar --settlement.run.enabled=true "$@"; '
                      'cat /sys/fs/cgroup/memory.peak', "batch",
                      f"--settlement.payment.chunk-size={size}",
                      f"--settlement.payment.sql-mode={mode}")
        result["peak_bytes"] = int(logs.splitlines()[-1])
        result["sql"] = {key: value - before[key] for key, value in counters(sql).items()}

    if concurrent:
        load = workload(project, size, docker, sql, metrics, pilot=False, batch=run)
        trades = load["requests"] - load["errors"] + load["warm"]
        if load["checks"] != [trades, 0, 0, 2000, 2000, trades, trades]:
            raise RuntimeError(load)
        result.update(load)
    else:
        docker("stop", "api")
        before = metrics()
        run(docker, size)
        result.update({k: v - before[k] for k, v in metrics().items() if k != "ps"})
        times = sql("""
            SELECT o.settlement_id,TIMESTAMPDIFF(MICROSECOND,o.started_at,o.completed_at)/1000,
                   TIMESTAMPDIFF(MICROSECOND,b.START_TIME,b.END_TIME)/1000
            FROM operation_log o JOIN BATCH_STEP_EXECUTION b ON b.JOB_EXECUTION_ID=o.job_execution_id
            WHERE b.STEP_NAME='payMonthlySettlement' AND o.status='COMPLETED' ORDER BY o.settlement_id
        """)
        jobs = [list(map(float, line.split())) for line in times.splitlines()]
        if len(jobs) != 4:
            raise RuntimeError(times)
        result["jobs"] = jobs
        result["total_ms"], result["pay_ms"] = [median(j[i] for j in jobs[1:]) for i in (1, 2)]
    result["ledger"] = check_ledger(sql, recipients)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("modes", nargs="+", choices=MODES)
    parser.add_argument("--concurrent", action="store_true")
    parser.add_argument("--recipients", type=int, choices=(500, 1000, 5000), default=500)
    args = parser.parse_args()
    if args.concurrent and args.recipients != 500:
        parser.error("The concurrent trade fixture requires 500 recipients per plant")
    suffix = "" if args.recipients == 500 else f"-{args.recipients}"
    os.environ["PERF_MEMBER_PASSWORD"] = secrets.token_urlsafe(24)
    baseline = None
    for mode in args.modes:
        path = Path(f"sql-{mode}{suffix}{'-load' if args.concurrent else ''}.json")
        if path.exists():
            raise FileExistsError(path)
        run = partial(scenario, mode=mode, concurrent=args.concurrent, recipients=args.recipients)
        result = experiment(50, run, recipients=args.recipients)
        if baseline is None:
            baseline = result["ledger"]
        if result["ledger"] != baseline:
            raise RuntimeError(f"Posting order or amount mismatch in {mode}")
        with path.open("x", encoding="utf8") as out:
            print(json.dumps(result), file=out)
        print(result, flush=True)
