# 로컬 API 성능 측정 (#139)

[백엔드 성능 개선 보고서와 실험별 재현 방법 (#148)](performance-report.md)

[#144 발전량 사전 집계 부하·복구 시험](generation-operations.md) · [Grafana 발전량 대시보드](http://127.0.0.1:13000/d/sunnytech-generation)

[월 정산 지급 묶음 크기별 성능과 재시작 검증 (#155)](payment.md)

[월 정산 기지급액 누적 관리와 마이그레이션 (#156)](paid-total.md)

[배당 지급 SQL 일괄 처리와 거래 경합 비교 (#157)](payment-sql.md)

JDK 17과 Docker Compose v2 이상이 필요하다. 저장소 루트에서 PowerShell로 실행한다.
Docker Desktop은 Linux 컨테이너 모드로 시작한다.

```powershell
.\backend\gradlew.bat -p backend :api:bootJar
if ($LASTEXITCODE -ne 0) { throw 'API build failed' }
Set-Location infra/perf
if (!(Test-Path .env)) {
  Set-Content .env "PERF_DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" -Encoding ascii
}
docker compose up -d --wait
docker compose run --rm k6
```

- 전용 Compose 프로젝트 sunnytech-perf가 MySQL 8.4의 sunnytech_perf 스키마에 Flyway 마이그레이션을 적용한다. 기존 개발 DB나 운영 구성 파일은 사용하지 않는다. DB 볼륨과 함께 .env를 유지한다.
- k6는 내부 API의 GET /api/v1/plants?size=1을 가상 사용자 2명으로 30초간 호출한다. 각 요청 후 0.5초 대기하며 HTTP 200과 items 배열을 검사한다. 하나라도 실패하면 종료 코드가 0이 아니다.
- [Prometheus 대상](http://127.0.0.1:19090/targets)에서 sunnytech-api가 UP인지 확인한다. perf 프로필의 관리 포트 9091에서 5초마다 수집한다. API와 DB, 관리 포트는 호스트에 게시하지 않는다.
- [Grafana 대시보드](http://127.0.0.1:13000/d/sunnytech-api)에서 최근 5분의 응답 시간 P95, 초당 요청 수, JVM 힙, DB 연결 대기 스레드를 확인한다. 로컬 읽기 전용으로 로그인 없이 볼 수 있다. 요청 직후에는 두 번 이상 수집될 때까지 기다린다. 요청이 멈추면 최근 1분의 P95가 비어 있을 수 있다.
- k6는 클라이언트에서 전체 실행 구간을 측정하고 Grafana는 서버 측 히스토그램으로 최근 1분을 추정한다. 이 실행은 연동 확인용이다. 대량 데이터 생성과 기준 성능 측정은 #140, #141에서 진행한다.

## 대용량 데이터 생성과 검증 (#140)

위 절차로 최신 API를 빌드하고 V10 마이그레이션까지 적용한 뒤 `infra/perf`에서 실행한다.
Python 3.10 이상이 필요하다. Windows에서는 Docker Desktop의 desktop-linux, Linux에서는
default 컨텍스트를 사용한다. 별도 DB 주소를 받지 않고 sunnytech-perf 프로젝트의 mysql
컨테이너 안에서 로컬 소켓으로 sunnytech_perf 스키마에만 접속한다.

```powershell
python -m pip install -r requirements.txt
python seed.py
python seed.py --verify
```

기본값은 회원 100,000명, 발전소 100개, 매수 1,000,000건, 발전소당 8,760시간(총 876,000행),
시드 140이다. 적재 중에는 API 쓰기와 부하 테스트를 중지한다. 테이블별로 커밋하므로
마지막 줄에 OK가 표시된 뒤 테스트를 시작한다. --verify는 생성할 때와 같은 인자를 사용한다.
계좌별 잔액과 현금 원장 합계, 보유량과 조각 원장 합계, 거래별 양쪽 분개, 발전 시간과
발전량을 검사한다. 오류가 있으면 종료 코드가 0이 아니다.

### 규모 조절과 초기화

기존 데이터가 있으면 기본 실행은 중단된다. **--reset은 이 도구로 초기화한 성능 DB에서
회원·상품·거래·원장·발전량을 지우고 다시 생성한다.** 생성 후 추가한 테스트 주문도 사라진다.
Flyway 이력과 볼륨은 유지한다. 정산 등 관련 데이터가 존재하면 초기화를 거부한다.
첫 실행 도중 중단됐다면 같은 인자에 --reset을 추가한다.

```powershell
python seed.py --reset --members 1000 --plants 10 --trades 10000 --hours 168 --seed 42
python seed.py --verify --members 1000 --plants 10 --trades 10000 --hours 168 --seed 42
# 기본 규모로 다시 생성
python seed.py --reset
```

- 회원 이메일은 perf1@example.test부터 순서대로 부여한다. 로그인 실험이 필요하면 생성 전
  환경 변수 PERF_MEMBER_PASSWORD에 테스트 전용 값을 지정한다. 미지정 시 임의의 비밀번호를
  사용한다. 매번 변경되는 BCrypt 해시는 재현성 비교 대상에서 제외한다.
- 모든 매수는 조각당 10,000원에 1조각씩 체결된다. 초기 예수금은 회원당 1,000만 원이고
  회원당 최대 1,000건이다. 시드로 발전소 배정 순서와 합성 발전량을 결정한다.
  발전량은 2025년 1월 1일 00시(KST)부터 시간 단위이며 야간 0도 정상 관측값이다.
  환매, 실제 시장 가격, 예측 및 배당 내역은 생성하지 않는다.
- `python -B check_seed.py`는 무작위 이름의 별도 Compose 프로젝트에 작은 데이터를 생성한다.
  덮어쓰기 방지, 같은 시드로 재생성한 요약 일치, 시드 변경, 거래가 없는 회원과
  잔액을 1원 변경했을 때 검증이 실패하는지 확인한 후
  이 검사에서 만든 컨테이너와 볼륨만 정리한다.

## 기준 성능 측정 (#141)

[API 실행 방법과 실측 결과](baseline.md) · [월 정산 실행 방법과 실측 결과](batch.md)

[#142 배당 결과 저장 방식 비교와 실패 복구 검증](dividend.md)

두 실험은 각각 임시 Compose 프로젝트를 만들고 종료 시 해당 볼륨까지 정리한다.
기존 sunnytech-perf DB에 데이터를 적재할 필요는 없다. 비교할 때는 두 실험을 순서대로
실행하고 로컬에서 다른 부하 테스트를 동시에 실행하지 않는다.

## 재실행과 종료

infra/perf에서 실행한다. 코드가 바뀌면 API JAR을 다시 빌드한 뒤 컨테이너를 다시 만든다.

```powershell
docker compose up -d --force-recreate --wait api
docker compose run --rm k6
docker compose down
```

down은 DB 볼륨을 보존한다. 장기 비교에 필요한 측정 결과는 종료 전에 별도 보관한다.

## 매매 락 경합 비교 (#143)

JDK 17, Docker Compose v2와 Python 3가 필요하다. 저장소 루트에서 다음을 실행한다.
첫 명령은 임시 디렉터리에 세 jar와 Python 가상 환경을 만들고 각 버전을 세 번씩 비교한다.
기존 작업 폴더와 배포 환경은 변경하지 않는다. 3개 버전 × 2개 부하 유형 × 3회로 총 18번 실행한다.

- A (before) — f4b535b
- B (after) — A에서 TradeService.java, TradeMapper.java, TradeMapper.xml을 현재 작업본으로 교체한다. 발전소와 계좌, 보유 행을 잠그고 조회와 쓰기를 묶는다.
- C (conditional) — B의 임시 사본에 trade-conditional.patch를 적용한다. 플랫폼 보유 행만 조건부 UPDATE로 먼저 변경한다. 변경 후 수량을 원장에 기록하기 위해 다시 조회한다. 예수금과 사용자 보유량의 락 순서는 유지한다. 가격·정산 검증 등이 실패하면 재고 변경도 롤백된다.

```sh
bash infra/perf/compare-trades.sh | tee /tmp/trade-143-abc.jsonl
# 기존 A/B 측정에 C만 추가할 경우 위 명령 대신 실행
bash infra/perf/compare-trades.sh conditional | tee /tmp/trade-143-c.jsonl
```

이미 bcrypt가 설치돼 있고 현재 작업 코드만 한 번 측정하려면 다음을 실행한다.

```sh
(cd backend && sh gradlew :api:bootJar) && python3 infra/perf/trade_contention.py
```

비교 기준은 f4b535b의 API jar다. 동일한 측정 스크립트로 기준 jar와 변경 jar를 번갈아 각각 3회 이상 실행한다.
각 시나리오는 임의 이름의 독립 Compose 프로젝트를 생성하고 종료 시 해당 볼륨만 삭제한다.
PERF-03의 2,000계좌·4개 발전소 시드를 사용한다. 지급 배치는 실행하지 않는다.
계좌 16개를 각 가상 사용자에 고정하고 한 발전소(hot) 또는 네 발전소(spread)에 배정한다.
320건 예열 후 매수·환매 100쌍씩 총 3,200건을 HTTP로 요청한다.
응답 오류, 누락, 체결 건수 및 원장 불일치가 있으면 실행을 실패시킨다.

출력 JSON의 tps는 초당 성공 주문 수, p99는 HTTP 지연 시간(ms)이다.
Innodb_row_lock_waits와 Innodb_row_lock_time은 측정 구간 MySQL 인스턴스 전체의 행 잠금 대기 횟수와 누적 시간(ms)이다.
lock_deadlocks는 같은 구간 InnoDB 데드락 수다. 로그인과 세션 준비는 HTTP 주문 지연에서 제외되지만 DB 카운터에는 포함된다.
재고 소진은 별도 TradeIntegrationTest에서 검증한다.

### MySQL 8.4 HTTP 측정 (2026-12-22)

[원자료](trade-mysql.csv)에서 같은 조건 3회 중앙값을 계산했다. 락 대기는 인스턴스 누적 시간이다.

| 대상 | TPS | HTTP P99(ms) | 행 락 대기 횟수 | 누적 대기(ms) |
| --- | ---: | ---: | ---: | ---: |
| 집중 A | 186.50 | 125.43 | 3,199 | 150,860 |
| 집중 B | 249.67 | 113.55 | 3,199 | 112,279 |
| 집중 C | 244.27 | 102.97 | 3,199 | 114,796 |
| 분산 A | 506.89 | 46.85 | 3,183 | 34,306 |
| 분산 B | 555.27 | 43.08 | 3,185 | 30,600 |
| 분산 C | 535.92 | 52.51 | 3,181 | 31,739 |

계좌 16개로 총 57,600건을 측정했다. 요청 오류, 누락, 데드락은 모두 0건이었다.
18회 모두 예열 포함 3,520건의 체결과 현금·조각 원장 검증을 통과했다.
집중 주문에서 A 대비 B의 TPS는 33.9% 증가했고 누적 대기 시간은 25.6% 감소했다.
C의 집중 P99는 B보다 10.58ms 짧았지만 분산 P99는 9.43ms 길었다.
집중 P99의 관측 범위는 B 79.58~131.28ms, C 79.52~120.35ms였다.
각 조건을 세 번 측정해 편차가 크므로 작은 차이의 재현성은 추가 검증이 필요하다.
두 부하 모두 TPS 중앙값이 높고 누적 대기가 짧은 B를 기본안으로 유지한다.
C는 발전소 잠금을 유지하고 변경 후 원장 수량을 다시 조회한다. 조건부 UPDATE를 적용해도 플랫폼 재고에 접근하는 SQL은 두 번이다.

### H2 사전 실험 (2026-12-22)

[원자료](trade-h2.csv)는 JDK 17·H2 2.3.232에서 임시 계측을 추가한 TradeService.execute의 결과다.
HTTP·MySQL 성능 비교는 위 스크립트로 별도 실행한다. 16개 스레드와 서로 다른 16계좌가 각 1조각씩 매수·환매를 번갈아 100회 호출했다.
버전별로 별도 JVM에서 1,600건씩 24회 실행하고 첫 8회를 제외했다. 각 조건의 8회 중앙값이다.
발전소 잠금 쿼리 시간에는 SQL 처리도 포함된다. 잠금 이후 시간은 쿼리 반환부터 서비스 반환까지로 실제 락 보유 시간과 차이가 있다.

| 발전소 | TPS 전 → 후 | 서비스 P99(ms) | 발전소 잠금 쿼리 P99(ms) | 잠금 이후 P99(ms) |
| --- | ---: | ---: | ---: | ---: |
| 1곳 집중 | 1,859 → 2,244 | 82.62 → 61.34 | 41.80 → 25.58 | 1.62 → 0.90 |
| 4곳 분산 | 5,722 → 5,407 | 31.28 → 28.37 | 6.69 → 8.85 | 2.08 → 6.49 |

C의 집중 TPS는 2,256, 서비스 P99는 42.24ms였고 분산 TPS는 5,824, P99는 30.92ms였다.
A·B·C 각각 38,400건의 거래에서 현금·조각 원장 양쪽의 건수와 거래별 합계가 일치했다.
짧은 예비 실행에서는 집중 P99가 143ms에서 185ms로 증가했다. 예열과 실행 순서에 민감하고 분산 처리량도 감소했으므로 서비스 측정 결과를 MySQL HTTP 처리량으로 일반화하지 않는다.

### 발전소별 대기열 실험 D (#143, 2026-12-22)

```sh
bash infra/perf/compare-trades.sh queue | tee /tmp/trade-143-queue.jsonl
```

B와 임시 사본에만 trade-queue.patch를 적용한 D를 같은 실행에서 비교한다.
D는 한 JVM 안에서 발전소별 공정 ReentrantLock을 사용한다. 트랜잭션을 열기 전에 대기하며 커밋이나 롤백이 끝나면 다음 요청이 진입한다.
HTTP 요청 스레드는 대기 중에도 점유한다. 여러 서버 간의 거래 순번·정산 경계 보호를 위해 DB 락은 유지한다.

[MySQL 원자료](trade-queue-mysql.csv) · 16개 계좌, 유형별 3회 중앙값, 총 38,400건(예열 제외).
오류·누락·데드락은 0건이고 12회 모두 원장 대조를 통과했다.
대기열 P99는 등록 직전부터 락 획득까지 측정했다. D에서만 요청마다 잠금 해제 후 로그를 남겼으므로 기록 비용도 HTTP 지연에 포함된다.

| 부하 | TPS B → D | HTTP P99(ms) B → D | 행 락 대기 횟수 B → D | D 대기열 P99(ms) |
| --- | ---: | ---: | ---: | ---: |
| 집중 | 227.55 → 182.78 | 104.07 → 148.97 | 3,199 → 0 | 134.85 |
| 분산 | 542.01 → 473.30 | 47.38 → 53.07 | 3,183 → 0 | 39.33 |

첫 B 집중 측정은 [H2 별도 실험](trade-queue-h2.csv)과 일부 겹쳤다. 2·3회차에도 두 부하에서 모두 D의 TPS가 낮았다.
집중 HTTP P99는 2회차에 B 99.63ms, D 152.75ms였고 3회차에는 B 144.49ms, D 138.32ms로 순위가 바뀌었다.
D는 DB 행 락 대기를 없앴지만 애플리케이션에서 주문을 기다려야 한다. 처리량과 응답 시간을 고려해 B를 유지한다.
