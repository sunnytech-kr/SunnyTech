"""Launch the monitoring stack with isolated synthetic data, never the app DB."""
from argparse import Namespace
import os
from pathlib import Path
import secrets
import subprocess
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'perf'))
from seed import run
from baseline import query

PROJECT = 'sunnytech-monitor-preview'
LOCAL = HERE / '.preview'


def secret(name):
    path = LOCAL / name
    if not path.exists():
        with path.open('x', encoding='ascii') as out:
            path.chmod(0o600)
            out.write(secrets.token_hex(20))
    return path.read_text(encoding='ascii').strip()


def dc(*args):
    context = 'desktop-linux' if os.name == 'nt' else 'default'
    subprocess.run(['docker', '--context', context, 'compose', '-p', PROJECT,
                    '-f', 'monitoring.yaml', '-f', 'monitoring-local.yaml', *args],
                   cwd=HERE, check=True)


def main():
    LOCAL.mkdir(mode=0o700, exist_ok=True)
    os.environ['PERF_DB_PASSWORD'] = secret('mysql-password.txt')
    secret('grafana-password.txt')
    if os.name != 'nt':
        # Grafana runs as UID 472. The containing directory stays owner-only.
        LOCAL.chmod(0o700)
        (LOCAL / 'grafana-password.txt').chmod(0o444)
    if sys.argv[1:] == ['stop']:
        dc('stop')
        return
    if sys.argv[1:]:
        sys.exit('Use preview.py [stop]')
    if not (HERE / '../../backend/api/build/libs/api.jar').is_file():
        sys.exit('Build :api:bootJar first')
    dc('up', '-d', '--wait', 'mysql', 'api', 'grafana', 'prometheus')
    if query(PROJECT, 'SELECT COUNT(*) FROM generation_hourly') == '0':
        run(Namespace(members=40, plants=2, trades=40, hours=8760, seed=140,
                      reset=False, verify=False), PROJECT)
    query(PROJECT, """CREATE TABLE IF NOT EXISTS preview_reading AS
                      SELECT id,generation_kwh AS kwh FROM generation_hourly WHERE id=13""")
    dc('up', '-d', '--no-deps', 'demo')
    print('http://127.0.0.1:13001/d/sunnytech-overview  admin  .preview/grafana-password.txt')


if __name__ == '__main__':
    main()
