"""Inject a bulk cash-entry failure on the 65th recipient in a disposable project."""
import json
from pathlib import Path

from payment import experiment
from payment_sql import check_ledger


def restart(project, size, docker, sql, metrics):
    def pay():
        docker("run", "--rm", "--no-deps", "-T", "-v",
               "../../backend/batch/build/libs/batch.jar:/app/batch.jar:ro",
               "api", "java", "-jar", "/app/batch.jar", "--settlement.run.enabled=true",
               f"--settlement.payment.chunk-size={size}", "--settlement.payment.sql-mode=bulk")

    docker("stop", "api")
    target = int(sql("SELECT account_id FROM trade WHERE plant_id=1 ORDER BY account_id LIMIT 64,1"))
    sql(f"""
        UPDATE operation_log SET status='HOLD' WHERE settlement_id>1;
        ALTER TABLE cash_entry ADD CONSTRAINT fail_payment
          CHECK (account_id<>{target} OR delta_krw<>347);
    """)
    pay()
    partial = sql("""
        SELECT status FROM operation_log WHERE settlement_id=1;
        SELECT paid_total_krw FROM settlement WHERE id=1;
        SELECT COUNT(*) FROM dividend WHERE settlement_id=1 AND status='PAID';
        SELECT COUNT(*) FROM dividend WHERE settlement_id=1 AND status='PENDING';
        SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND';
        SELECT COUNT(*) FROM account WHERE kind='USER' AND balance_krw=9990347;
        SELECT COUNT(*) FROM cash_entry c JOIN ledger_event e ON e.id=c.event_id
          WHERE e.kind='DIVIDEND';
    """).splitlines()
    if partial != ["PARTIAL_FAILED", "17350", "50", "450", "50", "50", "100"]:
        raise RuntimeError(partial)
    sql("""
        ALTER TABLE cash_entry DROP CHECK fail_payment;
        INSERT INTO operation_log(settlement_id,operation_type,status,active_range_key)
          VALUES(1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1');
        UPDATE operation_log SET status='QUEUED' WHERE status='HOLD';
    """)
    pay()
    jobs = sql("""
        SELECT COUNT(DISTINCT b.JOB_INSTANCE_ID),COUNT(*) FROM operation_log o
          JOIN BATCH_JOB_EXECUTION b ON o.job_execution_id=b.JOB_EXECUTION_ID
          WHERE o.settlement_id=1
    """).split()
    if jobs != ["1", "2"]:
        raise RuntimeError(jobs)
    return {"target": target, "partial": partial, "jobs": jobs, "ledger": check_ledger(sql)}


if __name__ == "__main__":
    baseline = json.loads(Path("sql-single.json").read_text())
    result = experiment(50, restart)
    if result["ledger"] != baseline["ledger"]:
        raise RuntimeError("Restart produced different postings")
    print(json.dumps(result))
