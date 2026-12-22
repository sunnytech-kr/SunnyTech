"""Sample account lock waits on a running trade_load.py disposable project."""
import re
import subprocess
import sys
import time

from seed import HERE, compose


def observe(size):
    if size not in (1, 10, 50, 100, 500):
        raise ValueError("Unknown payment size")
    docker = compose("unused")[:3]
    deadline = time.monotonic() + 650
    while time.monotonic() < deadline:
        rows = subprocess.check_output([
            *docker, "ps", "--no-trunc", "--filter", "label=com.docker.compose.service=api",
            "--format", '{{.Label "com.docker.compose.project"}} {{.Command}}'
        ], text=True)
        for row in rows.splitlines():
            project, _, command = row.partition(" ")
            if (re.fullmatch("sunnytech-payment-[0-9a-f]{16}", project)
                    and re.search(r"--settlement.payment.chunk-size=" + str(size) + r"\b", command)):
                return sample(project)
        time.sleep(2)
    raise TimeoutError("No matching payout container")


def sample(project):
    query = """
        SELECT UTC_TIMESTAMP(6),l.LOCK_DATA,b.TRX_ROWS_LOCKED,b.TRX_ROWS_MODIFIED
        FROM performance_schema.data_lock_waits d
        JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID=d.REQUESTING_ENGINE_LOCK_ID
        JOIN information_schema.innodb_trx b ON b.TRX_ID=d.BLOCKING_ENGINE_TRANSACTION_ID
        WHERE l.OBJECT_SCHEMA='sunnytech_perf' AND l.OBJECT_NAME='account'
          AND l.INDEX_NAME='PRIMARY' AND b.TRX_ROWS_MODIFIED>20;
        DO SLEEP(0.2);
    """
    subprocess.run([*compose(project), "exec", "-T", "mysql", "sh", "-ec",
                    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB performance_schema'],
                   input=query * 100, text=True, cwd=HERE, check=True)


if __name__ == "__main__":
    observe(int(sys.argv[1]))
