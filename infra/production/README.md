# 시드니 시연 서버 배포 준비 (#103)

[운영 Prometheus·Grafana 설치와 별도 로컬 미리보기](MONITORING.md)

두 ARM64 호스트에 Docker와 Compose v2를 설치하고 [이미지 게시 절차](../IMAGES.md)의 동일한 main 실행에서 성공한 세 digest를 확보한다. SSM에서 root로 작업한다. GHCR 읽기 권한을 준비하고 각 호스트의 같은 버전 infra/production 디렉터리에서 실행한다. 이 구성은 AWS 리소스를 생성하지 않는다.

## Vue 배포

Vercel 프로젝트를 sunnytech-kr/SunnyTech에 연결하고 Production Branch를 main으로 지정한다. Root Directory는 frontend, Framework Preset은 Vite, Install Command는 npm ci, Build Command는 npm run build, Output Directory는 dist로 설정한다. GitHub Actions는 프론트 검증과 ARM 이미지 게시를 맡고 프론트 배포는 Vercel Git 연동에서만 실행한다. main 병합 전에 API 호환성을 확인한다.

Production의 API_DOMAIN에 앱 EC2의 Caddy DNS 이름만 입력한다. 스킴, 포트, 경로는 제외한다. Preview에는 별도 테스트 서버가 있을 때만 해당 DNS를 지정한다. 지정하지 않으면 미리보기에서 API 요청은 503을 반환한다. 운영 도메인을 미리보기와 공유하지 않는다. 도메인 해제 전 프록시도 중지하거나 관리 중인 주소로 변경한다.

frontend/vercel.ts가 /api/ 요청을 HTTPS로 전달하고 Vue 직접 경로는 index.html로 연결한다. /admin 새로고침, /api/v1/plants 응답 및 존재하지 않는 /assets/ 경로의 404를 확인한다. 기존 GitHub Actions의 VERCEL_TOKEN, VERCEL_ORG_ID, VERCEL_PROJECT_ID는 전환 완료 후 다른 사용처가 없으면 정리한다. 롤백은 Vercel에서 호환되는 이전 운영 배포로 복원한다.

## 1. 주소와 비밀값

앱 EC2의 현재 공인 IPv4에 직접 연결되는 DNS 이름을 하나 준비한다. 시연은 무료 DuckDNS 하위 도메인으로 가능하다. 예시 주소는 실제 등록한 이름으로 교체한다. 80과 443은 앱에만 열고 AI 8000은 앱 보안 그룹에서만 허용한다. AI는 EC2의 사설 IP에 바인딩하므로 보안 그룹도 반드시 확인한다. RDS 3306은 앱에서만 허용한다.

각 호스트의 /etc/sunnytech 아래에 root 전용 0600 파일을 만든다. 한 줄에 KEY=value 형식으로 입력하고 특수문자가 있는 값은 작은따옴표로 감싼다. 비밀값이 출력되는 compose config 전체 출력은 공유하지 않는다.

- 양쪽 모두 AI_PRIVATE_IP(실제 AI 사설 IPv4), AI_SERVICE_TOKEN(동일한 난수)
- ai.env에는 추가로 AI_DIGEST
- app.env에는 추가로 API_DOMAIN(앱 EC2 DNS), WEB_DOMAIN(Vercel 운영 DNS, 두 이름 모두 스킴과 경로 제외), API_DIGEST, RDS_HOST(RDS 엔드포인트 이름), DB_USER, DB_PASSWORD, FLYWAY_USER, FLYWAY_PASSWORD

digest 값은 sha256: 접두사와 64자리 해시다. 운영 DB sunnytech에 런타임과 마이그레이션 계정을 분리해 미리 생성한다. 마스터 암호는 주입하지 않는다.

### 선택 기능 · 발전소 분석 리포트

SSAFY GMS는 AI 호스트의 `/etc/sunnytech/ai.env`에만 `GMS_KEY`를 설정한다. 기본 모델은 `gpt-4.1`이며 교육 계정에서 지원하는 모델이 다르면 `GMS_MODEL`을 지정한다. GMS 키가 있으면 고정된 GMS 주소로만 호출한다. 키는 Git, 채팅, 명령행 인수에 넣지 않는다.

이미 설치된 호스트의 Compose 파일에도 저장소의 `ai.yaml`과 동일하게 AI 서비스의 `environment`에 `GMS_KEY`, `GMS_MODEL` 전달 설정이 있어야 한다. 이미지 digest만 바꾸면 기존 Compose 파일은 갱신되지 않는다.

다른 제공자를 사용하려면 `GMS_KEY`를 제거하고 아래 세 항목을 AI 호스트에 설정한다.

- `AI_CHAT_COMPLETIONS_URL`에 신뢰하는 제공자의 HTTPS Chat Completions 전체 주소를 설정한다.
- `AI_CHAT_MODEL`에 JSON 객체 출력을 지원하는 모델 이름을 설정한다.
- `AI_CHAT_API_KEY`에 해당 제공자의 전용 키를 설정한다. Spring과 통신하는 `AI_SERVICE_TOKEN`과 구분한다.

연간 발전량·매출·운영비·배당 가능 소득 추정치와 할인율·REC 가중치가 제공자에게 전송되며 호출 비용이 발생할 수 있다. 설정 후 3절에 따라 AI 컨테이너를 재생성한다. 새 AI 이미지를 먼저 적용하고 앱과 화면을 갱신한다.

예측 자료가 있는 발전소의 상세 화면에서 `GET /api/v1/plants/{plantId}/analysis?horizonMonths=12&units=1` 응답이 `COMPLETED`이고 화면의 AI 발전소 분석 리포트가 `explanation`과 일치하는지 확인한다. 헬스 체크만으로는 모델 호출 성공을 확인할 수 없다. 설정을 제거하고 재생성하면 `FALLBACK`과 기본 설명으로 돌아간다.

### 발전소 대표 사진

인프라 담당자가 준비한 비공개 버킷 이름과 리전을 앱 서버의 `app.env`에 각각 `PLANT_PHOTO_S3_BUCKET`, `PLANT_PHOTO_S3_REGION`으로 지정한다. API 컨테이너의 AWS SDK 기본 자격 증명 체인에서 사용할 수 있는 역할에 해당 버킷의 `plant-photos/*` 객체에 대한 `s3:PutObject`, `s3:GetObject`, `s3:DeleteObject` 권한을 부여한다. 앱에서 S3로 HTTPS 연결이 가능해야 한다. 웹 클라이언트는 API를 통해 사진을 읽는다.

설정 없이도 API가 기동하지만 사진 저장이나 기존 S3 객체 조회가 필요한 요청은 503을 반환한다. DB에는 객체의 HTTPS URL이 저장되므로 버킷이나 리전을 바꿀 때는 기존 객체와 URL을 함께 이관한다.

S3 클라이언트는 API 이미지에 포함된 `$JAVA_HOME/lib/security/cacerts`로 공개 인증서를 검증한다. RDS와 AI는 기존 `/app/truststore`를 계속 사용한다. 기존 서버는 아래 3절의 절차로 API 이미지를 갱신하면 된다. S3 인증서를 RDS 전용 파일이나 앱의 신뢰 저장소에 추가할 필요가 없다.

배포 후 관리자로 테스트용 미발행 발전소에 사진을 저장하고(204), 새로고침 후 사진 조회(200, `image/jpeg`)와 발전소 목록 및 AI 분석을 함께 확인한다. 사진 요청이 503이면 API 이미지의 기본 인증서 파일을 컨테이너 사용자로 읽을 수 있는지, 버킷 이름·리전·역할 및 HTTPS 연결이 정상인지 확인한다.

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

### 모의 기준가 자동 갱신

운영 API 한 대에서만 `SUNNYTECH_VALUATION_ENABLED=true`를 설정한다. 기본값은 꺼짐이다.
시작 시점과 한국 시간 5분마다 발행된 거래 활성 상품 중 가격이 만료됐거나 만료까지 1시간 이하인 상품을 순차 평가한다.
관리자 DCF 평가와 한국 날짜별 성공 결과를 공유한다. 실패한 상품은 기존 가격과 만료 시각을 유지하고 다음 주기에 재시도한다.
서버 중지, 입력 누락 또는 장시간 장애로 만료되면 갱신 성공 전까지 거래할 수 없다.
적용 후 상품 상세 API의 priceVersion, validUntilAt, buyable, redeemable을 확인한다.
자동 갱신을 중단하려면 위 설정을 false로 변경하고 API 컨테이너를 재생성한다.

#### 앱 EC2의 사진 접근 권한

- 전용 비공개 버킷 이름은 `sunnytech-plant-photos-<계정 ID>-ap-southeast-2`이다. 버킷 수명주기는 Terraform 네트워크 상태와 별도로 관리한다.
- 새 호스트는 IMDSv2 필수, IPv6 메타데이터 비활성, 홉 제한 1로 시작한다. 앱·Caddy·Filebeat가 모두 Docker 브리지 모드에서 실행 중일 때 앱 호스트에서 `sudo bash infra/production/imds/install.sh`를 실행한다. 호스트 네트워크, 특권 컨테이너 또는 Docker 소켓 접근을 허용하지 않는다. 이 필터는 호스트 프로세스를 격리하지 않는다.
- Docker 기동 전 IMDS 전달을 차단한다. systemd 타이머가 10초마다 API 이름·이미지·Compose 레이블로 호스트측 veth를 확인한다. 재생성 직후 첫 동기화 전에는 API에서도 IMDS를 사용할 수 없다. Caddy나 Filebeat가 메타데이터에 접근할 수 있다면 홉 제한을 높이지 않는다.
- 설치 결과는 API 401(토큰 없이 도달), 나머지 000(연결 차단)과 iptables DROP 카운터로 확인한다. 이후 앱 호스트에 한해 Terraform 변수 `TF_VAR_photo_imds_guard_verified=true`를 지정한다. 기본값 false는 홉 제한 1이다. 기존 운영 역할 정책은 네트워크 상태에 최초 반영 전에 `terraform import 'aws_iam_role_policy.plant_photos[0]' 'sunnytech-app-ec2:SunnyTechPlantPhotos'`로 가져온 뒤 plan을 검토한다. 운영 계획에도 변수를 유지한다.
- 호스트 교체 또는 방화벽 제거 전에는 기존 호스트에서 먼저 홉 제한을 1로 복원하고 변수를 false로 전환한다. 교체 호스트에 방화벽 설치와 차단 검증을 반복한다.
- 실제 업로드 검증은 사진 기능 배포 후 관리자 화면에서 테스트 상품의 JPEG를 저장하고 POST 204, GET 200 및 이미지 표시를 확인한다.
