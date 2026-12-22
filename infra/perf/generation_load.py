"""Mixed ingestion and API capacity in an isolated MySQL + Spring stack."""
from argparse import Namespace
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from math import ceil
import json
import os
from pathlib import Path
import secrets
from statistics import median
import sys
import time
from urllib.request import urlopen

from baseline import docker, locks
from generation_api import BASE, PROJECT, boot, require, responses, sql, wait_ready
from seed import HERE, run

# Replay one late day, alternating two committed versions of all 24 hours.
SAVE = 'CREATE TEMPORARY TABLE saved AS SELECT * FROM generation_hourly WHERE id<=24;'
CHANGE = 'UPDATE generation_hourly SET generation_kwh=generation_kwh+1 WHERE id<=24;'
RESTORE = 'UPDATE generation_hourly SET generation_kwh=generation_kwh-1 WHERE id<=24;'


def timings(output):
    # Server clock inside the same MySQL session, including durable COMMIT.
    pairs = [tuple(int(t) / 1000 for t in line.split()) for line in output.splitlines()]
    totals = [a + b for a, b in pairs]

    def quantiles(values):
        values = sorted(values)
        return dict(median_ms=median(values), p95_ms=values[ceil(.95 * len(values)) - 1],
                    p99_ms=values[ceil(.99 * len(values)) - 1])

    dml, commit = zip(*pairs)
    index = totals.index(max(totals))
    return dict(commits=len(pairs), **quantiles(totals), dml=quantiles(dml),
                commit=quantiles(commit), dml_ms=sum(dml), commit_ms=sum(commit),
                slowest=dict(dml_ms=dml[index], commit_ms=commit[index]))


def write_stream():
    batch = """SET @started=NOW(6);
    START TRANSACTION;
    DELETE FROM generation_hourly WHERE id<=24;
    INSERT INTO generation_hourly SELECT * FROM saved;
    %s
    SET @written=NOW(6);
    COMMIT;
    SELECT TIMESTAMPDIFF(MICROSECOND,@started,@written), TIMESTAMPDIFF(MICROSECOND,@written,NOW(6));
    DO SLEEP(0.1);
    """
    times = sql(SAVE + (batch % CHANGE + batch % '') * 75)
    result = timings(times)
    require(result['commits'] == 150, 'incomplete ingestion')
    return result


def snapshot(url):
    with urlopen(url, timeout=8) as response:
        lines = response.read().decode().splitlines()
    values = {}
    for line in lines:
        if line.startswith(('generation_rollup_', 'hikaricp_connections_pending',
                            'hikaricp_connections_active', 'hikaricp_connections_max',
                            'hikaricp_connections_timeout_total')):
            key, value = line.split()[:2]
            values[key] = float(value)
    return values


def sample(vus, seconds, hashes):
    return json.loads(docker(
        PROJECT, 'run', '--rm', '--no-deps', '-T',
        '-e', 'VUS=' + str(vus), '-e', f'DURATION={seconds}s',
        '-e', 'BASE=' + BASE, '-e', 'HASHES=' + json.dumps(hashes),
        'k6', 'run', '--quiet', '-', stdin=(HERE / 'generation-load.js').read_text()))


def measure(url, hashes, vus, mixed, after):
    first = snapshot(url)
    waits, elapsed = locks(PROJECT)
    samples = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        writer = pool.submit(write_stream) if mixed else None
        load = pool.submit(sample, vus, 10, hashes if mixed else [h[:1] for h in hashes])
        while not load.done():
            samples.append(snapshot(url))
            time.sleep(0.5)
        result = load.result()
        last = snapshot(url)
        if writer:
            result['write'] = writer.result()
            require(0 < result['corrected'] < result['requests'], 'no concurrent change observed')
    require(result['requests'] > 0 and not result['errors'], result)
    if after:
        wait_ready()
        for source in ('raw', 'rollup', 'mixed'):
            label = 'mixed_reads' if source == 'mixed' else source
            result[label] = round(sum(
                n - first.get(k, 0) for k, n in last.items()
                if k.startswith('generation_rollup_reads_total') and f'source="{source}"' in k))
        affected = result['raw'] + result['mixed_reads']
        require(affected + result['rollup'] == result['requests'], result)
        require(affected > 0 if mixed else affected == 0, result)
    for name in ('pending', 'active', 'max'):
        result['pool_' + name] = max(
            n for values in samples for k, n in values.items()
            if k.startswith('hikaricp_connections_' + name))
    final_waits, final_elapsed = locks(PROJECT)
    result.update(vus=vus, mixed=mixed, lock_waits=final_waits - waits,
                  lock_ms=final_elapsed - elapsed)
    print(result, flush=True)
    return result


def benchmark():
    host = boot(before=True, monitor=True)
    run(Namespace(members=400, plants=100, trades=400, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    original = responses(host)
    sql(CHANGE)
    corrected = responses(host)
    sql(RESTORE)
    hashes = [[sha256(body).hexdigest() for body in pair]
              for pair in zip(original[:2], corrected[:2])]
    output = {}
    for mode in ('baseline', 'rollup'):
        after = mode == 'rollup'
        if after:
            host = boot(refresh=True, monitor=True)
            wait_ready()
        url = 'http://' + docker(PROJECT, 'port', 'api', '9091') + '/actuator/prometheus'
        require(responses(host) == original, 'initial mismatch')
        require(not sample(10, 5, [h[:1] for h in hashes])['errors'], 'warmup')
        output[mode] = [measure(url, hashes, 10, False, after),
                        measure(url, hashes, 10, True, after)]
        require(responses(host) == original, 'post-write mismatch')
        if after:
            for vus in (50, 100, 200):
                output[mode].append(measure(url, hashes, vus, False, after))
    return output


if __name__ == '__main__':
    if len(sys.argv) != 2 or Path(sys.argv[1]).exists() or not Path(sys.argv[1]).parent.is_dir():
        sys.exit('Pass a new output file path')
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    try:
        data = benchmark()
        with open(sys.argv[1], 'x', encoding='utf8') as target:
            print(json.dumps(data, indent=2), file=target)
    finally:
        docker(PROJECT, 'down', '--volumes')
