"""Compare the old and new API jars against one disposable MySQL database."""
from argparse import Namespace, ArgumentParser
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import secrets
import time
from urllib.request import urlopen

from baseline import docker, query
from seed import HERE, run

PROJECT = 'sunnytech-generation-' + secrets.token_hex(8)
BASE = '/api/v1/plants/1/generation?from=2025-01-01&to=2026-01-01&granularity='
CASES = [BASE + 'DAILY', BASE + 'MONTHLY',
         BASE.replace('01-01&to=2026-01-01', '01-21&to=2025-04-12') + 'MONTHLY',
         BASE.replace('2026-01-01', '2025-01-03') + 'HOURLY']


def sql(statement):
    return query(PROJECT, statement)


def boot(before=False, refresh=False, initial=False, monitor=False, whole=False, v13=False):
    jar = 'generation-before.jar' if before else 'libs/api.jar'
    if whole:
        jar = 'generation-whole.jar'
    if v13:
        jar = 'generation-v13.jar'
    require((HERE / '../../backend/api/build' / jar).is_file(), 'Missing jar: ' + jar)
    config = """
services:
  mysql:
    environment:
      MYSQL_RANDOM_ROOT_PASSWORD: ""
      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD}
  api:
    ports: ["127.0.0.1::8080"%s]
    environment:
      GENERATION_ROLLUP_REFRESH_ENABLED: "%s"
      GENERATION_ROLLUP_DELAY_MS: "500"
      GENERATION_ROLLUP_BATCH_SIZE: "64"
""" % (', "127.0.0.1::9091"' if monitor else '', str(refresh).lower())
    if before or whole or v13:
        config += f'    volumes: ["../../backend/api/build/{jar}:/app/api.jar:ro"]\n'
    flags = [] if before or initial else ['--no-deps', '--force-recreate']
    try:
        docker(PROJECT, '-f', '-', 'up', '-d', '--wait', *flags, 'api', stdin=config)
    except Exception:
        print(docker(PROJECT, 'logs', '--tail=70', 'api'))
        raise
    return 'http://' + docker(PROJECT, 'port', 'api', '8080')


def require(ok, detail):
    if not ok:
        raise RuntimeError(detail)


def responses(host):
    bodies = []
    for path in CASES:
        with urlopen(host + path, timeout=15) as response:
            bodies.append(response.read())
    require(len(json.loads(bodies[0])['items']) == 365, 'invalid daily fixture')
    return bodies


def metrics():
    result = docker(PROJECT, 'exec', '-T', 'mysql', 'sh', '-ec',
                    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB performance_schema',
                    stdin="""SELECT DIGEST_TEXT, COUNT_STAR, SUM_ROWS_EXAMINED
                    FROM events_statements_summary_by_digest
                    WHERE SCHEMA_NAME='sunnytech_perf' AND DIGEST_TEXT LIKE 'SELECT%'
                    AND DIGEST_TEXT LIKE '%generation_%' AND DIGEST_TEXT NOT LIKE '%SKIP LOCKED%'""")
    return {key: (int(count), int(rows)) for key, count, rows in
            (line.split('\t') for line in result.splitlines())}


def sample(path, expected, seconds):
    result = json.loads(docker(
        PROJECT, 'run', '--rm', '--no-deps', '-T', '-e', 'ENDPOINT=' + path,
        '-e', 'DURATION=%ds' % seconds, '-e', 'EXPECTED=' + hashlib.sha256(expected).hexdigest(),
        'k6', 'run', '--quiet', '-', stdin=(HERE / 'generation-api.js').read_text()))
    require(result['requests'] > 0 and not result['errors'], result)
    return result


def bench(bodies, before):
    runs = {}
    for path, expected in zip(CASES[:2], bodies):
        kind = path.split('=')[-1]
        table = 'generation_hourly' if before else 'generation_' + kind.lower()
        sample(path, expected, 5)
        runs[kind] = []
        for _ in range(3):
            start = metrics()
            result = sample(path, expected, 10)
            delta = [(key, n - start.get(key, (0, 0))[0], rows - start.get(key, (0, 0))[1])
                     for key, (n, rows) in metrics().items()]
            # MySQL digest counters may lose increments under concurrent load.
            hits = sum(n for key, n, _ in delta if table in key)
            require(abs(hits - result['requests']) <= result['requests'] * 0.01, (result, delta))
            require(before or not any(n for key, n, _ in delta if 'generation_hourly' in key), delta)
            result['bucket_selects'] = hits
            result['generation_rows_per_request'] = sum(r for _, _, r in delta) / result['requests']
            print(table, result, flush=True)
            runs[kind].append(result)
    return runs


def drain():
    host = boot(refresh=True)
    wait_ready()
    return host


def wait_ready():
    for _ in range(180):
        if sql('SELECT COUNT(*) FROM generation_dirty') == '0':
            return
        time.sleep(1)
    raise RuntimeError(docker(PROJECT, 'logs', '--tail=20', 'api'))


def concurrent():
    host = boot(initial=True, refresh=True)
    run(Namespace(members=40, plants=2, trades=40, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    wait_ready()
    original = json.loads(responses(host)[0])['totalGenerationKwh']
    writes = 60
    statement = ('UPDATE generation_hourly SET generation_kwh=generation_kwh+1 '
                 'WHERE id=13; DO SLEEP(0.05);\n')
    with ThreadPoolExecutor(max_workers=1) as pool:
        writer = pool.submit(sql, statement * writes)
        previous = original
        reads = 0
        while not writer.done():
            for path in CASES[:2]:
                with urlopen(host + path, timeout=15) as response:
                    total = json.load(response)['totalGenerationKwh']
                require(previous <= total <= original + writes, 'non-monotonic read')
                previous = total
                reads += 1
        writer.result()
    wait_ready()
    final = responses(host)
    require(reads and all(json.loads(body)['totalGenerationKwh'] == original + writes
                          for body in final[:2]), 'lost correction')
    print(f'{writes} commits, {reads} concurrent reads, final totals verified')


def options():
    parser = ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('output', nargs='?', type=Path)
    mode.add_argument('--concurrent', action='store_true')
    args = parser.parse_args()
    if args.output and (args.output.exists() or not args.output.parent.is_dir()):
        parser.error('Choose a new results file in an existing directory')
    for name in (['libs/api.jar'] if args.concurrent else ['libs/api.jar', 'generation-before.jar']):
        if not (HERE / '../../backend/api/build' / name).is_file():
            parser.error('Missing jar: ' + name)
    return args


def main(args):
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    if args.concurrent:
        return concurrent()
    host = boot(before=True)
    print(run(Namespace(members=400, plants=100, trades=400, hours=8760, seed=140,
                        reset=False, verify=False), PROJECT))
    bodies = responses(host)
    output = {'before': bench(bodies, True)}
    host = boot()
    require(sql('SELECT COUNT(*) FROM generation_dirty') == '1200', 'backfill')
    require(responses(host) == bodies, 'pending backfill')
    host = drain()
    require(sql('SELECT COUNT(*) FROM generation_daily') == '36500', 'day count')
    require(sql('SELECT COUNT(*) FROM generation_monthly') == '1200', 'month count')
    require(responses(host) == bodies, 'first refresh')
    output['after'] = bench(bodies, False)
    with open(args.output, 'x', encoding='utf-8') as file:
        print(json.dumps(output, indent=2), file=file)
    host = boot()
    sql('START TRANSACTION; DELETE FROM generation_hourly WHERE id=1; ROLLBACK;')
    require(sql('SELECT COUNT(*) FROM generation_dirty') == '0', 'rollback')
    sql("""UPDATE generation_hourly SET generation_kwh=0 WHERE id=13;
           DELETE FROM generation_hourly WHERE id=744 OR id BETWEEN 769 AND 792;
           UPDATE generation_hourly SET hour_at='2026-01-01' WHERE id=8760;
           CREATE TEMPORARY TABLE saved AS SELECT * FROM generation_hourly WHERE id=1500;
           DELETE FROM generation_hourly WHERE id=1500;
           INSERT INTO generation_hourly SELECT * FROM saved;""")
    require(sql('SELECT COUNT(*) FROM generation_dirty') == '5', 'change markers')
    corrected = responses(host)
    require(corrected != bodies, 'unchanged response')
    require(responses(drain()) == corrected, 'correction mismatch')
    print('Migration, fallback, rollback and correction checks passed.')


if __name__ == '__main__':
    options_parsed = options()
    try:
        main(options_parsed)
    finally:
        docker(PROJECT, 'down', '--volumes')
