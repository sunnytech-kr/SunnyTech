# 로컬 API 성능 측정 (#139)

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

## 재실행과 종료

infra/perf에서 실행한다. 코드가 바뀌면 API JAR을 다시 빌드한 뒤 컨테이너를 다시 만든다.

```powershell
docker compose up -d --force-recreate --wait api
docker compose run --rm k6
docker compose down
```

down은 DB 볼륨을 보존한다. 장기 비교에 필요한 측정 결과는 종료 전에 별도 보관한다.
