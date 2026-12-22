"""Run identical plant reads against two API builds in separate Compose projects."""
import json
import os
import re
import secrets
import subprocess
from argparse import Namespace
from pathlib import Path

from baseline import docker, query
from seed import HERE, compose, run

CASES = {
    "first": "?size=20",
    "search": "?keyword=Solar%201&riskLevel=LOW&size=20",
    "price": "?sortBy=PRICE&sortDirection=DESC&page=5&size=20",
    "yield": "?sortBy=DIVIDEND_YIELD&sortDirection=DESC&minDividendYieldPct=6.1&size=20",
    "detail": "/1",
}


def sample(project, suffix):
    def root(q):
        return docker(project, "exec", "-T", "mysql", "sh", "-ec",
                      'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB performance_schema', stdin=q)

    root("TRUNCATE TABLE events_statements_history_long")
    load = subprocess.run([*compose(project), "run", "--rm", "--no-deps", "-T", "-e",
                           "QUERY=" + suffix, "k6", "run", "--quiet", "-"], cwd=HERE,
                          input=(HERE / "plant-query.js").read_text(), text=True, capture_output=True)
    if load.returncode:
        raise RuntimeError(load.stderr[-900:])
    result = json.loads(load.stdout)
    result["digest"] = re.search(r"DIGEST=([0-9a-f]{64})", load.stderr).group(1)
    rows = root("""
      SELECT COUNT(*),SUM(ROWS_EXAMINED),ROUND(SUM(TIMER_WAIT)/1e9,3),HEX(MIN(SQL_TEXT))
      FROM events_statements_history_long
      WHERE CURRENT_SCHEMA='sunnytech_perf' AND EVENT_NAME='statement/sql/select'
        AND SQL_TEXT LIKE '%FROM plant p%'
      GROUP BY DIGEST ORDER BY MIN(SQL_TEXT);
    """)
    result["queries"] = []
    for row in rows.splitlines():
        calls, examined, ms, hexsql = row.split()
        statement = bytes.fromhex(hexsql).decode()
        if not statement.strip().upper().startswith("SELECT"):
            raise RuntimeError("Expected a plant SELECT")
        plan = query(project, "EXPLAIN ANALYZE " + statement)
        result["queries"].append(dict(calls=int(calls), examined=int(examined),
                                      ms=float(ms), plan=plan.replace("\\n", "\n")))
    if sum(q["calls"] for q in result["queries"]) != (130 if suffix == "/1" else 260):
        raise RuntimeError("Unexpected number of mapped SELECTs: " + str(result)[:450])
    return result


def compare(mode):
    project = "sunnytech-plants-" + secrets.token_hex(8)
    os.environ["MYSQL_ROOT_PASSWORD"] = secrets.token_hex(18)
    override = """services:
  mysql:
    command: ["--performance-schema-max-sql-text-length=8192"]
    environment:
      MYSQL_RANDOM_ROOT_PASSWORD: ""
      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD}
"""
    if mode == "before":
        override += '  api:\n    volumes: ["../../backend/api/build/plant-before.jar:/app/api.jar:ro"]\n'
    try:
        docker(project, "-f", "-", "up", "-d", "--wait", "api", stdin=override)
        run(Namespace(members=500, plants=500, trades=500, hours=24,
                      seed=140, reset=False, verify=False), project)
        query(project, """
          INSERT INTO valuation (plant_id,annual_dividend_per_unit_krw,valuation_status,analysis_status,valued_at)
          SELECT p.id,IF(x.id=20,600+MOD(p.id,70),100+x.id),
                 IF(x.id=21,'FAILED','SUCCESS'),'PENDING',TIMESTAMPADD(DAY,x.id,'2025-01-01')
          FROM plant p CROSS JOIN plant x WHERE x.id<=21 ORDER BY p.id,x.id;
          ANALYZE TABLE plant,plant_price,valuation;
        """)
        docker(project, "exec", "-T", "mysql", "sh", "-ec",
               'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot performance_schema',
               stdin="UPDATE setup_consumers SET ENABLED='YES' WHERE NAME='events_statements_history_long'")
        results = {}
        for key, suffix in CASES.items():
            r = results[key] = sample(project, suffix)
            print(mode, key, r["p95_ms"], sum(x["examined"] for x in r["queries"]), flush=True)
        return results
    finally:
        docker(project, "down", "--volumes")


if __name__ == "__main__":
    for mode in ("before", "after"):
        results = compare(mode)
        if mode == "before":
            original = results
        elif any(results[k]["digest"] != original[k]["digest"] for k in CASES):
            raise RuntimeError("Response changed")
        with Path(f"plants-{mode}.json").open("x", encoding="utf8") as out:
            json.dump(results, out, indent=2)
            out.write("\n")
