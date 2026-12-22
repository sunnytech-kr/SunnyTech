"""Run from infra/perf after building api.jar and batch.jar."""
import csv
import os
import secrets
import subprocess as sp
from argparse import Namespace
from pathlib import Path

from seed import HERE, compose, run


def run_batch(docker, size):
    docker("run", "--rm", "--no-deps", "-T", "-v",
           "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
           "api", "java", "-jar", "/app/batch.jar", "--settlement.run.enabled=true",
           f"--settlement.payment.chunk-size={size}")


def experiment(size, workload=None, *, recipients=500, inspect=None, batch=run_batch):
    project = "sunnytech-payment-" + secrets.token_hex(8)

    def docker(*args, stdin=None):
        result = sp.run([*compose(project), *args], input=stdin, cwd=HERE,
                        capture_output=True, text=True, encoding="utf8", errors="replace")
        if result.returncode:
            raise RuntimeError((result.stdout + result.stderr)[-1500:])
        return result.stdout.strip()

    def sql(query, root=False):
        auth = ('"$MYSQL_ROOT_PASSWORD" mysql -uroot' if root
                else '"$MYSQL_PASSWORD" mysql -uperf')
        return docker("exec", "-T", "mysql", "sh", "-ec",
                      f"MYSQL_PWD={auth} -NB sunnytech_perf", stdin=query)

    def metrics():
        rows = sql("""
          SELECT 'commits',COALESCE(SUM(COUNT_STAR),0) FROM performance_schema.events_statements_summary_by_digest
            WHERE SCHEMA_NAME='sunnytech_perf' AND DIGEST_TEXT='COMMIT';
          SELECT 'ps',COALESCE(SUM(SUM_TIMER_WAIT),0) FROM performance_schema.events_statements_summary_by_digest
            WHERE SCHEMA_NAME='sunnytech_perf' AND DIGEST_TEXT='COMMIT';
          SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_row_lock_waits','Innodb_row_lock_time');
          SELECT NAME,COUNT FROM information_schema.innodb_metrics
            WHERE NAME='lock_deadlocks' AND STATUS='enabled';
        """, True)
        return {k: int(v) for k, v in (row.split() for row in rows.splitlines())}

    try:
        os.environ["MYSQL_ROOT_PASSWORD"] = secrets.token_hex(18)
        docker('-f','-','up','-d','--wait','api',stdin='services:\n  mysql:\n    environment:\n      MYSQL_RANDOM_ROOT_PASSWORD: ""\n      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD}\n')
        if workload is None:
            docker("stop", "api")
        members = 4 * recipients
        run(Namespace(members=members, plants=4, trades=members, hours=1416,
                      seed=140, reset=False, verify=False), project)
        sql((HERE / "batch.sql").read_text(encoding="utf8"))
        if workload:
            return workload(project, size, docker, sql, metrics)
        before = metrics()
        batch(docker, size)
        delta = {k: v - before[k] for k, v in metrics().items()}
        times = sql("""
          SELECT o.settlement_id,TIMESTAMPDIFF(MICROSECOND,o.started_at,o.completed_at)/1000,
                 TIMESTAMPDIFF(MICROSECOND,b.START_TIME,b.END_TIME)/1000
          FROM operation_log o JOIN BATCH_STEP_EXECUTION b ON b.JOB_EXECUTION_ID=o.job_execution_id
          WHERE b.STEP_NAME='payMonthlySettlement' AND o.status='COMPLETED' ORDER BY o.settlement_id
        """).splitlines()
        paid = sql("""
          SELECT d.settlement_id,d.account_id,d.paid_amount_krw,a.balance_krw,c.delta_krw,x.delta_krw
          FROM dividend d JOIN settlement s ON s.id=d.settlement_id
          JOIN account a ON a.id=d.account_id JOIN ledger_event e ON e.dividend_id=d.id
          JOIN cash_entry c ON c.event_id=e.id AND c.account_id=a.id
          JOIN cash_entry x ON x.event_id=e.id AND x.account_id<>a.id
          WHERE s.status='COMPLETED' AND d.status='PAID'
            AND d.scheduled_amount_krw=d.paid_amount_krw AND c.delta_krw=d.paid_amount_krw
            AND x.delta_krw=-c.delta_krw AND c.balance_after_krw=a.balance_krw
            AND a.balance_krw=9990000+c.delta_krw ORDER BY d.settlement_id,d.account_id
        """).splitlines()
        if (len(times) != 4 or len(paid) != members or delta["commits"] <= 0
                or len({row.split()[1] for row in paid}) != members
                or int(sql("SELECT COUNT(*) FROM dividend")) != members):
            raise RuntimeError((times, delta, len(paid)))
        if inspect:
            inspect(sql)
        return [size, *(float(t) for row in times for t in row.split()[1:]),
                delta["commits"], round(delta["ps"] / 1e9, 3), delta["Innodb_row_lock_waits"],
                delta["Innodb_row_lock_time"], delta["lock_deadlocks"]], paid
    finally:
        docker("down", "--volumes")


if __name__ == "__main__":
    with Path("payment-results.csv").open("x", newline="") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(["size", "warm_ms", "warm_pay_ms", "total1_ms", "pay1_ms",
                         "total2_ms", "pay2_ms", "total3_ms", "pay3_ms", "commits",
                         "commit_ms", "row_waits", "row_wait_ms", "deadlocks"])
        baseline = None
        for size in (1, 10, 50, 100, 500):
            row, paid = experiment(size)
            if baseline is None:
                baseline = paid
            elif paid != baseline:
                raise RuntimeError(f"Payout mismatch at size {size}")
            print(row, paid[0], flush=True)
            writer.writerow(row)
            output.flush()
