# 시드니 시연 서버 배포 준비 (#103)

두 ARM64 호스트에 Docker와 Compose v2를 설치하고 [이미지 게시 절차](../IMAGES.md)의 동일한 main 실행에서 성공한 세 digest를 확보한다. SSM에서 root로 작업한다. GHCR 읽기 권한을 준비하고 각 호스트의 같은 버전 infra/production 디렉터리에서 실행한다. 이 구성은 AWS 리소스를 생성하지 않는다.

## Vue 배포

Vercel에 Git 자동 배포를 연결하지 않은 전용 프로젝트를 준비한다. 저장소 루트 설정은 기본값으로 둔다. GitHub Actions 저장소 변수에 VERCEL_ORG_ID, VERCEL_PROJECT_ID, API_DOMAIN(아래 앱 EC2 DNS와 동일)을 등록하고 VERCEL_TOKEN은 Actions secret으로만 등록한다. 도메인은 소유권과 HTTPS 연결을 확인한 뒤 등록한다. DNS를 해제하기 전에는 Vercel API 프록시도 중지하거나 통제하는 주소로 변경한다.

main 대상 PR 병합 후 이미지 게시가 성공하면 같은 커밋의 frontend를 검사하고 빌드한다. VERCEL_PROJECT_ID 또는 API_DOMAIN이 없으면 프론트 배포만 건너뛴다. vercel.mjs가 dist를 Build Output API v3 형식으로 복사한다. /api/ 요청은 HTTPS로 Caddy에 전달하고 Vue 직접 경로는 index.html을 반환한다. EC2에는 웹 이미지를 배포하지 않는다. Vercel 배포는 EC2 배포 성공 후 진행한다. 이전 프론트와 새 API의 호환성을 먼저 확인한다. 최초 배포에서는 API 준비 후 변수를 등록하고 다음 main PR을 병합한다. 롤백은 Vercel에서 호환되는 이전 운영 배포로 복원한다.

## 1. 주소와 비밀값

앱 EC2의 현재 공인 IPv4에 직접 연결되는 DNS 이름을 하나 준비한다. 시연은 무료 DuckDNS 하위 도메인으로 가능하다. 예시 주소는 실제 등록한 이름으로 교체한다. 80과 443은 앱에만 열고 AI 8000은 앱 보안 그룹에서만 허용한다. AI는 EC2의 사설 IP에 바인딩하므로 보안 그룹도 반드시 확인한다. RDS 3306은 앱에서만 허용한다.

각 호스트의 /etc/sunnytech 아래에 root 전용 0600 파일을 만든다. 한 줄에 KEY=value 형식으로 입력하고 특수문자가 있는 값은 작은따옴표로 감싼다. 비밀값이 출력되는 compose config 전체 출력은 공유하지 않는다.

- 양쪽 모두 AI_PRIVATE_IP(실제 AI 사설 IPv4), AI_SERVICE_TOKEN(동일한 난수)
- ai.env에는 추가로 AI_DIGEST
- app.env에는 추가로 API_DOMAIN(앱 EC2 DNS), WEB_DOMAIN(Vercel 운영 DNS, 두 이름 모두 스킴과 경로 제외), API_DIGEST, RDS_HOST(RDS 엔드포인트 이름), DB_USER, DB_PASSWORD, FLYWAY_USER, FLYWAY_PASSWORD

digest 값은 sha256: 접두사와 64자리 해시다. 운영 DB sunnytech에 런타임과 마이그레이션 계정을 분리해 미리 생성한다. 마스터 암호는 주입하지 않는다.

## 2. 서버 간 TLS

AI 호스트에서 처음 한 번만 실행한다. IP는 실제 값으로 바꾼다.

~~~sh
ip=10.42.2.10
install -d -m 750 -o root -g 10001 /etc/sunnytech/ai-tls
(
  cd /etc/sunnytech/ai-tls || exit 1
  umask 077
  test ! -e ai.key || exit 1
  openssl req -x509 -newkey rsa:2048 -nodes -days 90 -subj "/CN=$ip" \
    -addext "subjectAltName=IP:$ip,IP:127.0.0.1" -addext "basicConstraints=critical,CA:FALSE" \
    -keyout ai.key -out ai.crt || exit 1
  chown 10001 ai.key ai.crt
  openssl x509 -in ai.crt -noout -fingerprint -sha256 -enddate
)
~~~

앱으로 공개 ai.crt만 전달하고 양쪽 SHA256 지문을 비교한다. 앱의 Java 17 keytool로 [배치용 RDS 인증서 저장소](../IMAGES.md)를 복사해 AI 인증서를 추가한다. 원본 rds.p12에는 AWS의 시드니 RDS CA 인증서만 있어야 한다. 아래 changeit은 공개 인증서 전용 복사본의 암호다.

~~~sh
keytool -importkeystore -srckeystore /etc/sunnytech/rds.p12 -srcstoretype PKCS12 \
  -destkeystore /etc/sunnytech/truststore -deststoretype PKCS12 -deststorepass changeit
keytool -importcert -alias sunnytech-ai -file ai.crt -keystore /etc/sunnytech/truststore -storepass changeit
chmod 644 /etc/sunnytech/truststore
~~~

AI 인증서는 90일 만료 전 또는 사설 IP 변경 시 교체한다. 새 인증서를 다른 별칭으로 먼저 추가하고 API를 재생성한 뒤 AI를 교체한다. 검증 후 이전 인증서를 제거하고 API를 다시 생성한다.

## 3. 실행과 확인

AI에서 먼저 host=ai, 앱에서 host=app을 설정한다.

~~~sh
dc() { docker compose --env-file "/etc/sunnytech/$host.env" -f "$host.yaml" "$@"; }
dc config --quiet && dc pull && dc up -d --wait --wait-timeout 240
dc ps
~~~

Caddy가 HTTP를 HTTPS로 전환하고 공개 인증서를 발급·갱신한다. 인증서 볼륨을 보존한다. 앱 중지 전 DNS 레코드를 해제하고 재시작 후 새 IP로 갱신한다. 중지 중에는 갱신이 실행되지 않는다.

1. Vercel 운영 주소에서 HTTP가 HTTPS로 이동하는지, 인증서와 발전소 화면 새로고침, /api/v1/plants 응답을 확인한다. 목록이 비었다면 게시 데이터를 준비해 상세 화면까지 재검증한다.
2. 테스트 계정으로 CSRF 누락 로그인 403, 정상 로그인 성공, JSESSIONID의 Secure·HttpOnly·SameSite=Lax, 로그아웃 후 보호 API 401을 확인한다.
3. AI 검색을 실행하고 AI 호스트 로그에서 실제 호출을 대조한다. 시연 환경에서 AI 호스트의 dc stop ai 후 일반 발전소 조회가 계속 성공하는지 확인하고 dc up -d --wait로 복원한다.
4. Flyway 이력과 메모리 사용량을 확인한 뒤 배치 타이머는 별도 절차로 시작한다.

## 4. 수동 롤백

변경 전 세 이미지 digest와 배포 설정 버전, DB 백업을 확보한다. 배치 타이머를 중지하고 실행 중인 작업이 끝날 때까지 기다린다. 이전 코드가 현재 스키마와 호환되는지 확인한다. 비호환이면 배포를 멈추고 복구 계획을 검토한다. 호환되면 이전 설정과 세 digest를 복원하고 AI, 앱 순으로 3단계를 재실행한 뒤 배치를 재개한다. 이미지 교체로 DB 마이그레이션이 되돌아가지는 않는다.
