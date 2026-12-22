"""Load and verify deterministic fixtures in the local performance stack."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess
import sys

HERE = Path(__file__).resolve().parent
TABLES = (
    "cash_entry unit_entry ledger_event trade holding operation_log "
    "generation_hourly valuation plant_price account member plant"
).split()
DEPENDENTS = (
    "plant_photo plant_trading_status_history forecast forecast_month "
    "settlement dividend plant_month smp_hourly rec_daily"
).split()


def options():
    parser = argparse.ArgumentParser(description=__doc__)
    for key, default in dict(members=100000, plants=100, trades=1000000,
                             hours=8760, seed=140).items():
        parser.add_argument("--" + key, type=int, default=default)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--reset", action="store_true", help="replace generated fixtures")
    mode.add_argument("--verify", action="store_true", help="only check current fixtures")
    args = parser.parse_args()
    for key, limit in dict(members=1000000, plants=10000, trades=10000000,
                           hours=87600, seed=2147483647).items():
        if not 1 <= getattr(args, key) <= limit:
            parser.error(f"--{key} must be between 1 and {limit}")
    if args.trades > args.members * 1000 or args.hours * args.plants > 10000000:
        parser.error("Limit: 1000 trades per member and 10 million generation rows")
    return args


def prepare(reset):
    # A failed CHECK terminates the batch before any fixture tables are cleared.
    checks = """
CREATE TABLE IF NOT EXISTS perf_seed_owner (id INT PRIMARY KEY);
"""
    checks += "".join(
        f"INSERT INTO seed_guard SELECT 0 FROM {table} LIMIT 1;\n"
        for table in DEPENDENTS + ([] if reset else TABLES)
    )
    if reset:
        checks += """
INSERT INTO seed_guard SELECT EXISTS(SELECT 1 FROM perf_seed_owner WHERE id=1);
SET FOREIGN_KEY_CHECKS=0;
"""
        # DELETE fires the generation invalidation trigger even for removed plants.
        checks += "".join("DELETE FROM generation_hourly;\n" if table == "generation_hourly"
                          else f"TRUNCATE TABLE {table};\n" for table in TABLES)
        checks += "SET FOREIGN_KEY_CHECKS=1;\n"
    return checks + "INSERT IGNORE INTO perf_seed_owner VALUES (1);\n"


def compose(project):
    context = "desktop-linux" if os.name == "nt" else "default"
    return ["docker", "--context", context, "compose", "-p", project, "-f", "compose.yaml"]


def run(args, project="sunnytech-perf"):
    sql = f"""
CREATE TEMPORARY TABLE seed_guard (ok INT NOT NULL CHECK (ok=1));
INSERT INTO seed_guard SELECT DATABASE()='sunnytech_perf' AND CURRENT_USER()='perf@%'
    AND GET_LOCK('sunnytech_perf.seed',0)=1;
INSERT INTO seed_guard SELECT EXISTS(
    SELECT 1 FROM flyway_schema_history WHERE version='10' AND success=1);
SET @members={args.members}, @plants={args.plants}, @trades={args.trades},
    @hours={args.hours}, @seed={args.seed};
"""
    if not args.verify:
        try:
            import bcrypt
        except ImportError:
            sys.exit("Install bcrypt first: python -m pip install -r infra/perf/requirements.txt")
        password = os.getenv("PERF_MEMBER_PASSWORD") or secrets.token_urlsafe(24)
        if len(password.encode()) > 72:
            sys.exit("PERF_MEMBER_PASSWORD must be at most 72 bytes")
        hashed = bcrypt.hashpw(password.encode(), bcrypt.gensalt(rounds=10)).decode()
        sql += prepare(args.reset)
        sql += f"SET @password_hash='{hashed}';\n"
        sql += (HERE / "seed.sql").read_text(encoding="utf-8") + "\n"
    sql += (HERE / "verify.sql").read_text(encoding="utf-8")
    result = subprocess.run(
        [*compose(project), "exec", "-T", "mysql", "sh", "-ec",
         'export MYSQL_PWD="$MYSQL_PASSWORD"; exec mysql --protocol=socket '
         '-uperf --default-character-set=utf8mb4 --batch --skip-column-names sunnytech_perf'],
        cwd=HERE, input=sql.encode(), capture_output=True,
    )
    summary = result.stdout.decode().strip()
    if result.returncode or summary.splitlines()[-1:] != ["OK"]:
        detail = result.stderr.decode(errors="replace").strip() or summary
        sys.exit(f"{detail}\nCheck the perf stack, V10 migration, seed options and DB ownership. "
                 "Use --reset only to replace generated data.")
    return summary


if __name__ == "__main__":
    print(run(options()))
