# 로컬 운영 빌드 검증

Docker Desktop 또는 Docker Engine과 Compose v2, Bash, OpenSSL, Python 3가 필요하다.
저장소 루트에서 실행한다.

```sh
./scripts/local-release.sh check
./scripts/local-release.sh up
```

첫 실행은 DB 암호와 내부 AI 인증값을 생성해 이 디렉터리의 .env에 저장한다.
SSAFY GMS를 쓰려면 이 파일에 `GMS_KEY`를 추가한다. [운영 가이드의 리포트 설정](../production/README.md#선택-기능--발전소-분석-리포트)과 같은 형식이며 미설정 시 기본 설명이 표시된다.
이 파일은 Git과 Docker 빌드에서 제외한다. 데이터 볼륨을 재사용하려면 파일도 유지한다.
공개 포트는 기본 http://127.0.0.1:18080 하나다. 충돌 시 LOCAL_WEB_PORT=18090 ./scripts/local-release.sh up 으로 바꿀 수 있다.

- Nginx에서 Vue 정적 빌드를 제공하고 /api/ 요청을 Spring Boot로 전달한다.
- MySQL 8.4와 FastAPI의 상태를 확인한 뒤 Spring Boot가 Flyway를 적용한다.
- 새 프로젝트의 전용 볼륨을 사용한다. 개발용 3307 DB와 데이터가 공유되지 않는다. 최초 상품 0건은 정상이다.
- Flyway 완료 후 대기 중인 작업이 없으면 batch를 한 번 실행한다. 정상 종료한 컨테이너는 이미지 검증을 위해 남긴다. 기존 볼륨에 대기 작업이 있으면 검사를 중단한다.
- 준비되면 홈과 직접 접속 경로, 상품 목록, 비로그인 관리자 접근 차단, CSRF, AI 검색을 확인한다. 회원·발전소·거래를 생성하지 않는다.
- 로컬 HTTP 전용이다. 상시 배치 스케줄, 원천 수집 키, 외부 공개와 TLS는 포함하지 않는다.

```sh
./scripts/local-release.sh status
./scripts/local-release.sh logs
./scripts/local-release.sh down
```

down은 컨테이너와 네트워크만 정리한다. DB 볼륨은 유지한다.

## 한 번에 검증하기

저장소 루트에서 `./scripts/local-release.sh verify`를 실행한다. 같은 Compose 프로젝트에 컨테이너가 남아 있으면 중단한다. 새로 시작한 컨테이너는 검사 후 성공 여부와 관계없이 정리하고 전용 데이터 볼륨은 보존한다.

- Flyway 성공 건수를 저장소의 버전 마이그레이션 수와 비교한다.
- 토큰 없는 로그인 요청에서 403과 INVALID_CSRF_TOKEN을 확인한다. AI 검색은 CSRF 검증 예외이므로 별도로 검색 조건을 검사한다.
- 실행을 유지하려면 `up` 이후 `./scripts/local-release.sh stats`로 네 서비스의 CPU와 메모리를 확인한다. 통합 검사 직후의 단일 표본이며 부하 테스트나 최대 사용량 측정 결과로 해석하지 않는다.

자동 Docker 빌드와 통합 검사는 main 대상 PR이 병합된 후 이미지 게시 워크플로에서 한 번 실행한다. 개발 중에는 위 verify 명령으로 직접 확인할 수 있다.
