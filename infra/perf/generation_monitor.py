"""Verify provisioned Grafana panels against live Prometheus samples."""
from argparse import Namespace
import json
import math
import os
import secrets
import time
from urllib.parse import urlencode
from urllib.request import urlopen

from baseline import docker
from generation_api import PROJECT, boot, require, responses, sql, wait_ready
from seed import run


def get(url):
    with urlopen(url, timeout=8) as response:
        return json.load(response)


def verify():
    os.environ['MYSQL_ROOT_PASSWORD'] = secrets.token_hex(18)
    host = boot(initial=True, refresh=True)
    docker(PROJECT, '-f', '-', 'up', '-d', '--wait', 'prometheus', 'grafana', stdin="""
services:
  grafana:
    ports: !override ["127.0.0.1::3000"]
  prometheus:
    ports: !override ["127.0.0.1::9090"]
""")
    grafana = 'http://' + docker(PROJECT, 'port', 'grafana', '3000')
    proxy = grafana + '/api/datasources/proxy/uid/perf/api/v1/query?'
    run(Namespace(members=40, plants=2, trades=40, hours=8760, seed=140,
                  reset=False, verify=False), PROJECT)
    wait_ready()
    time.sleep(10)
    dashboard = get(grafana + '/api/dashboards/uid/sunnytech-generation')['dashboard']
    require(len(dashboard['panels']) >= 4, 'missing panels')
    for _ in range(3):
        sql('UPDATE generation_hourly SET generation_kwh=generation_kwh+1 WHERE id=13')
        responses(host)
        wait_ready()
        responses(host)
        time.sleep(5)
    for panel in dashboard['panels']:
        for target in panel['targets']:
            values = get(proxy + urlencode({'query': target['expr']}))['data']['result']
            require(any(math.isfinite(float(row['value'][1])) for row in values), panel['title'])
            if panel['id'] == 4:
                require({row['metric']['source'] for row in values} == {'raw', 'mixed'},
                        'expected separate full and partial fallback series')
            print(panel['title'], [row['value'][1] for row in values])


if __name__ == '__main__':
    try:
        verify()
    finally:
        docker(PROJECT, 'down', '--volumes')
