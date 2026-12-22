"""Compare GenerationMapper-style queries and KST rollups on isolated MySQL."""
import json
import os
import secrets
from argparse import Namespace
from pathlib import Path

from baseline import docker, query
from seed import run, HERE


def queries(start, end, monthly):
    key = "YEAR(hour_at), MONTH(hour_at)" if monthly else "DATE(hour_at)"
    raw = f"""SELECT MAX(hour_at),COUNT(*),SUM(generation_kwh)
        FROM generation_hourly WHERE plant_id=1 AND hour_at>='{start}' AND hour_at<'{end}'
        AND data_status='COMPLETE' AND generation_kwh IS NOT NULL GROUP BY {key}"""
    if monthly and (not start.endswith("-01") or not end.endswith("-01")):
        # A monthly bucket cannot answer a partial month.
        roll = f"""SELECT MAX(latest),SUM(hours_known),SUM(kwh) FROM generation_daily_perf
            WHERE plant_id=1 AND day_at>='{start}' AND day_at<'{end}'
            GROUP BY YEAR(day_at),MONTH(day_at)"""
    else:
        table, col = ("monthly", "month_at") if monthly else ("daily", "day_at")
        roll = f"""SELECT latest,hours_known,kwh FROM generation_{table}_perf
            WHERE plant_id=1 AND {col}>='{start}' AND {col}<'{end}'"""
    return raw, roll


def benchmark(project):
    def sql(statement):
        return query(project, statement)

    def root(statement):
        return docker(project, "exec", "-T", "mysql", "sh", "-ec",
                      'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB performance_schema',
                      stdin=statement)

    def compare(pair):
        a, b = [sorted(sql(q).splitlines()) for q in pair]
        if a != b:
            raise RuntimeError((pair, a[:2], b[:2]))
        return a

    def measure(q):
        plan = sql("EXPLAIN ANALYZE " + q)
        sql((q + ";\n") * 10)
        root("TRUNCATE TABLE events_statements_history_long")
        sql((q + ";\n") * 100)
        samples = root("""SELECT ROUND(TIMER_WAIT/1e9,6),ROWS_EXAMINED
          FROM events_statements_history_long WHERE CURRENT_SCHEMA='sunnytech_perf'
          AND SQL_TEXT LIKE 'SELECT%generation_%' ORDER BY TIMER_WAIT""").splitlines()
        if len(samples) != 100:
            raise RuntimeError(f"Expected 100 samples, got {len(samples)}")
        return {"p95_ms": float(samples[94].split()[0]), "rows_examined": sorted(
            {int(s.split()[1]) for s in samples}), "plan": plan.replace("\\n", "\n")}

    root("UPDATE setup_consumers SET ENABLED='YES' WHERE NAME='events_statements_history_long'")
    ddl = (HERE / "rollup.sql").read_text(encoding="utf8")
    sql(ddl)
    results = {}
    for name, start, end, monthly in [
            ("day31", "2025-01-01", "2025-02-01", False),
            ("day365", "2025-01-01", "2026-01-01", False),
            ("month12", "2025-01-01", "2026-01-01", True),
            ("partial", "2025-01-21", "2025-04-12", True)]:
        pair = queries(start, end, monthly)
        rows = compare(pair)
        if not rows:
            raise RuntimeError(name)
        results[name] = {"buckets": len(rows), "raw": measure(pair[0]), "rollup": measure(pair[1])}
        if name in ("day365", "month12"):
            indexed = pair[0].replace("FROM generation_hourly",
                                      "FROM generation_hourly FORCE INDEX (plant_id)")
            compare((indexed, pair[1]))
            results[name]["forced_index"] = measure(indexed)
        print(name, [results[name][k]["p95_ms"] for k in ("raw", "rollup")], flush=True)

    sql("""DELETE FROM generation_hourly WHERE plant_id=1 AND hour_at='2025-01-31 23:00:00';
        UPDATE generation_hourly SET generation_kwh=0 WHERE plant_id=1 AND hour_at='2025-02-01 12:00:00';
        UPDATE generation_hourly SET generation_kwh=123.456 WHERE plant_id=1 AND hour_at='2025-02-01 13:00:00';
        UPDATE generation_hourly SET data_status='MISSING' WHERE plant_id=1
          AND hour_at>='2025-02-02' AND hour_at<'2025-02-03';""")
    refresh = "CALL refresh_generation_perf('2025-01-31','2025-02-03')"
    snapshots = []
    for _ in range(2):
        sql(refresh)
        daily = compare(queries("2025-01-31", "2025-02-03", False))
        if [int(x.split("\t")[1]) for x in daily] != [23, 24]:
            raise RuntimeError(daily)
        snapshots.append([daily, compare(queries("2025-01-01", "2025-03-01", True)),
                          compare(queries("2025-01-31", "2025-02-03", True))])
    if snapshots[0] != snapshots[1]:
        raise RuntimeError("Refresh not idempotent")
    results["after_correction"] = snapshots[0]
    return results


if __name__ == "__main__":
    project = "sunnytech-rollup-" + secrets.token_hex(8)
    os.environ["MYSQL_ROOT_PASSWORD"] = secrets.token_hex(18)
    try:
        docker(project, "-f", "-", "up", "-d", "--wait", "api",
               stdin='services:\n  mysql:\n    environment:\n      MYSQL_RANDOM_ROOT_PASSWORD: ""\n      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD}\n')
        docker(project, "stop", "api")
        run(Namespace(members=400, plants=4, trades=400, hours=8760, seed=140,
                      reset=False, verify=False), project)
        results = benchmark(project)
        with Path("rollup-results.json").open("x", encoding="utf8") as out:
            json.dump(results, out, indent=2)
            out.write("\n")
    finally:
        docker(project, "down", "--volumes")
