"""Run on the two builds in order, using the same local driver."""
import argparse
import hashlib
import json
from pathlib import Path
from statistics import median

from payment import experiment
from seed import HERE


def check_backfill(sql):
    # Isolate MySQL's schema-wide auto-generated CHECK constraint names.
    migration = (HERE.parent.parent / "backend/api/src/main/resources/db/migration"
                 / "V11__settlement_paid_total.sql").read_text(encoding="utf8")
    values = sql("""
        CREATE DATABASE backfill_test;
        USE backfill_test;
        CREATE TABLE settlement (id BIGINT PRIMARY KEY);
        CREATE TABLE dividend (settlement_id BIGINT, status VARCHAR(20),
                                         paid_amount_krw BIGINT);
        INSERT INTO settlement VALUES (1),(2),(3);
        INSERT INTO dividend VALUES (2,'PAID',40),(2,'PENDING',0),(2,'FAILED',0),
                                    (3,'PAID',30),(3,'PAID',50);
    """ + migration + """
        SELECT paid_total_krw FROM settlement ORDER BY id;
    """, True)
    if values.splitlines() != ["0", "40", "80"]:
        raise RuntimeError("V11 backfill mismatch")


def measure(mode, recipients):
    result = {"mode": mode, "recipients": recipients, "chunk": 50}

    def inspect(sql):
        rows = sql("""
            SELECT DIGEST_TEXT,COUNT_STAR,SUM_ROWS_EXAMINED,ROUND(SUM_TIMER_WAIT/1e9,3)
            FROM performance_schema.events_statements_summary_by_digest
            WHERE SCHEMA_NAME='sunnytech_perf' AND
              (DIGEST_TEXT LIKE 'SELECT%SUM%paid_amount_krw%FROM%dividend%'
               OR DIGEST_TEXT LIKE 'UPDATE%settlement%SET%paid_total_krw%')
            ORDER BY DIGEST_TEXT
        """, True)
        result["digests"] = [row.split("\t") for row in rows.splitlines()]
        result["plan"] = sql("""
            EXPLAIN SELECT COALESCE(SUM(paid_amount_krw),0)
            FROM dividend WHERE settlement_id=1 AND status='PAID'
        """)
        result["sum"] = sql("""
            SELECT settlement_id,SUM(paid_amount_krw) FROM dividend
            WHERE status='PAID' GROUP BY settlement_id ORDER BY settlement_id
        """).splitlines()
        if mode == "after":
            totals = sql("SELECT id,paid_total_krw FROM settlement ORDER BY id")
            if totals.splitlines() != result["sum"]:
                raise RuntimeError("Stored totals differ from paid dividends")
            check_backfill(sql)

    row, paid = experiment(50, recipients=recipients, inspect=inspect)
    result["total_ms"] = row[1:9:2]
    result["pay_ms"] = row[2:9:2]
    result["payout_digest"] = hashlib.sha256("\n".join(paid).encode()).hexdigest()
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["before", "after"])
    parser.add_argument("--large", action="store_true", help="Measure 1,000 and 5,000 recipients per plant")
    args = parser.parse_args()
    mode = args.mode
    prefix = "paid-large" if args.large else "paid"
    counts = (1000, 5000) if args.large else (100, 500)
    if mode == "after":
        before = [json.loads(line) for line in Path(f"{prefix}-before.jsonl").read_text().splitlines()]
        if tuple(row["recipients"] for row in before) != counts:
            raise RuntimeError("Incomplete or incompatible baseline")
    with Path(f"{prefix}-{mode}.jsonl").open("x", encoding="utf8") as output:
        for index, count in enumerate(counts):
            result = measure(mode, count)
            if mode == "after" and result["payout_digest"] != before[index]["payout_digest"]:
                raise RuntimeError("Per-account payout or ledger mismatch")
            print(count, median(result["pay_ms"][1:]), result["digests"], flush=True)
            output.write(json.dumps(result) + "\n")
            output.flush()
