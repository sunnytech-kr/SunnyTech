# 로컬 API 접근 로그

Docker Compose v2, Bash, Python 3, Ruby, OpenSSL 3을 사용한다. 저장소 루트에서 실행한다.

```sh
./scripts/elk.sh check
./scripts/elk.sh up
./scripts/elk.sh status
./scripts/elk.sh smoke
./scripts/elk.sh down
```

기존 sunnytech-local-release 프로젝트와 DB 볼륨을 공유한다. up은 로컬 앱도 빌드하고 API를 재생성할 수 있으며 시작 시 Flyway가 실행된다. down은 로컬 앱까지 중지하고 볼륨을 남긴다. 운영 환경에는 적용하지 않는다.

check는 로컬 앱 환경 파일이 없으면 만들고 .private에 비밀번호와 인증서를 생성한다. .private은 0700이며 Git에서 제외한다. 컨테이너가 읽을 개별 키와 인증서만 읽기 전용으로 마운트한다. UI 인증서는 180일간 유효하다. .private/credentials는 ES 데이터 볼륨과 함께 보존한다. Docker 관리자에게 컨테이너 환경 변수가 보이므로 inspect 결과나 전체 compose config를 공유하지 않는다.

up은 smoke까지 실행한다. Kibana 준비가 늦으면 status 확인 후 smoke를 재실행한다. smoke는 sunny-http 데이터 뷰를 등록하고 API 요청의 X-Trace-Id로 검색한다. 익명 접근 차단, 수집 계정 검색 거부, 조회 계정 쓰기 권한 부재도 검사한다.

https://127.0.0.1:5601 에서 observer로 로그인한다. 비밀번호는 로컬 .private/credentials에서 ELK_READER 항목만 확인한다. 자체 CA이므로 브라우저에서 경고가 나타날 수 있다. 아래 명령으로 확인한 SHA-256 지문과 브라우저에 표시되는 서버 인증서를 대조한다. 불일치하면 접속하지 않는다.

```sh
openssl x509 -in infra/elk/.private/ui.crt -noout -fingerprint -sha256
```

Discover에서 sunny-http-*를 선택하고 trace_id 또는 status >= 500 으로 검색한다. @timestamp는 수집 시각이다. 서버가 생성한 trace_id는 HTTP 요청 단위이며 AI 서버나 배치에 전달되지 않는다.

- API 전용 파일만 Logstash에 읽기 전용으로 연결한다. Docker 소켓, 일반 콘솔 로그, DB, 원장은 수집하지 않는다. 기존 웹 서버와 앱의 자체 로그에는 이 필터가 적용되지 않는다.
- API 파일은 10MB마다 또는 매일 회전한다. 아카이브는 3일, 합계 50MB로 제한한다. ES 일별 인덱스는 생성 7일 후 ILM 삭제 대상이 된다. 서비스가 꺼져 있으면 정리가 지연될 수 있다.
- ES는 내부 네트워크에서 HTTPS로만 접근한다. Logstash는 클러스터 모니터링과 sunny-http-* 자동 생성 및 문서 추가 권한을 가진다. observer는 기본 공간의 Discover와 대시보드, 해당 인덱스만 조회한다.
- 접근 로그는 운영 분석용이다. 로그 누락이나 재수집 가능성이 있어 거래 확정이나 원장 대사 근거로 사용하지 않는다.

## 거래·AI·정산 이벤트

변경 후 저장소 루트에서 `./scripts/elk.sh up`을 실행한다. 기존 데이터 뷰 sunny-http-*에는 이전 인덱스와 새 sunny-http-v2-*가 함께 포함된다. 새 인덱스에는 HTTP와 업무 이벤트가 모두 들어간다. 요청 수를 집계할 때는 반드시 `method: *`로 제한한다.

| Discover 검색식 | 해석 |
| --- | --- |
| `operation: (BUY or REDEEM) and outcome: COMMITTED` | 새로 커밋한 매수·환매 |
| `outcome: REPLAYED` | 기존 주문 응답 재사용 |
| `lock_query_ms >= 100` | 발전소·계좌·보유량 잠금 조회의 합이 100ms 이상 |
| `operation: (FORECAST or ANALYSIS or RISK or SEARCH) and not outcome: SUCCESS` | 외부 AI 호출 실패 |
| `operation: SETTLEMENT and outcome: WAITING_INPUTS` | 입력 누락으로 보류된 정산 |
| `operation: SETTLEMENT and outcome: RECONCILIATION_FAILED` | 배치 대사 실패 |

HTTP 이벤트와 요청 처리 중 발생한 업무 이벤트는 trace_id를 공유한다. 업무별 event_id로 중복 색인을 방지한다. lock_query_ms는 DB 처리 및 왕복 시간을 포함하므로 순수 잠금 대기 시간으로 해석하지 않는다. AI 성공은 HTTP 200과 JSON 객체 수신까지를 뜻한다. 이후 도메인 검증이나 저장 결과는 포함하지 않는다. AI 요청 본문, 회원·계좌·금액, 예외 원문은 수집하지 않는다.

정산은 별도 프로세스이며 독립적인 trace_id를 부여한다. 로컬 앱이 실행 중일 때 `./scripts/elk.sh settlement`는 대기 중인 로컬 정산 건을 실제 처리하므로 테스트 DB에서만 실행한다. up이나 smoke는 정산을 실행하지 않는다. 큐가 비어 있으면 이벤트가 없다. 기존 local-release 스크립트로 실행한 배치는 ELK 전용 볼륨을 사용하지 않는다.

## 운영 분리 배포

앱 EC2의 API 전용 JSON 파일을 Filebeat로 읽고 별도 ELK EC2의 Logstash로 전송한다.
배치 파일이나 일반 stdout은 수집하지 않는다. 업무 이벤트는 OperationLog 호출이 포함된 API 이미지에서만 생성된다.
7일 삭제 정책은 인덱스 생성 시점 기준이며 @timestamp는 Logstash 처리 시각이다.
전송 중단이 길어지면 파일 순환으로 미수집 로그가 생길 수 있다. 거래 원장 용도로 사용하지 않는다.

### 사전 확인

- 저장소 루트에서 Docker Compose 2.24.4 이상, OpenSSL 3, Python 3, Ruby로 `scripts/elk-prod.sh check` 실행.
  임시 키로 구성만 검증하며 운영 컨테이너를 시작하지 않는다.
- 수신 서버는 메모리 8 GiB를 초기 목표로 두고 디스크 여유와 JVM 사용량을 관찰한다.
  서버에서 vm.max_map_count가 262144 이상인지 확인한다.
- TCP 5044는 앱 보안 그룹에서 ELK 사설 IP로만 허용한다. 9200, 5601은 외부에 열지 않는다.
  Kibana는 SSM 포트 포워딩으로 127.0.0.1:5601에 연결한다.
- 아래 명령은 각각 동일 버전의 저장소 루트에서 실행한다. .private는 소유자 전용 0700을 유지한다.
  앱 서버에서는 filebeat.yml 소유자를 root 또는 UID 1000으로 설정하고 그룹과 기타 사용자의 쓰기를 금지한다.

### 실행 순서

1. ELK 서버에서 `scripts/elk-prod.sh init "$ELK_PRIVATE_IP"` 실행. 실제 사설 IPv4를 사용한다.
   기존 키는 덮어쓰지 않는다. .private/server를 암호화 백업하고 180일 이내에 인증서를 교체한다.
   CA 개인키는 생성 직후 폐기하므로 교체 시 양쪽 신뢰 체인과 키를 함께 갱신하고 기존 credentials는 유지한다.
2. ELK 서버에서 `scripts/elk-prod.sh receiver` 실행. 기존 로컬 스택과 볼륨·비밀번호를 공유하지 않는다.
   infra/elk/.private/client 디렉터리만 승인된 암호화 채널로 앱 서버의 같은 경로에 복사한다.
   server 디렉터리와 관리자 비밀번호는 전송하지 않는다.
3. 앱 서버에서 기존 배포와 동일한 환경 파일, 이미지 digest, 프로젝트 이름 sunnytech-app을 확인한다.
   AccessLogFilter가 포함된 이미지인지 확인한 후 `APP_ENV=/절대경로/app.env scripts/elk-prod.sh sender` 실행.
   Filebeat 설정과 연결 검사를 통과하면 API 컨테이너가 재생성될 수 있다.
   이후 SSM 배포 문서의 Compose 호출에도 app.yaml 다음 sender.yaml을 포함하고
   ELK_PRIVATE_IP를 제공해야 재배포 시 수집 설정이 유지된다.
4. ELK 서버에서 `infra/elk/smoke.sh --production "https://$API_DOMAIN"` 실행.
   sunny-http 데이터 뷰를 등록하고 발전소 목록 요청의 X-Trace-Id로 검색한다.
   익명 검색 거부, 수집 계정 검색 거부, 조회 계정 쓰기 제한 및 쿼리 문자열 제외를 확인한다.
5. 수집을 중단할 때는 앱 서버에서 동일한 환경으로 Filebeat만 중지한다.
   API 설정 복원은 기존 app.yaml만 사용하여 api 서비스를 재생성한다. DB와 로그 볼륨은 삭제하지 않는다.
