"""Hold the queue row like a refresh worker and test concurrent corrections."""
from argparse import ArgumentParser, Namespace
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import secrets
import time

from baseline import docker, locks
from generation_api import PROJECT, boot, require, sql
from generation_load import timings
from seed import run


def probe(change, must_wait):
    # Mark January dirty, then simulate a worker owning it until the row is removed.
    sql("UPDATE generation_hourly SET generation_kwh=generation_kwh+1 WHERE id=13")
    before, elapsed = locks(PROJECT)
    with ThreadPoolExecutor(max_workers=1) as pool:
        worker = pool.submit(sql, """
            START TRANSACTION;
            SELECT plant_id FROM generation_dirty
              WHERE plant_id=1 AND month_at='2025-01-01' FOR UPDATE;
            SELECT GET_LOCK('test_queue_locked',0);
            DO SLEEP(2);
            DELETE FROM generation_dirty WHERE plant_id=1 AND month_at='2025-01-01';
            COMMIT;""")
        for _ in range(15):
            if sql("SELECT IS_USED_LOCK('test_queue_locked') IS NOT NULL") == '1':
                break
            time.sleep(.05)
        else:
            raise RuntimeError('lock holder not observed')
        result = timings(sql(f"""SET @started=NOW(6);
            START TRANSACTION;
            UPDATE generation_hourly SET {change} WHERE id=13;
            SET @written=NOW(6);
            COMMIT;
            SELECT TIMESTAMPDIFF(MICROSECOND,@started,@written),
                   TIMESTAMPDIFF(MICROSECOND,@written,NOW(6));"""))
        worker.result()
    final, final_ms = locks(PROJECT)
    marker = int(sql("SELECT COUNT(*) FROM generation_dirty WHERE plant_id=1 AND month_at='2025-01-01'"))
    observed = dict(lock_waits=final-before, lock_ms=final_ms-elapsed, queued=marker,
                    dml_ms=result['dml_ms'], commit_ms=result['commit_ms'])
    require((final > before) == must_wait and marker == int(must_wait), observed)
    return observed


def compare():
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    boot(initial=True, v13=True)
    run(Namespace(members=40, plants=2, trades=40, hours=24, seed=140,
                  reset=False, verify=False), PROJECT)
    results = {}
    for version in (13, 14):
        if version == 14:
            boot()
        results[str(version)] = {
            'metadata': probe('received_at=NOW(6)', version == 13),
            'correction': probe('generation_kwh=generation_kwh+1', True),
        }
    return results


if __name__ == '__main__':
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    path = parser.parse_args().output
    if path.exists() or not path.parent.is_dir():
        parser.error('Choose a new output file in an existing directory')
    try:
        results = compare()
        print(results)
        with path.open('x', encoding='utf8') as target:
            print(json.dumps(results, indent=2), file=target)
    finally:
        docker(PROJECT, 'down', '--volumes')
