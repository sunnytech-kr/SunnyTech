# 발전량 일별·월별 사전 집계 (#144)

[후속 검증 — 수집 비용, 혼합 부하, 동시 작업자, 장애 복구, 모니터링과 부하 한계](generation-operations.md)

[V14 트리거 교체, 지연 분석 및 검증](generation-trigger.md)

GET /api/v1/plants/{id}/generation의 응답 계약은 유지한다. KST 기준 [from, to) 범위에 대해 DAILY는 일별, 월 첫날부터 다음 월 경계까지의 MONTHLY는 월별 테이블을 읽는다. 월 중간에 시작하거나 끝나는 MONTHLY는 해당 기간의 일별 값만 합친다. HOURLY와 TOTAL은 기존 원본 조회를 유지한다.

- COMPLETE이면서 값이 있는 행의 합계, 관측 시간 수, 마지막 시각을 저장한다. 0은 관측값으로 세고, 누락과 부분 관측은 기존 서비스가 판정한다.
- 원본 INSERT·UPDATE·DELETE 트리거가 같은 트랜잭션에서 집계에 영향을 주는 발전소와 월을 generation_dirty에 등록한다. V14부터 같은 월의 정정은 한 번만 등록하고 이동 시 집계 대상이었던 이전 월과 집계 대상이 된 이후 월을 등록한다. [변경 월만 원본에서 읽는 방식](generation-partial.md)으로 대기 월과 집계 완료 월을 분리한다. 대기 목록, 집계, 원본은 동일한 REPEATABLE READ 스냅샷에서 읽는다.
- 작업자는 FOR UPDATE SKIP LOCKED로 월 하나를 확보한다. READ COMMITTED에서 일별 재작성, 월별 재작성, 대기 행 삭제를 함께 커밋한다. 같은 월의 원본 쓰기가 대기 행에서 기다리면 작업자 커밋 뒤 다시 등록된다. 실패 시 롤백 후 대기 순서를 뒤로 미루며 다음 주기에 재시도한다.

## 배포 순서

1. #145의 V12와 함께 릴리스한다면 V12 → V13 → V14 순서를 지킨다. V13 적용 후 뒤늦게 V12를 추가하면 Flyway 순서 문제가 생길 수 있어 배포 전에 버전을 확정한다. 데이터 스냅샷을 확보하고 복제 환경에서 최초 스캔 시간과 쓰기 지연을 확인한다.
2. Flyway 계정으로 SHOW GRANTS와 아래 설정을 확인한다. 테이블 DDL, 원본 SELECT 및 TRIGGER, 대기열 SELECT·INSERT·UPDATE 권한이 필요하다. 트리거 생성 계정은 배포 이후에도 유지한다. API 읽기 계정에는 세 테이블 SELECT, 작업자에는 세 테이블의 필요한 DML 권한을 부여한다. 바이너리 로그가 켜진 RDS에서는 [AWS 트리거 설정 안내](https://repost.aws/knowledge-center/rds-mysql-functions)에 따라 승인된 변경 시간에만 전용 파라미터 그룹의 log_bin_trust_function_creators를 1로 설정하고 적용 여부를 확인한다. 생성 후 기존 값으로 복구한다. 로컬 Compose는 개발 DB에만 이 옵션을 설정한다.
3. 수집 작업이 적은 시간에 API 한 대에서 Flyway를 실행한다. 최초 INSERT SELECT DISTINCT가 전체 원본을 읽어 기존 월을 등록한다. MySQL DDL은 부분 적용될 수 있으므로 실패 시 기존 API를 유지하고 테이블·트리거 및 Flyway 이력을 대조해 복구한 뒤 재시도한다. 읽기 플래그로 마이그레이션 실패를 우회할 수 없다.
4. 첫 배포에는 GENERATION_ROLLUP_READ_ENABLED=false로 원본 조회를 유지하고 작업자를 실행한다. GENERATION_ROLLUP_REFRESH_ENABLED 기본 true, GENERATION_ROLLUP_BATCH_SIZE 기본 32개월, GENERATION_ROLLUP_DELAY_MS 기본 30000ms로 한 회차 종료 후 대기한다. DB 부하와 수집 주기에 맞춰 조정한다. 대기열이 줄어드는지, 경고 로그와 쓰기 지연이 증가하는지 확인한다.
5. 아래 쿼리로 트리거 3개와 대기열을 확인한다. 대기열 처리 후 원본과 일·월 응답을 표본 대조하고 한 대부터 읽기를 활성화한다(기본 true). 이상 시 읽기를 false로 되돌리고 재시작한다. 작업 부하 문제라면 작업자도 false로 중단한다. 트리거와 대기열은 유지한다.

```sql
SELECT @@log_bin, @@log_bin_trust_function_creators;
SELECT trigger_name, definer FROM information_schema.triggers
 WHERE trigger_schema=DATABASE() AND event_object_table='generation_hourly';
SELECT COUNT(*) AS pending, MIN(queued_at) AS oldest FROM generation_dirty;
-- 정정 누락 등으로 특정 월을 수동 재계산할 때 발전소와 월 첫날을 지정
INSERT INTO generation_dirty(plant_id,month_at) VALUES (1,'2025-01-01')
ON DUPLICATE KEY UPDATE queued_at=queued_at;
```

TRUNCATE 및 테이블 교체는 트리거를 우회한다. 원본을 일괄 교체할 때는 읽기와 작업자를 먼저 끄고 기존 집계에만 남은 월까지 아래 쿼리로 등록한 후 작업자부터 재개한다.

```sql
INSERT INTO generation_dirty(plant_id,month_at)
SELECT plant_id, month_start FROM (
    SELECT plant_id, DATE_FORMAT(hour_at,'%Y-%m-01') AS month_start FROM generation_hourly
    UNION SELECT plant_id, DATE_FORMAT(day_at,'%Y-%m-01') FROM generation_daily
    UNION SELECT plant_id, month_at FROM generation_monthly
) months
ON DUPLICATE KEY UPDATE queued_at=queued_at;
```

## 로컬 API 측정 결과

[측정 원본](generation-results.json)에서 각 지표별 3회 중앙값을 계산했다. 예열 제외 241,571건에서 HTTP 오류 및 본문 불일치 0건.

| 구간 | p95 (ms) | p99 (ms) | 요청/초 | 발전량 SELECT 검사 행/요청 (약) |
|---|---:|---:|---:|---:|
| 일별 기존 | 33.53 | 35.32 | 276 | 8,760 |
| 일별 집계 | 3.08 | 4.39 | 3,095 | 366 |
| 월별 기존 | 29.57 | 31.80 | 304 | 8,760 |
| 월별 집계 | 2.12 | 2.51 | 4,374 | 13 |

대기 여부 조회도 검사 행에 포함한다. 첫 시도에서 MySQL 통계와 HTTP 건수의 차이로 중단해 전체를 재측정했다. 목표 테이블 SELECT 횟수와 k6 건수 차이는 1%까지 허용하고 별도 기록했다(최대 9건 차이). 집계 경로의 원본 SELECT나 응답 불일치는 허용하지 않았다. 기존 일별 측정 중 Gradle API 테스트도 실행되어 로컬 CPU 경합 가능성이 있다.

V11에서 V13으로 이관 후 1,200개월을 등록해 일별 36,500행, 월별 1,200행을 생성했다. 대기 중 및 처리 후 응답 일치, 원본 롤백, 0 정정, 시간·일 삭제, 연도 이동과 재삽입을 검증했다. 테스트용 작업자는 500ms 간격에 회당 최대 64개월로 설정했다. 별도 DB에서 50ms 간격으로 동일 관측값을 1씩 60회 증가시키면서 순차적으로 일·월 API를 교대로 252회 조회했다. 합계가 감소하지 않았고 재집계 후 양쪽 모두 정확히 60 증가했다. 다중 API 인스턴스의 동시 작업자 동작은 미검증이다.

## API 부하 재현

JDK 17, Docker Desktop, infra/perf의 로컬 .env와 requirements.txt를 준비한다. 2c24f6e 기준으로 :api:bootJar를 빌드해 변경 브랜치의 backend/api/build/generation-before.jar로 복사한다. 변경 브랜치의 저장소 루트에서 아래 명령을 실행한다. 결과 파일은 새 경로를 쓴다.

```powershell
./backend/gradlew.bat -p backend :api:bootJar
python infra/perf/generation_api.py infra/perf/generation-run.json
python infra/perf/generation_api.py --concurrent
```

무작위 이름의 격리된 Compose 프로젝트에서 동일한 MySQL 8.4를 유지하고 API만 교체한다. 종료 시 해당 프로젝트와 볼륨을 정리한다. 발전소 100곳 × 2025년 8,760시간, seed 140. 1번 발전소 1년 조회에 k6 8 VU로 휴지 시간 없이 각 5초 예열 후 10초씩 3회 측정한다. 매 응답 HTTP 200과 원본 본문 SHA-256 일치를 확인한다. performance_schema에서 발전량 SELECT의 검사 행 수 변화량을 요청 수로 나누고 목표 테이블 조회 횟수를 대조한다. 작업자의 잠금 SELECT는 제외한다. 이 결과는 집계 완료 후 단일 발전소 반복 조회 기준이다. 실제 운영 트래픽, 수집 병행 비용, 장시간 포화 한계는 별도 측정 대상이다.
