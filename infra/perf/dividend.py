"""Compare dividend snapshot inserts on a disposable MySQL 8.4 instance."""
import argparse
import csv
import os
import secrets
import statistics
import subprocess
from collections import defaultdict
from pathlib import Path

from seed import HERE, compose, run


def benchmark(project):
    command = [*compose(project), "-f", "dividend.compose.yaml"]

    def docker(*args, **kwargs):
        return subprocess.run([*command, *args], cwd=HERE, check=True, text=True, **kwargs)

    try:
        docker("up", "-d", "--wait", "api")
        docker("stop", "api")
        endpoint = docker("port", "mysql", "3306", stdout=subprocess.PIPE).stdout.strip()
        host, port = endpoint.rsplit(":", 1)
        if host != "127.0.0.1" or not port.isdigit():
            raise RuntimeError("Expected a loopback-only MySQL port")
        run(argparse.Namespace(members=2000, plants=1, trades=2000, hours=1416,
                               seed=140, reset=False, verify=False), project)
        docker("exec", "-T", "mysql", "sh", "-ec",
               'MYSQL_PWD="$MYSQL_PASSWORD" mysql -uperf sunnytech_perf',
               input=(HERE / "batch.sql").read_text(encoding="utf-8"))
        backend = HERE.parents[1] / "backend"
        gradle = backend / ("gradlew.bat" if os.name == "nt" else "gradlew")
        proc = subprocess.run(
            [str(gradle), "-q", ":batch:dividendWriterBenchmark"],
            cwd=backend, check=True, text=True, stdout=subprocess.PIPE,
            env={**os.environ, "PERF_DB_PORT": port},
        )
        return proc.stdout.splitlines()
    finally:
        docker("down", "--volumes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New CSV file for warmup and measured trials")
    output = parser.parse_args().output
    if output.exists():
        parser.error("Choose a new output file")
    os.environ["PERF_DB_PASSWORD"] = secrets.token_hex(24)
    lines = benchmark("sunnytech-writer-" + secrets.token_hex(8))
    header = "rewrite,batch_size,trial,rows,total_krw,com_insert,elapsed_ms"
    rows = list(csv.DictReader(lines[lines.index(header):]))
    groups = defaultdict(list)
    for row in rows:
        if int(row["trial"]) > 0:
            groups[row["rewrite"], row["batch_size"]].append(row)
    if len(groups) != 8 or any(len(values) != 3 for values in groups.values()):
        raise RuntimeError("Expected 8 strategies with 3 measured trials each")
    with output.open("x", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=header.split(","), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print("rewrite batch_size median_inserts median_ms")
    for key, values in groups.items():
        counts = [int(row["com_insert"]) for row in values]
        times = [float(row["elapsed_ms"]) for row in values]
        print(*key, statistics.median(counts), statistics.median(times))


if __name__ == "__main__":
    main()
