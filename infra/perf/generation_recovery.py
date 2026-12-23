"""Test rollup workers and SIGKILL recovery in a fresh, disposable project."""
from argparse import ArgumentParser, Namespace
import json
import os
from pathlib import Path
import secrets
import time

from generation_api import PROJECT, docker, require, sql, wait_ready
from seed import HERE, run


def start():
    docker(PROJECT, '-f', '-', 'up', '-d', '--wait', '--scale', 'api=3', 'api',
           stdin="""services:
  api:
    environment:
      GENERATION_ROLLUP_DELAY_MS: "100"
      GENERATION_ROLLUP_BATCH_SIZE: "4"
  mysql:
    environment:
      MYSQL_RANDOM_ROOT_PASSWORD: ""
      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD}
""")


def deadlocks():
    return int(docker(PROJECT, 'exec', '-T', 'mysql', 'sh', '-ec',
                      'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB information_schema',
                      stdin="SELECT COUNT FROM INNODB_METRICS WHERE NAME='lock_deadlocks' AND STATUS='enabled'"))


def compare(table, key, period):
    return int(sql(f"""
        WITH source_rows AS (
            SELECT plant_id, {period} AS bucket, COUNT(*) AS n, SUM(generation_kwh) AS total,
                   MAX(hour_at) AS last_hour FROM generation_hourly
             WHERE data_status='COMPLETE' AND generation_kwh IS NOT NULL
             GROUP BY plant_id, bucket
        )
        SELECT (SELECT COUNT(*) FROM source_rows s LEFT JOIN {table} t
                   ON s.plant_id=t.plant_id AND s.bucket=t.{key}
                 WHERE t.plant_id IS NULL OR s.n<>t.hours_known OR s.total<>t.kwh
                    OR s.last_hour<>t.latest)
             + (SELECT COUNT(*) FROM {table} t LEFT JOIN source_rows s
                   ON s.plant_id=t.plant_id AND s.bucket=t.{key} WHERE s.plant_id IS NULL)
    """))


def verify():
    mismatches = [compare('generation_daily', 'day_at', 'DATE(hour_at)'),
                  compare('generation_monthly', 'month_at', "DATE_FORMAT(hour_at,'%Y-%m-01')")]
    require(mismatches == [0, 0], mismatches)
    return mismatches


def main(output):
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    start()
    initial = deadlocks()
    sql("""CREATE TABLE audit_rollup (plant BIGINT, bucket DATE, worker VARCHAR(255));
           CREATE TRIGGER audit_month AFTER INSERT ON generation_monthly
           FOR EACH ROW INSERT INTO audit_rollup VALUES (NEW.plant_id, NEW.month_at, USER());""")
    run(Namespace(members=100, plants=10, trades=100, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    wait_ready()
    workers = list(map(int, sql('SELECT COUNT(*) FROM audit_rollup GROUP BY worker').split()))
    distinct = int(sql('SELECT COUNT(DISTINCT plant,bucket) FROM audit_rollup'))
    print('commits by worker', workers, 'distinct months', distinct)
    require(len(workers) == 3 and sum(workers) == distinct == 120, workers)
    results = dict(commits_per_worker=sorted(workers), distinct_months=distinct,
                   duplicate_commits=sum(workers)-distinct, initial_day_month_errors=verify())
    # Pause between the daily rewrite and monthly insert, inside the transaction.
    snapshot = """SELECT (SELECT SUM(kwh) FROM generation_daily),
                         (SELECT SUM(kwh) FROM generation_monthly),
                         (SELECT COUNT(*) FROM audit_rollup)"""
    original = sql(snapshot)
    sql("""CREATE TRIGGER pause_month BEFORE INSERT ON generation_monthly
           FOR EACH ROW SET @paused=SLEEP(10);
           UPDATE generation_hourly SET generation_kwh=generation_kwh+1 WHERE id=13;""")
    for _ in range(20):
        if sql("SELECT COUNT(*) FROM information_schema.processlist WHERE state='User sleep'") == '1':
            break
        time.sleep(0.2)
    else:
        raise RuntimeError('No paused worker')
    docker(PROJECT, 'kill', '-s', 'SIGKILL', 'api')
    sql('DROP TRIGGER pause_month')
    pending = int(sql('SELECT COUNT(*) FROM generation_dirty'))
    require(sql(snapshot) == original and pending == 1, 'partial commit or lost marker')
    start()
    wait_ready()
    recovered = int(sql('SELECT COUNT(*) FROM audit_rollup')) - distinct
    results.update(pending_after_kill=pending, recovery_commits=recovered,
                   recovered_day_month_errors=verify(), deadlocks=deadlocks()-initial)
    require(recovered == 1 and results['deadlocks'] == 0, results)
    print(results)
    with output.open('x', encoding='utf-8') as out:
        print(json.dumps(results, indent=2), file=out)


if __name__ == '__main__':
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('output', nargs='?', type=Path, default=HERE / 'generation-recovery-results.json')
    output = parser.parse_args().output
    if output.exists() or not output.parent.is_dir():
        parser.error('Choose a new output file in an existing directory')
    try:
        main(output)
    finally:
        docker(PROJECT, 'down', '--volumes')
