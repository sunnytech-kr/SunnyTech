"""Run the default history pages on connection-local synthetic MySQL tables."""
import os
import re
import statistics
import subprocess
from pathlib import Path
from xml.etree import ElementTree

root = Path(__file__).resolve().parents[2]
resources = root / 'backend/api/src/main/resources'
env = dict(line.split('=', 1) for line in (root / 'backend/.env').read_text().splitlines()
           if '=' in line and not line.startswith('#'))
tables = ['trade', 'plant', 'account', 'cash_entry', 'ledger_event']
sql = [f'CREATE TEMPORARY TABLE bench_{name} LIKE {name};' for name in tables]
sql.append("""
SET SESSION cte_max_recursion_depth=100001;
CREATE TEMPORARY TABLE bench_seed AS
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<100000)
SELECT n, 1+MOD(n,100) AS owner_id, 1+MOD(n DIV 100,10) AS plant_id,
       TIMESTAMPADD(SECOND,n DIV 200,'2026-01-01') AS ts FROM seq;
INSERT INTO bench_plant (id,source_code,external_id,name)
SELECT n,'test',n,CONCAT('plant',n) FROM bench_seed WHERE n<=10;
INSERT INTO bench_account (id,member_id,kind,initial_cash_krw,balance_krw)
SELECT n,n,'USER',1000000,1000000 FROM bench_seed WHERE n<=100;
INSERT INTO bench_trade
(id,member_id,account_id,plant_id,price_version,trade_seq,idempotency_key,request_hash,
 side,quantity,unit_price_krw,amount_krw,acquisition_cost_krw,realized_pnl_krw,
 remaining_cash_krw,holding_quantity,executed_at)
SELECT n,owner_id,owner_id,plant_id,'v1',n,n,SHA2(n,256),
 'BUY',1,100,100,100,0,1000,1,ts FROM bench_seed;
INSERT INTO bench_ledger_event (id,kind,trade_id) SELECT n,'BUY',n FROM bench_seed;
INSERT INTO bench_cash_entry (id,event_id,account_id,delta_krw,balance_after_krw,created_at)
SELECT n,n,owner_id,-100,1000,ts FROM bench_seed;
""")


def page(mapper):
    tree = ElementTree.parse(resources / 'mapper' / (mapper + 'Mapper.xml'))
    select = tree.find("./select[@id='findByMember']")
    include = select.find('include')
    fragment = tree.find("./sql[@id='%s']" % include.get('refid'))
    query = select.text + fragment.text + include.tail
    for table in tables:
        query = re.sub(r'\b(FROM|JOIN) ' + table + r'\b', r'\1 bench_' + table, query)
    return (query.replace('#{memberId}', '1').replace('#{query.size}', '20')
            .replace('#{query.offset}', '0').strip() + ';')


migration = (resources / 'db/migration/V10__member_history_indexes.sql').read_text()
indexes = re.findall(r'CREATE INDEX (\w+)\s+ON (trade|cash_entry) (\([a-z_, ]+\));', migration)
if len(indexes) != 2:
    raise ValueError('Unexpected V10 definitions')
# LIKE includes indexes from migrations that have already been applied.
for name, table, _ in indexes:
    sql.append(f"""SET @drop_sql=IF(EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema=DATABASE() AND table_name='{table}' AND index_name='{name}'),
        'DROP INDEX {name} ON bench_{table}', 'DO 0');
        PREPARE stmt FROM @drop_sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;""")
queries = {name: page(name) for name in ['TradeHistory', 'AccountTransaction']}
original = queries.copy()
original['TradeHistory'] = """
SELECT t.id,t.trade_seq,t.plant_id,p.name,t.side,t.quantity,t.unit_price_krw,
       t.amount_krw,t.acquisition_cost_krw,t.realized_pnl_krw,t.price_version,t.executed_at
FROM bench_trade t JOIN bench_plant p ON p.id=t.plant_id
WHERE t.member_id = 1 ORDER BY t.executed_at DESC,t.id DESC LIMIT 20 OFFSET 0;
"""
for stage, pages in [('before', original), ('after', queries)]:
    if stage == 'after':
        for name, table, columns in indexes:
            sql.append(f'CREATE INDEX {name} ON bench_{table} {columns};')
    sql.append("ANALYZE TABLE " + ", ".join("bench_" + t for t in tables) + ";")
    for name, query in pages.items():
        # Also compare a page boundary splitting equal timestamps.
        for offset in (0, 21):
            sql.append(f"SELECT 'PAGE {stage} {name} {offset}';")
            sql.append(query.replace('OFFSET 0', 'OFFSET ' + str(offset)))
        for i in range(7):
            sql.append(f"SELECT 'PLAN {stage} {name} {i}';")
            sql.append('EXPLAIN ANALYZE ' + query)

result = subprocess.run(
    ['mysql', '--no-defaults', '--protocol=TCP', '-h127.0.0.1',
     '-P' + env.get('MYSQL_PORT', '3306'), '-u' + env['SPRING_DATASOURCE_USERNAME'],
     '-Dsunnytech', '--batch', '--raw', '--skip-column-names'],
    env={**os.environ, 'MYSQL_PWD': env['SPRING_DATASOURCE_PASSWORD']},
    input='\n'.join(sql), text=True, check=True, stdout=subprocess.PIPE)
parts = re.split(r'^((?:PAGE|PLAN) (?:before|after) \w+ \d+)\n', result.stdout, flags=re.M)
records = dict(zip(parts[1::2], parts[2::2]))
for i, name in enumerate(queries):
    for offset in (0, 21):
        before = records[f'PAGE before {name} {offset}']
        if before != records[f'PAGE after {name} {offset}'] or len(before.splitlines()) != 20:
            raise RuntimeError('Page mismatch: ' + name)
    for stage in ('before', 'after'):
        plans = [records[f'PLAN {stage} {name} {j}'] for j in range(7)]
        times = [float(re.search(r'actual time=[0-9.e+-]+?\.\.([0-9.e+-]+)', p)[1]) for p in plans]
        print(name, stage, 'median ms:', statistics.median(times))
        print(plans[0].split('sunnytech.bench_')[0])
        if stage == 'after' and not all(indexes[i][0] in plan for plan in plans):
            raise RuntimeError('Unexpected index plan: ' + name)
