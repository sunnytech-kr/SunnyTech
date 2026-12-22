"""Benchmark four independent settlement queues, including a stopped JVM."""
import argparse
import hashlib
import json
import re
import subprocess
import time
from functools import partial
from pathlib import Path

from payment import experiment
from seed import compose


def ledger(sql):
    counts = sql("""
      SELECT COUNT(*) FROM settlement WHERE status='COMPLETED' AND paid_total_krw=173500;
      SELECT COUNT(*) FROM dividend;
      SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND';
      SELECT COUNT(*) FROM cash_entry c JOIN ledger_event e ON e.id=c.event_id WHERE e.kind='DIVIDEND';
      SELECT COUNT(*) FROM (SELECT balance_after_krw,
        SUM(delta_krw) OVER(PARTITION BY account_id ORDER BY id) AS expected FROM cash_entry) x
        WHERE expected<>balance_after_krw;
    """).split()
    if counts != ["4", "2000", "2000", "4000", "0"]:
        raise RuntimeError(counts)
    rows = sql("""
      SELECT d.settlement_id,d.account_id,d.paid_amount_krw,a.balance_krw,
             c.delta_krw,x.account_id,x.delta_krw,x.balance_after_krw
      FROM dividend d JOIN settlement s ON s.id=d.settlement_id
      JOIN account a ON a.id=d.account_id JOIN ledger_event e ON e.dividend_id=d.id
      JOIN cash_entry c ON c.event_id=e.id AND c.account_id=a.id
      JOIN cash_entry x ON x.event_id=e.id AND x.id<c.id
      JOIN account b ON x.account_id=b.id AND b.kind='BUSINESS' AND b.plant_id=s.plant_id
      WHERE d.status='PAID' AND d.paid_amount_krw=347 AND d.scheduled_amount_krw=347
        AND c.delta_krw=347 AND x.delta_krw=-347 AND a.balance_krw=9990347
      ORDER BY d.settlement_id,d.account_id
    """)
    if len({row.split()[1] for row in rows.splitlines()}) != 2000:
        raise RuntimeError("Missing payout")
    return hashlib.sha256(rows.encode()).hexdigest()


def benchmark(project, size, docker, sql, metrics, *, interrupt):
    docker("stop", "api")
    args = ["-v", "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
            "api", "sh", "-ec", 'java -jar /app/batch.jar "$@"; cat /sys/fs/cgroup/memory.peak',
            "launch", "--settlement.run.enabled=true", "--settlement.payment.chunk-size=50",
            f"--settlement.run.parallelism={size}", "--settlement.run.measure-pool=true"]
    result = {"parallelism": size, "interrupted": interrupt}
    if interrupt:
        # Block only plant 1, inside its second payment transaction.
        sql("""
          CREATE TRIGGER pause_payout BEFORE INSERT ON cash_entry FOR EACH ROW
          SET @pause=IF(NEW.account_id=257 AND NEW.delta_krw=347,SLEEP(40),0);
        """, True)
        name = project + "-interrupted"
        docker("run", "-d", "--no-deps", "--name", name, *args)
        for _ in range(50):
            progress = sql("""
              SELECT COUNT(*) FROM settlement WHERE status='COMPLETED';
              SELECT paid_total_krw FROM settlement WHERE id=1;
              SELECT COUNT(*) FROM operation_log WHERE status='COMPLETED';
            """).split()
            if progress == ["3", "17350", "3"]:
                break
            time.sleep(0.5)
        else:
            raise RuntimeError(progress)
        # This container was created in the random disposable project above.
        subprocess.run([*compose(project)[:3], "kill", name], check=True)
        sql("DROP TRIGGER pause_payout", True)
        run_id = int(sql("SELECT id FROM operation_log WHERE settlement_id=1"))
        docker("run", "--rm", "--no-deps", "-T", *args,
               f"--settlement.run.recover-interrupted-id={run_id}", "--settlement.run.worker-stopped=true")
        state = sql("""
          SELECT status FROM operation_log WHERE settlement_id=1;
          SELECT COUNT(*) FROM dividend WHERE settlement_id=1 AND status='PAID';
          SELECT COUNT(*) FROM dividend WHERE settlement_id=1 AND status='PENDING';
        """).split()
        if state != ["PARTIAL_FAILED", "50", "450"]:
            raise RuntimeError(state)
        result["before_retry"] = state
        sql("""INSERT INTO operation_log(settlement_id,operation_type,status,active_range_key)
               VALUES(1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')""")
    before = metrics()
    logs = docker("run", "--rm", "--no-deps", "-T", *args)
    result["peak_bytes"] = int(logs.splitlines()[-1])
    pool = re.search(r"SETTLEMENT_POOL acquisitions=(\d+) acquire_ns=(\d+) max_ns=(\d+) timeouts=(\d+)", logs)
    if not pool:
        raise RuntimeError(logs[-1200:])
    result.update(dict(zip(("acquisitions", "acquire_ns", "max_ns", "timeouts"), map(int, pool.groups()))))
    result.update({k: v-before[k] for k, v in metrics().items() if k.startswith(("Innodb", "lock_"))})
    try:
        result["ledger"] = ledger(sql)
    except RuntimeError:
        print(sql("SELECT settlement_id,status,failure_code FROM operation_log"))
        print(sql("SELECT STEP_NAME,LEFT(EXIT_MESSAGE,400) FROM BATCH_STEP_EXECUTION WHERE STATUS='FAILED'"))
        print([line[:300] for line in logs.splitlines()
               if "ERROR" in line or "Caused by:" in line][:12])
        raise
    if interrupt:
        jobs = sql("SELECT COUNT(*) FROM BATCH_JOB_INSTANCE; SELECT COUNT(*) FROM BATCH_JOB_EXECUTION").split()
        if jobs != ["4", "5"]:
            raise RuntimeError(jobs)
        result["jobs"] = jobs
    else:
        completed, ms = sql("""
          SELECT COUNT(*),TIMESTAMPDIFF(MICROSECOND,MIN(started_at),MAX(completed_at))/1000
          FROM operation_log WHERE operation_type='SETTLEMENT_RUN' AND status='COMPLETED'
        """).split()
        if completed != "4":
            raise RuntimeError(completed)
        result["elapsed_ms"] = float(ms)
        result["recipients_s"] = round(2000000 / float(ms), 2)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", nargs="+", choices=("1", "2", "4", "stop"))
    args = parser.parse_args()
    for case in args.cases:
        path = Path(f"parallel-{case}.json")
        if path.exists():
            raise FileExistsError(path)
        result = experiment(4 if case == "stop" else int(case),
                            partial(benchmark, interrupt=case == "stop"))
        if case != "1" and result["ledger"] != json.loads(Path("parallel-1.json").read_text())["ledger"]:
            raise RuntimeError("Parallel and sequential postings differ")
        print(result, flush=True)
        with path.open("x", encoding="utf8") as out:
            print(json.dumps(result), file=out)
