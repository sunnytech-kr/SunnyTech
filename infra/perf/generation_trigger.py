"""Compare trigger costs on MySQL 8.4 before and after Flyway V14."""
from argparse import ArgumentParser, Namespace
from pathlib import Path
import json
import os
import secrets

from baseline import docker, locks
from generation_api import PROJECT, boot, require, responses, sql, wait_ready
from generation_load import CHANGE, RESTORE, measure, sample, timings
from generation_partial import digest
from generation_recovery import verify
from seed import run

ROWS = 100000
BATCH = 1000
BASE_ID = 876000


def counters():
    values = docker(PROJECT, 'exec', '-T', 'mysql', 'sh', '-ec',
                    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB performance_schema',
                    stdin="""SELECT COALESCE(SUM(COUNT_STAR),0),COALESCE(SUM(SUM_TIMER_WAIT),0),
                    (SELECT COUNT_INSERT FROM table_io_waits_summary_by_table
                       WHERE OBJECT_SCHEMA='sunnytech_perf' AND OBJECT_NAME='generation_dirty')
                    FROM events_statements_summary_by_program
                    WHERE OBJECT_TYPE='TRIGGER' AND OBJECT_SCHEMA='sunnytech_perf'""")
    return tuple(map(int, values.split()))


def bulk(kind, dml, expected, version):
    # Only the synthetic 2026 range is touched; the worker is paused.
    sql('DELETE FROM generation_dirty')
    start = counters()
    waits, ms = locks(PROJECT)
    transactions = []
    for offset in range(BASE_ID, BASE_ID + ROWS, BATCH):
        transactions.append(f"""SET @started=NOW(6);
        START TRANSACTION;
        {dml} WHERE id BETWEEN {offset+1} AND {offset+BATCH};
        SET @written=NOW(6);
        COMMIT;
        SELECT TIMESTAMPDIFF(MICROSECOND,@started,@written),
               TIMESTAMPDIFF(MICROSECOND,@written,NOW(6));""")
    result = timings(sql('\n'.join(transactions)))
    calls, picoseconds, inserts = [end - begin for end, begin in zip(counters(), start)]
    final_waits, final_ms = locks(PROJECT)
    require(result['commits'] == ROWS // BATCH and calls == ROWS, (calls, result))
    count = int(sql('SELECT COUNT(*) FROM generation_dirty'))
    require(count == expected, (kind, count, expected))
    if kind == 'delete':
        require(sql(f'SELECT COUNT(*) FROM generation_hourly WHERE id>{BASE_ID}') == '0', kind)
    else:
        check = sql(f"""SELECT COUNT(*) FROM generation_hourly h JOIN fixture f USING(id)
            WHERE h.generation_kwh=f.generation_kwh+{int(kind != 'insert')}
              AND h.plant_id=f.plant_id AND h.hour_at=f.hour_at""")
        require(int(check) == ROWS, (kind, check))
    result.update(operation=kind, rows=ROWS, trigger_ms=picoseconds / 1e9,
                  queue_insert_attempts=inserts, queued=count,
                  lock_waits=final_waits-waits, lock_ms=final_ms-ms,
                  rows_per_second=1000*ROWS/(result['dml_ms']+result['commit_ms']))
    print(version, kind, 'trigger_ms', round(result['trigger_ms']), 'inserts', inserts,
          'DML', round(result['dml_ms']), 'COMMIT', round(result['commit_ms']), flush=True)
    return result


def transition_tests():
    # Roll back all fixture mutations, including deletes of queue markers.
    cases = [
        ("UPDATE generation_hourly SET received_at=NOW(6) WHERE id=1", '-'),
        ("UPDATE generation_hourly SET generation_kwh=0 WHERE id=1", '-'),
        ("UPDATE generation_hourly SET generation_kwh=NULL WHERE id=1", '1:202501'),
        ("UPDATE generation_hourly SET data_status='UNAVAILABLE' WHERE id=1", '-'),
        ("UPDATE generation_hourly SET generation_kwh=0 WHERE id=1", '-'),
        ("UPDATE generation_hourly SET data_status='COMPLETE' WHERE id=1", '1:202501'),
        ("UPDATE generation_hourly SET hour_at='2025-01-02 00:30' WHERE id=1", '1:202501'),
        ("UPDATE generation_hourly SET plant_id=2,hour_at='2024-02-29' WHERE id=1",
         '1:202501,2:202402'),
        ("UPDATE generation_hourly SET hour_at='2026-02-01' WHERE id=1",
         '2:202402,2:202602'),
        ("DELETE FROM generation_hourly WHERE id=1", '2:202602'),
        ("UPDATE saved SET generation_kwh=NULL; INSERT INTO generation_hourly SELECT * FROM saved",
         '1:202501'),
        ("DELETE FROM generation_hourly WHERE id=1", '1:202501'),
        ("UPDATE saved SET generation_kwh=0; INSERT INTO generation_hourly SELECT * FROM saved",
         '1:202501'),
        ("UPDATE generation_hourly SET generation_kwh=1 WHERE id=1", '1:202501'),
        ("UPDATE generation_hourly SET data_status='UNAVAILABLE' WHERE id=1", '1:202501'),
        ("UPDATE generation_hourly SET generation_kwh=2 WHERE id=1", '-'),
        ("UPDATE generation_hourly SET plant_id=2,hour_at='2024-12-01',data_status='COMPLETE' WHERE id=1",
         '2:202412'),
    ]
    statements = ['CREATE TEMPORARY TABLE saved AS SELECT * FROM generation_hourly WHERE id=1;',
                  'START TRANSACTION;']
    for change, _ in cases:
        statements.append(f"""DELETE FROM generation_dirty;
            {change};
            SELECT COALESCE(GROUP_CONCAT(CONCAT(plant_id,':',DATE_FORMAT(month_at,'%Y%m'))
              ORDER BY plant_id,month_at),'-') FROM generation_dirty;""")
    actual = sql('\n'.join(statements) + '\nROLLBACK;').splitlines()
    require(actual == [value for _, value in cases], actual)
    return len(cases)


def compare():
    host = boot(before=True)
    run(Namespace(members=400, plants=100, trades=400, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    original = responses(host)
    sql(CHANGE)
    corrected = responses(host)
    sql(RESTORE)
    hashes = [a + b for a, b in zip(digest(original), digest(corrected))]
    sql(f"""CREATE TABLE fixture LIKE generation_hourly;
        INSERT INTO fixture SELECT * FROM generation_hourly WHERE id<={ROWS};
        UPDATE fixture SET id=id+{BASE_ID}, hour_at=hour_at+INTERVAL 1 YEAR;""")
    months = int(sql('SELECT COUNT(DISTINCT plant_id,EXTRACT(YEAR_MONTH FROM hour_at)) FROM fixture'))
    output = dict(batch=BATCH, mysql=sql('SELECT VERSION(),@@sync_binlog,@@innodb_flush_log_at_trx_commit'))
    for version in (13, 14):
        # Preserve the initial backfill or a pending correction until the worker runs.
        boot(v13=version == 13)
        require(int(sql("SELECT MAX(CAST(version AS UNSIGNED)) FROM flyway_schema_history")) == version,
                'wrong migration')
        if version == 14:
            require(sql('SELECT COUNT(*) FROM generation_dirty') == '1', 'lost pending month')
            output['transition_checks'] = transition_tests()
            require(sql('SELECT COUNT(*) FROM generation_dirty') == '1', 'rollback')
        host = boot(v13=version == 13, refresh=True, monitor=True)
        wait_ready()
        require(responses(host) == original, 'unexpected aggregate')
        url = 'http://' + docker(PROJECT, 'port', 'api', '9091') + '/actuator/prometheus'
        require(not sample(10, 5, digest(original))['errors'], 'warmup')
        mixed = [measure(url, hashes, 10, True, True) for _ in range(3)]
        require(responses(host) == original, 'post-write aggregate mismatch')
        verify()
        docker(PROJECT, 'stop', 'api')
        operations = [
            ('insert', 'INSERT INTO generation_hourly SELECT * FROM fixture', months),
            ('correct', 'UPDATE generation_hourly SET generation_kwh=generation_kwh+1', months),
            ('metadata', 'UPDATE generation_hourly SET received_at=NOW(6)', months if version == 13 else 0),
            ('delete', 'DELETE FROM generation_hourly', months),
        ]
        trials = [[bulk(*op, version) for op in operations] for _ in range(3)]
        output[str(version)] = dict(mixed=mixed, bulk=trials)
        sql('DELETE FROM generation_dirty')
        if version == 13:
            sql(CHANGE + RESTORE)
    return output


if __name__ == '__main__':
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    output_file = parser.parse_args().output
    if output_file.exists() or not output_file.parent.is_dir():
        parser.error('Choose a new output file in an existing directory')
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    try:
        results = compare()
        with output_file.open('x', encoding='utf8') as target:
            print(json.dumps(results, indent=2), file=target)
    finally:
        docker(PROJECT, 'down', '--volumes')
