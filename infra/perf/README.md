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
