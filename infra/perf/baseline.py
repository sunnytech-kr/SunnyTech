"""Recreate the API baseline in a disposable local Compose project."""
import argparse
import json
import os
import secrets
import subprocess
from pathlib import Path

import seed

VUS = 8
WARMUP = 5
DURATION = 10
REPEATS = 3


def docker(project, *args, stdin=None, env=None):
    result = subprocess.run(
        [*seed.compose(project), *args], cwd=seed.HERE, input=stdin,
        env=env, text=True, encoding="utf-8", stdout=subprocess.PIPE,
    )
    # k6 returns 99 when a threshold fails. Keep the sample for diagnosis.
    if args[0] != "run" or result.returncode != 99:
        result.check_returncode()
    return result.stdout.strip()


def query(project, sql):
    return docker(project, "exec", "-T", "mysql", "sh", "-ec",
                  'export MYSQL_PWD="$MYSQL_PASSWORD"; exec mysql --protocol=socket '
                  '-uperf --batch --skip-column-names sunnytech_perf', stdin=sql)


def locks(project):
    values = query(project, """
        SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_row_lock_waits','Innodb_row_lock_time');
    """)
    stats = dict(line.split() for line in values.splitlines())
    return int(stats["Innodb_row_lock_waits"]), int(stats["Innodb_row_lock_time"])


def balances(project):
    return query(project, f"""
        SELECT a.id,a.balance_krw,COALESCE(h.quantity,0),COALESCE(h.acquisition_cost_krw,0)
        FROM account a LEFT JOIN holding h ON a.id=h.account_id AND h.plant_id=1
        WHERE a.member_id BETWEEN 1 AND {VUS} OR (a.plant_id=1 AND a.kind='TRADING')
        ORDER BY a.id;
    """)


def verify_trades(project, start, expected):
    # Check the two legs of each ledger separately to avoid a Cartesian product.
    for table, delta, amount in (("cash_entry", "delta_krw", -10000), ("unit_entry", "delta_units", 1)):
        count = query(project, f"""
            SELECT COUNT(*) FROM (
                SELECT t.id FROM trade t JOIN ledger_event e ON e.trade_id=t.id
                JOIN {table} x ON x.event_id=e.id
                WHERE t.id>{start} AND t.plant_id=1 AND e.kind=t.side
                GROUP BY t.id HAVING COUNT(*)=2 AND SUM(x.{delta})=0
                AND SUM(x.account_id=t.account_id AND x.{delta}=IF(t.side='BUY',{amount},{-amount}))=1
                AND SUM(x.account_id=(SELECT id FROM account WHERE plant_id=1 AND kind='TRADING'))=1
            ) matched;
        """)
        if int(count) != expected:
            raise RuntimeError(f"{table}: expected {expected} balanced events, got {count}")


def sample(project, case, seconds, password):
    before = locks(project)
    output = docker(
        project, "run", "--rm", "--no-deps", "-T", "-e", "PERF_MEMBER_PASSWORD",
        "-e", f"CASE={case}", "-e", f"VUS={VUS}", "-e", f"DURATION={seconds}s",
        "-e", f"RUN_ID={secrets.token_hex(8)}", "k6", "run", "--quiet", "-",
        stdin=(seed.HERE / "baseline.js").read_text(encoding="utf-8"),
        env={**os.environ, "PERF_MEMBER_PASSWORD": password},
    )
    after = locks(project)
    result = json.loads(output.removeprefix("RESULT "))
    if not result["requests"] or not result["seconds"]:
        raise RuntimeError(f"No measured requests for {case}")
    result.update(
        case=case, lock_waits=after[0]-before[0], lock_ms=after[1]-before[1],
        tps=(result["requests"]-result["errors"])/result["seconds"],
        error_rate=result["errors"]/result["requests"],
    )
    return result


def measure(project, password, output):
    initial = balances(project)
    start = int(query(project, "SELECT MAX(id) FROM trade"))
    trades = 0
    for case in ("plants", "generation", "trade"):
        for trial in range(REPEATS + 1):
            result = sample(project, case, DURATION if trial else WARMUP, password)
            result["trial"] = trial
            line = json.dumps(result)
            print(line, flush=True)
            output.write(line + "\n")
            output.flush()
            if result["errors"] or result["requests"] != result["iterations"] * (2 if case == "trade" else 1):
                raise RuntimeError(f"Invalid responses or incomplete iterations: {result}")
            if case == "trade":
                trades += result["requests"]
                if balances(project) != initial:
                    raise RuntimeError("Cash, holdings or acquisition costs changed after round trips")
    verify_trades(project, start, trades)
    print(f"Verified {trades} trades including warmup")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New JSON Lines file for all 12 samples")
    args = parser.parse_args()
    project = "sunnytech-baseline-" + secrets.token_hex(8)
    password = secrets.token_urlsafe(24)
    os.environ["PERF_MEMBER_PASSWORD"] = password
    with args.output.open("x", encoding="utf-8") as output:
        try:
            docker(project, "up", "-d", "--wait", "api")
            fixture = argparse.Namespace(members=100000, plants=100, trades=1000000,
                                         hours=8760, seed=140, reset=False, verify=False)
            print(seed.run(fixture, project), flush=True)
            measure(project, password, output)
        finally:
            docker(project, "down", "--volumes")


if __name__ == "__main__":
    main()
