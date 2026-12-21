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

변경 후 저장소 루트에서 `./scripts/elk.sh up`을 실행한다. 기존 데이터 뷰 sunny-http-*에는 이전 인덱스와 새 sunny-http-v3-*가 함께 포함된다. 새 인덱스에는 HTTP와 업무 이벤트가 모두 들어간다. 운영 요청 수는 `source: edge`, Spring 처리 건수는 `source: spring`으로 각각 집계한다. 두 종류를 합치면 요청이 중복된다.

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

## 운영 연결

이 버전은 배포 설정이다. 기존 서버에 파일을 반영하고 새 API·배치 이미지를 실행해야 내부 이벤트가 생긴다.
Filebeat 한 개가 Caddy, Spring, 정산 전용 파일을 각각 읽는다. API와 Filebeat는 별도 Compose 프로젝트로 실행한다.
기존 v2 인덱스는 유지하고 새 이벤트는 strict 매핑의 v3 인덱스에 기록한다.

| source | 의미 | 예시 |
| --- | --- | --- |
| edge | Caddy 응답과 전체 소요 시간 | `source: edge and status >= 500` |
| spring | API 경로 템플릿, 예외 클래스와 API 처리 시간 | `source: spring and not exception: NONE` |
| operation | 매매와 AI 호출 결과 | `source: operation and outcome: FAILED` |
| batch | 별도 정산 작업 | `source: batch and operation: SETTLEMENT` |

Caddy가 외부 X-Sunny-Trace를 요청 UUID로 덮어쓴다. 공개 API 진입점이 Caddy로 제한된 경우에만
sender.yaml의 trust-edge를 사용한다. 응답 X-Trace-Id에서 하이픈을 제거한 값을 Discover의
`trace_id`로 검색한다. Spring은 매핑 전 거절된 요청에 UNMATCHED를 사용한다.
예외 원문·스택·요청 URL·본문은 전송하지 않는다. 새 경로는 docs/openapi.yaml과 filter.rb에서 함께 갱신한다.
정산은 HTTP 요청과 독립적이다. 중앙 수집이 오래 중단되면 순환된 로그가 유실될 수 있다.

### 배포 및 검증 순서

1. 저장소 루트에서 `scripts/elk-prod.sh check`로 임시 인증서와 Compose 구성을 확인한다.
   수신 서버에 Docker Compose 2.24.4 이상과 vm.max_map_count 262144 이상을 준비한다.
   instance.yaml은 x86_64 Amazon Linux 2023용이다. 앱 그룹의 발신과 수신 서버의 인바운드에
   두 그룹 사이 TCP 5044만 허용한다. 외부에 9200·5601을 개방하지 않는다.
2. 기존 ELK 서버의 .private/server와 볼륨은 유지한다. 신규 구성에서만
   `scripts/elk-prod.sh init "$ELK_PRIVATE_IP"`를 실행한다. 서버용 CA와 Filebeat 인증용 CA를
   분리한다. 앱에는 .private/client만 제공한다. 키 디렉터리는 0700으로 관리하고
   인증서는 180일 이전에 교체한다. 기존 운영 방식처럼 앱에서 CSR을 생성한 경우 client.key는
   앱에만 두고 서버의 sender-ca.crt와 클라이언트 인증서의 신뢰 관계를 확인한다.
3. ELK 서버에서 `scripts/elk-prod.sh receiver`를 실행한다. 새 setup.sh가 적용되어
   인덱스 템플릿에 source, route, exception이 추가된 다음 Logstash를 시작한다.
4. 앱 호스트의 기존 production/Caddyfile을 백업하고 infra/elk/Caddyfile로 교체해 검증·reload한다.
   edge.yaml의 bind 원본은 Docker 볼륨의 sunny-logs 하위 디렉터리만 가리켜야 한다.
   인증서가 있는 상위 디렉터리는 마운트하지 않는다. 로그 폴더는 0750, root 그룹으로 유지한다.
   edge-filebeat.yml은 root 소유 0644로 설치한다. 기존 .private/client/address에 ELK_PRIVATE_IP를 지정한다.
5. 앱 서버의 production과 elk 디렉터리는 같은 부모 아래에 둔다. API 이미지와 환경 파일을 확인한 뒤
   `sudo APP_ENV=/etc/sunnytech/app.env scripts/elk-prod.sh sender`를 실행한다.
   이 명령은 API를 재생성할 수 있다. 이후 SSM 배포에서도 app.yaml 다음에 sender.yaml을 함께 사용하거나
   병합한 설정을 유지한다. 그렇지 않으면 다음 배포 때 API 로그가 중단된다.
6. 배치가 실행 중이지 않을 때 settlement.xml을 /opt/sunnytech/elk/settlement.xml에 설치하고
   기존 unit을 백업한 뒤 infra/elk/sunnytech-batch.service로 교체한다. systemctl daemon-reload 후
   다음 예약 실행을 확인한다. 로그 검증을 위해 운영 정산을 강제로 실행하지 않는다.
7. 수신 서버에서 `infra/elk/smoke.sh --production "https://$API_DOMAIN"`으로 동일한 요청의 edge,
   spring 이벤트와 경로, 읽기 권한을 확인한다. `scripts/elk-tunnel.sh`는 로컬 15601을 사용한다.
8. 롤백 시 기존 Caddyfile과 배치 unit을 복원하고 기존 app.yaml만 사용해 API를 재생성한다.
   Filebeat는 edge.yaml에서만 중지한다. 데이터 볼륨은 삭제하지 않는다.
