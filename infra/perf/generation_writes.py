"""Isolate MySQL V13 trigger cost using a single writer and no API or refresh worker."""
import argparse
import json
import math
import os
from pathlib import Path
import secrets

from generation_api import PROJECT, boot, docker, require, sql
from seed import HERE, run

CHUNK = 1000
SIZES = (10000, 100000, 1000000)
MIGRATION = HERE / '../../backend/api/src/main/resources/db/migration/V13__generation_rollups.sql'


def locks():
    rows = sql("""SHOW GLOBAL STATUS WHERE Variable_name IN
               ('Innodb_row_lock_waits','Innodb_row_lock_time')""")
    return {k: int(v) for k, v in (row.split() for row in rows.splitlines())}


def measure(size, update, triggers):
    if triggers:
        sql('TRUNCATE TABLE generation_dirty')
    before = locks()
    statements = []
    for offset in range(0, size, CHUNK):
        clause = f'WHERE id BETWEEN {offset + 1} AND {offset + CHUNK}'
        dml = ('UPDATE generation_hourly SET generation_kwh=generation_kwh+1 '
               if update else 'INSERT INTO generation_hourly SELECT * FROM fixture ')
        statements.append(f"""SET @start_at=NOW(6);
            START TRANSACTION;
            {dml}{clause};
            COMMIT;
            SELECT TIMESTAMPDIFF(MICROSECOND,@start_at,NOW(6));""")
    times = sorted(int(t) / 1000 for t in sql('\n'.join(statements)).splitlines())
    require(len(times) * CHUNK == size and min(times) > 0, 'invalid transaction count/time')
    delta = {k: v - before[k] for k, v in locks().items()}
    seconds = sum(times) / 1000
    check = sql(f"""SELECT COUNT(*), SUM(g.generation_kwh),
        SUM(g.generation_kwh <> f.generation_kwh + {int(update)}
            OR g.plant_id <> f.plant_id OR g.hour_at <> f.hour_at)
        FROM generation_hourly g JOIN fixture f USING(id) WHERE g.id <= {size}""")
    count, total, errors = check.split()
    require(int(count) == size and errors == '0', check)
    if triggers:
        expected = sql("""SELECT COUNT(DISTINCT plant_id,EXTRACT(YEAR_MONTH FROM hour_at))
                          FROM generation_hourly""")
        require(sql('SELECT COUNT(*) FROM generation_dirty') == expected, 'dirty count')
    return dict(operation='UPDATE' if update else 'INSERT', rows=size, triggers=triggers,
                transactions=len(times), transaction_seconds=round(seconds, 6),
                rows_per_second=round(size / seconds, 2),
                p95_ms=times[math.ceil(.95 * len(times)) - 1],
                p99_ms=times[math.ceil(.99 * len(times)) - 1],
                locks=delta, total_kwh=total, mismatches=int(errors))


def main():
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    boot(before=True)
    docker(PROJECT, 'stop', 'api')
    run(argparse.Namespace(members=400, plants=100, trades=400, hours=10000,
                           seed=140, reset=False, verify=False), PROJECT)
    sql("""CREATE TABLE fixture LIKE generation_hourly;
           INSERT INTO fixture SELECT * FROM generation_hourly;
           TRUNCATE TABLE generation_hourly;""")
    results = []
    for triggers in (False, True):
        if triggers:
            sql(MIGRATION.read_text(encoding='utf8'))
        require(int(sql("""SELECT COUNT(*) FROM information_schema.triggers
                            WHERE trigger_schema=DATABASE()
                            AND event_object_table='generation_hourly'""")) == 3 * triggers,
                'unexpected trigger set')
        for size in SIZES:
            for update in (False, True):
                row = measure(size, update, triggers)
                print(row, flush=True)
                results.append(row)
            sql('TRUNCATE TABLE generation_hourly')
    return dict(mysql=sql('SELECT VERSION()'), chunk=CHUNK, results=results)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if args.output.exists() or not (HERE / '../../backend/api/build/generation-before.jar').is_file():
        parser.error('Provide a new output path and build generation-before.jar from 2c24f6e')
    try:
        result = main()
        with args.output.open('x', encoding='utf8') as file:
            print(json.dumps(result, indent=2), file=file)
    finally:
        docker(PROJECT, 'down', '--volumes')
