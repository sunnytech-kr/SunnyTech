"""Benchmark the real monthly settlement job on an ephemeral MySQL database."""
from argparse import ArgumentParser, Namespace
import secrets
import subprocess

from seed import HERE, compose, run


def measure(project, single):
    def docker(*args, **kwargs):
        return subprocess.run([*compose(project), *args], cwd=HERE, check=True, **kwargs)

    def sql(query):
        return docker("exec", "-T", "mysql", "sh", "-ec",
                      'MYSQL_PWD="$MYSQL_PASSWORD" mysql -uperf -NB sunnytech_perf',
                      input=query, text=True, stdout=subprocess.PIPE).stdout.strip()

    def counters():
        rows = sql("SHOW GLOBAL STATUS WHERE Variable_name IN "
                   "('Innodb_row_lock_waits','Innodb_row_lock_time','Com_insert')")
        return {k: int(v) for k, v in (row.split() for row in rows.splitlines())}

    run(Namespace(members=400, plants=4, trades=400, hours=1416, seed=140,
                  reset=False, verify=False), project)
    sql((HERE / "batch.sql").read_text(encoding="utf-8"))
    before = counters()
    overrides = ["-e", "BATCH_REWRITE_BATCHED_STATEMENTS=false",
                 "-e", "SETTLEMENT_DIVIDEND_BATCH_SIZE=1"] if single else []
    docker("run", "--rm", "--no-deps", "-T", *overrides, "-v",
           "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
           "api", "java", "-jar", "/app/batch.jar", "--settlement.run.enabled=true")
    after = counters()
    for key in ("Innodb_row_lock_waits", "Innodb_row_lock_time", "Com_insert"):
        print(key, after[key] - before[key])
    rows = sql("""
      SELECT o.settlement_id,TIMESTAMPDIFF(MICROSECOND,o.started_at,o.completed_at)/1000,
             COUNT(*),SUM(d.paid_amount_krw)
      FROM operation_log o JOIN settlement s ON s.id=o.settlement_id
      JOIN dividend d ON d.settlement_id=s.id JOIN account a ON a.id=d.account_id
      JOIN ledger_event e ON e.dividend_id=d.id
      JOIN cash_entry c ON c.event_id=e.id AND c.account_id=a.id
      WHERE o.status='COMPLETED' AND s.status='COMPLETED' AND d.status='PAID'
        AND d.paid_amount_krw=348 AND d.paid_amount_krw=d.scheduled_amount_krw
        AND c.delta_krw=d.paid_amount_krw
        AND c.balance_after_krw=a.balance_krw AND a.balance_krw=9990000+d.paid_amount_krw
      GROUP BY o.settlement_id,o.started_at,o.completed_at ORDER BY o.settlement_id
    """)
    print("job\tms\tpaid\tKRW (job 1 is warmup)")
    print(rows)
    if len(rows.splitlines()) != 4 or any(
            row.split()[2:] != ["100", "34800"] for row in rows.splitlines()):
        raise RuntimeError("Unexpected payout or ledger totals")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--single", action="store_true", help="Use one INSERT per dividend")
    args = parser.parse_args()
    name = "sunnytech-batch-test-" + secrets.token_hex(8)
    command = compose(name)
    try:
        subprocess.run([*command, "up", "-d", "--wait", "api"], cwd=HERE, check=True)
        subprocess.run([*command, "stop", "api"], cwd=HERE, check=True)
        measure(name, args.single)
    finally:
        subprocess.run([*command, "down", "--volumes"], cwd=HERE, check=True)
