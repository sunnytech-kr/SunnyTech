"""Check the local or tunnelled Grafana, with no direct Prometheus access."""
import base64
from getpass import getpass
import json
import math
from pathlib import Path
import sys
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

def request(base, path, auth=None):
    headers = {'Authorization': auth} if auth else {}
    with urlopen(Request(base + path, headers=headers), timeout=10) as response:
        return json.load(response)


def main():
    preview = sys.argv[1:] == ['--preview']
    if sys.argv[1:] and not preview:
        sys.exit('Use check_monitoring.py [--preview]')
    base = 'http://127.0.0.1:13001/api/' if preview else 'http://127.0.0.1:13002/api/'
    try:
        request(base, 'search')
    except HTTPError as error:
        if error.code not in (401, 403):
            raise
    else:
        sys.exit('Anonymous dashboard access is enabled')
    password = ((Path(__file__).parent / '.preview/grafana-password.txt').read_text().strip()
                if preview else getpass('Grafana admin password: '))
    auth = 'Basic ' + base64.b64encode(('admin:' + password).encode()).decode()
    proxy = 'datasources/proxy/uid/perf/api/v1/query?'

    def query(expr):
        data = request(base, proxy + urlencode({'query': expr}), auth)
        if data.get('status') != 'success':
            raise RuntimeError(expr)
        return data['data']['result']

    up = query('up{job="sunnytech-api"}')
    if not up or not all(float(r['value'][1]) == 1 for r in up):
        sys.exit('API scrape is down')
    for uid in ['sunnytech-overview', 'sunnytech-api', 'sunnytech-generation']:
        dashboard = request(base, 'dashboards/uid/' + uid, auth)['dashboard']
        count = 0
        for panel in dashboard['panels']:
            for target in panel['targets']:
                values = query(target['expr'])
                if not any(math.isfinite(float(r['value'][1])) for r in values):
                    print(uid, panel['id'], 'no recent samples')
                    if preview:
                        sys.exit('Wait for demo traffic and retry')
                count += 1
        print(uid, count, 'queries checked')
    if not query('generation_rollup_pending'):
        sys.exit('Missing rollup gauge')


if __name__ == '__main__':
    main()
