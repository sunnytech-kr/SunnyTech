"""Compare a722711 and the partial-month fallback on the same isolated data."""
from argparse import Namespace
from hashlib import sha256
import json
import os
from pathlib import Path
import secrets
import sys

from baseline import docker
from generation_api import (PROJECT, boot, metrics, require, responses, sql, wait_ready)
from generation_load import CHANGE, RESTORE, measure, sample
from seed import run


def digest(bodies):
    return [[sha256(body).hexdigest()] for body in bodies[:2]]


def continuous(whole, original, hashes):
    host = boot(whole=whole, refresh=True, monitor=True)
    wait_ready()
    require(responses(host) == original, 'clean data mismatch')
    url = 'http://' + docker(PROJECT, 'port', 'api', '9091') + '/actuator/prometheus'
    require(not sample(10, 5, digest(original))['errors'], 'warmup')
    clean = measure(url, hashes, 10, False, True)
    trials = []
    for _ in range(3):
        result = measure(url, hashes, 10, True, True)
        require(result['mixed_reads' if whole else 'raw'] == 0, result)
        require(responses(host) == original, 'post-refresh data mismatch')
        trials.append(result)
    return dict(clean=clean, concurrent=trials)


def paused(whole, corrected):
    host = boot(whole=whole)
    if whole:
        sql(CHANGE)
    require(sql('SELECT COUNT(*) FROM generation_dirty') == '1', 'expected January only')
    require(responses(host) == corrected, 'corrected data mismatch')
    expected = digest(corrected)
    require(not sample(10, 5, expected)['errors'], 'warmup')
    start = metrics()
    result = sample(10, 10, expected)
    require(result['requests'] > 0 and not result['errors'], result)
    rows = {}
    for table in ('generation_hourly', 'generation_monthly', 'generation_daily', 'generation_dirty'):
        rows[table] = 0
    for key, (_, count) in metrics().items():
        for table in rows:
            if table in key:
                rows[table] += count - start.get(key, (0, 0))[1]
    result['rows_examined_per_request'] = {k: n / result['requests'] for k, n in rows.items()}
    require(rows['generation_hourly'] > 0, result)
    require(whole or (rows['generation_daily'] and rows['generation_monthly']), result)
    print(result, flush=True)
    return result


def compare():
    host = boot(before=True)
    run(Namespace(members=400, plants=100, trades=400, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    original = responses(host)
    sql(CHANGE)
    corrected = responses(host)
    sql(RESTORE)
    hashes = [a + b for a, b in zip(digest(original), digest(corrected))]
    output = {'whole': continuous(True, original, hashes)}
    output['whole']['paused'] = paused(True, corrected)
    output['partial'] = {'paused': paused(False, corrected)}
    sql(RESTORE)
    output['partial'].update(continuous(False, original, hashes))

    host = boot(whole=True)
    sql("""UPDATE generation_hourly SET generation_kwh=0 WHERE id=613;
           DELETE FROM generation_hourly WHERE id BETWEEN 1417 AND 2160;
           UPDATE generation_hourly SET generation_kwh=NULL WHERE id=2200;
           DELETE FROM generation_hourly WHERE id=8760;""")
    require(sql('SELECT COUNT(*) FROM generation_dirty') == '4', 'multi-month fixture')
    expected = responses(host)
    require(expected != original, 'unchanged multi-month fixture')
    require(responses(boot()) == expected, 'non-contiguous fallback mismatch')
    output['non_contiguous_match'] = True
    return output


if __name__ == '__main__':
    if len(sys.argv) != 2 or Path(sys.argv[1]).exists() or not Path(sys.argv[1]).parent.is_dir():
        sys.exit('Pass a new output file path')
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    try:
        result = compare()
        with open(sys.argv[1], 'x', encoding='utf8') as target:
            print(json.dumps(result, indent=2), file=target)
    finally:
        docker(PROJECT, 'down', '--volumes')
