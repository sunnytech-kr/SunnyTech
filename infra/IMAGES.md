# SunnyTech 이미지 게시

#100의 Compose 구성을 먼저 병합한다. EC2가 ARM64인 경우에만 이 이미지를 배포한다.

1. main 병합 전에 조직의 GHCR 패키지 생성 권한과 api, ai, batch 패키지의 공개 범위 및 저장소 접근 권한을 확인한다.
2. main 대상 PR이 병합되면 Publish SunnyTech images가 병합 결과 커밋을 체크아웃한다. PR 생성·수정, 병합 없이 닫기, dev 병합, 직접 push, 수동 호출로는 빌드하거나 게시하지 않는다.
3. ARM64에서 Compose 빌드와 통합 검사를 한 번 실행하고 리소스 사용량을 기록한다. 검사에 성공하면 검증한 컨테이너의 이미지 ID를 그대로 사용해 전체 커밋 SHA 태그로 api, ai, batch를 GHCR에 게시한다. web과 MySQL은 검사 전용이다. Flyway 완료 후 빈 큐에서 batch의 수집 및 정산 작업자를 한 번 실행한다. 종료 코드 0인 batch 컨테이너를 유지해 게시 단계에서 이미지 ID를 확인한다.
4. 세 건의 push가 모두 성공한 실행에서만 작업 요약에 있는 digest 세 개를 한 세트로 채택한다. 하나라도 실패하면 부분 게시된 태그를 배포하지 않는다. 동일 SHA를 다시 빌드해도 의존성에 따라 digest가 달라질 수 있다.
5. 서버에서는 패키지 읽기 전용 권한으로 ghcr.io에 인증한 뒤 요약의 전체 참조(예: ghcr.io/sunnytech-kr/sunnytech/api@sha256:…)로 pull한다. 롤백 시 이전 성공 실행의 세 참조와 DB 호환성을 확인한다. 이후 [EC2 자동 배포](deploy/README.md)가 성공하면 Vercel을 갱신한다.

코드, Dockerfile, Compose 설정은 Git에서 관리한다. 이미지 안에 런타임 암호나 API 키를 넣지 않는다. 실행 시 서버에서 별도로 주입한다.

## 앱 서버에서 수집·정산 실행 (#103)

운영 배포 시 앱 EC2 한 대에서만 아래 절차를 진행한다. 이미지 게시만으로 타이머가 설치되지는 않는다.

1. 같은 릴리스의 API가 Flyway를 완료한 뒤 batch 이미지를 digest로 pull한다. root 전용 /etc/sunnytech/batch-image.env에 BATCH_IMAGE=ghcr.io/sunnytech-kr/sunnytech/batch@sha256:<검증한 digest> 한 줄을 둔다. 태그 대신 전체 digest를 사용한다.
2. /etc/sunnytech/batch.env는 root 소유 0600으로 두고 SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD와 [원천 설정](../backend/batch/IMPORTS.md)을 넣는다. 런타임 전용 DB 계정과 RDS DNS를 사용하고 JDBC URL에 sslMode=VERIFY_IDENTITY와 connectionTimeZone=Asia/Seoul을 지정한다. 공개 RDS CA만 담은 PKCS12 파일 /etc/sunnytech/rds.p12를 UID 10001이 읽을 수 있게 준비하고 JDBC URL에 trustCertificateKeyStoreUrl=file:/app/rds.p12 및 trustCertificateKeyStoreType=PKCS12를 추가한다. 보호된 저장소는 trustCertificateKeyStorePassword를 실행 시 공급한다. 원천 HTTPS 통신에는 JVM 기본 신뢰 저장소를 유지한다. /srv/sunnytech/imports 디렉터리는 파일 수집을 쓰지 않아도 준비한다.
3. 앱의 JAVA_TOOL_OPTIONS를 배치에 복사하면 외부 API의 인증서 검증이 실패할 수 있다. 기존 배포가 /app/truststore를 사용한다면 먼저 위의 RDS 전용 파일과 JDBC 경로로 함께 전환한다. 다음은 암호를 제외한 설정 예시다. Docker env 파일에는 따옴표 없이 한 줄로 넣는다.

```dotenv
SPRING_DATASOURCE_URL=jdbc:mysql://RDS_HOST:3306/sunnytech?connectionTimeZone=Asia/Seoul&sslMode=VERIFY_IDENTITY&trustCertificateKeyStoreUrl=file:/app/rds.p12&trustCertificateKeyStoreType=PKCS12
```

4. 아래 명령은 대기 중인 실제 요청을 처리한다. 대상 DB와 작업 목록을 먼저 확인한다.

```sh
sudo install -m 0644 infra/batch/check-tls.sh /etc/sunnytech/check-tls.sh
sudo sh /etc/sunnytech/check-tls.sh || exit 1
sudo install -m 0644 infra/batch/sunnytech-batch.{service,timer} /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now sunnytech-batch.timer
systemctl list-timers sunnytech-batch.timer
sudo journalctl -u sunnytech-batch.service -n 30
```

활성화 1분 뒤 첫 실행, 이전 실행 종료 5분 뒤 다음 실행이다. 한 컨테이너에서 두 큐를 처리하며 새 수집·정산 요청을 만들지 않는다. 프로세스 종료 코드와 별도로 관리자 API에서 각 작업 결과를 확인한다. 1 GiB 서버의 메모리와 실제 처리 시간은 데이터 적재 시 확인한다. 중단 및 롤백은 타이머를 먼저 disable --now 하고 실행 중인 서비스가 끝난 뒤 이전 호환 digest로 교체한다. 처리 중 강제 종료된 정산은 실행 이력과 지급 상태를 확인한 뒤 복구한다.

## 매일 원장 대사

운영 API 한 대에만 SUNNYTECH_RECONCILIATION_ENABLED=true를 주입한다. 기본값은 비활성이다. 매일 03:00 Asia/Seoul에 전체 원장을 읽어 PASS, FAIL 또는 ERROR를 기록한다. 서버 중지로 놓친 실행은 자동 보충되지 않는다. 누락이나 실패 시 관리자 GET /api/v1/admin/reconciliation으로 다시 확인한다.

프론트는 [Vercel 배포 설정](production/README.md)을 따른다.
