# SunnyTech 운영 모니터링

## 로컬에서 확인

기존 perf 스택과 별도인 sunnytech-monitor-preview에서 운영과 같은 monitoring 프로필, Grafana 인증, Prometheus 수집 설정을 실행한다. JDK 17, Docker Compose v2, Python 및 infra/perf/requirements.txt가 필요하다. 저장소 루트에서 실행한다.

```powershell
./backend/gradlew.bat -p backend :api:bootJar
python -B infra/production/preview.py
# 최소 30초 뒤
python -B infra/production/check_monitoring.py --preview
```

[서비스 상태](http://127.0.0.1:13001/d/sunnytech-overview) · [API](http://127.0.0.1:13001/d/sunnytech-api) · [발전량](http://127.0.0.1:13001/d/sunnytech-generation) · [로컬 수집 상태](http://127.0.0.1:19091/targets)

아이디는 admin이고 초기 암호는 infra/production/.preview/grafana-password.txt에 생성된다. Windows에서는 다음 명령으로 복사할 수 있다.

```powershell
Get-Content -Raw infra/production/.preview/grafana-password.txt | Set-Clipboard
```

이 파일은 Git에서 제외한다. 암호를 변경했다면 초기 암호를 쓰는 검사 스크립트 대신 로그인 화면으로 확인한다. 미리보기 전용 DB에 2개 발전소의 2025년 합성 자료를 넣는다. demo가 약 15초마다 한 관측값을 바꾸며 3초 간격으로 목록·일별·월별 API를 호출한다. 로컬 API는 127.0.0.1:18081에만 열리며 스택을 중지하려면 `python -B infra/production/preview.py stop`을 실행한다. 데이터와 로그인 정보는 유지한다. 재시작은 preview.py를 다시 실행한다.

## 앱 EC2에서 최초 활성화

1. 기존 [앱 배포 절차](README.md)와 [DB 마이그레이션](../perf/generation-api.md)을 먼저 확인한다. 운영에는 monitoring-local.yaml, demo 및 로컬 암호를 복사하지 않는다. 동일 릴리스의 app.yaml, monitoring.yaml, monitoring/ 설정과 ../perf/dashboards/*.json을 상대 경로 그대로 배치한다. main 배포 스크립트는 SSM에 이미지 digest를 전달하며 설정 파일을 동기화하지 않는다. SSM 문서가 갱신한 app.yaml과 /etc/sunnytech/app.env를 계속 사용하는지 확인한다.
2. Terraform의 앱 사양은 t4g.micro다. free -h, df -h, docker stats --no-stream으로 배치 실행 시점까지 포함한 여유 용량을 점검한다. Prometheus 192MiB, Grafana 320MiB가 컨테이너별 메모리 상한이다. 앱과 OS를 포함해 여유가 부족하면 호스트 증설 후 적용한다. Prometheus는 7일 또는 1GB의 보존 기준을 사용한다. WAL, Grafana DB, 로그를 위한 추가 공간을 확보한다.
3. 앱의 /etc/sunnytech/app.env에 SUNNYTECH_API_PROFILES=monitoring을 지정한다. 별도 활성 프로필이 이미 있으면 쉼표로 함께 지정한다. monitoring 설정이 포함된 API 이미지가 필요하다. perf 프로필은 운영에 사용하지 않는다.
4. 초기 관리자 암호는 비밀 저장소에서 준비한다. 앱 EC2에 root로 접속해 아래 예시처럼 입력한다. 마운트된 파일은 컨테이너의 Grafana UID 472에서 읽을 수 있어야 한다. 환경 변수나 Git, SSM 명령 본문에 비밀번호를 남기지 않는다.

```bash
(
  set -eu
  umask 077
  file=/etc/sunnytech/grafana-admin-password
  test ! -e "$file"
  read -rs -p 'Grafana initial password: ' password
  test "${#password}" -ge 20
  printf '%s' "$password" > "$file"
  chown 472:0 "$file"
  chmod 0400 "$file"
)
```

5. 앱 호스트의 infra/production 경로에서 실행한다. 기존 ELK overlay를 사용하는 경우 기존 배포와 같은 overlay 조합을 유지한다. API 재생성 시 일시 중단이 발생할 수 있다. SSM으로 기존 API 배포를 완료했다면 별도 API 재생성은 생략한다.

```bash
set -eu
test -s /etc/sunnytech/grafana-admin-password
docker compose --env-file /etc/sunnytech/app.env -f app.yaml up -d --wait api
docker network inspect sunnytech-app_default >/dev/null
docker compose -f monitoring.yaml config --quiet
docker compose -f monitoring.yaml up -d --wait
docker compose -f monitoring.yaml exec -T prometheus promtool check config /etc/prometheus/prometheus.yml
docker compose -f monitoring.yaml ps
```

Caddy는 기존 /api/*만 프록시한다. API 9091은 앱 Docker 네트워크에서 접근하며 GET /actuator/prometheus만 노출한다. Prometheus 9090은 호스트에 게시하지 않는다. 같은 네트워크에는 신뢰할 수 있는 컨테이너만 연결한다. Grafana는 별도 네트워크에서 Prometheus에 접근하고 호스트의 127.0.0.1:13001에만 게시한다. 보안 그룹에 모니터링용 인바운드 규칙을 추가하지 않는다. RDS 자격 증명을 모니터링 서비스에 제공하지 않는다.

## 운영 대시보드 접속과 확인

운영자 PC에 AWS CLI와 Session Manager 플러그인을 설치하고 앱 EC2에 대한 포트 포워딩 권한이 있는 계정을 사용한다. [AWS Session Manager 포트 포워딩 안내](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-sessions-start.html)에 따라 실제 인스턴스 ID를 입력한다. 아래 명령은 PowerShell용이다.

```powershell
$instance = Read-Host 'App EC2 instance ID'
aws ssm start-session --region ap-southeast-2 --target $instance --document-name AWS-StartPortForwardingSession --parameters 'portNumber=13001,localPortNumber=13002'
```

터널을 유지하고 [운영 Grafana](http://127.0.0.1:13002/d/sunnytech-overview)에서 admin으로 로그인한다. 처음 생성된 DB에만 파일의 초기 암호가 적용된다. 이후 변경은 Grafana 계정 설정에서 수행한다. 일상 조회에는 별도의 Viewer 계정을 사용한다. 별도 터미널에서 `python -B infra/production/check_monitoring.py`를 실행하면 익명 접근 차단, API 수집 상태, 대시보드 3개, 발전량 대기열 지표를 확인한다.

- 서비스 상태에서 up=1, 초당 요청, p95, 5xx 비율, DB 연결 사용률, JVM 힙을 확인한다. up=0은 수집 실패다. API 상태와 Docker 네트워크, 관리 포트를 점검한다.
- 발전량 화면에서 대기 월 증가와 실패율, 전체·부분 원본 조회 비율을 확인한다. 최근 요청이나 처리 건수가 없으면 비율과 평균이 비어 있을 수 있다. 10초 간격으로 수집하므로 짧은 대기열은 놓칠 수 있다.
- 서버의 로그인·발전량·목록 API에 영향이 없는지 확인한다. SSM 세션 종료 시 터널이 닫힌다. 같은 호스트 전체가 중단되면 이 대시보드도 중단된다.

## 중단 및 복구

모니터링만 중단하려면 앱 호스트에서 `docker compose -f monitoring.yaml down`을 실행한다. -v 옵션을 쓰지 않아야 시계열과 Grafana 계정 볼륨이 유지된다. 앱 네트워크를 삭제하기 전에도 이 순서를 지킨다. 설정을 바꿀 때는 monitoring.yaml 스택을 재생성하고 다시 검사한다. 지표 노출까지 종료하려면 app.env에서 monitoring 프로필을 제거하고 기존 절차로 API를 재생성한다.
