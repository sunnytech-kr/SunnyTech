# 패스키 로그인

회원은 비밀번호 로그인 후 계정 탭에서 현재 비밀번호를 확인하고 패스키를 등록하거나 폐기한다. 등록과 로그인은 사용자 확인이 필수다. 사용자 확인 방식은 기기와 인증기가 결정한다. 서비스는 생체 원본과 개인키를 수집하지 않는다. 서버에서 폐기해도 비밀번호 관리자에 저장된 항목이 남을 수 있다. 이미 발급된 세션은 별개로 관리한다.

## 로컬 실행

프로젝트 루트에서 별도 Compose 프로젝트를 사용한다. 테스트 계정만 사용하며 기존 앱과 포트가 겹치지 않도록 한다.

```bash
export LOCAL_WEB_PORT=18081
export LOCAL_DB_PASSWORD=$(openssl rand -hex 32)
export LOCAL_ROOT_PASSWORD=$(openssl rand -hex 32)
export LOCAL_AI_TOKEN=$(openssl rand -hex 32)
passkey_compose() {
  docker compose -p sunnytech-passkey -f infra/local/compose.yaml -f infra/local/passkeys.yaml "$@"
}
passkey_compose up --build -d --wait
```

1. WebAuthn JSON 변환을 지원하는 최신 브라우저에서 http://localhost:18081 을 연다. IP 주소로 열면 RP ID가 일치하지 않는다.
2. 테스트 회원가입 후 비밀번호로 로그인한다. 계정에서 패스키를 등록하고 목록에서 이름을 확인한다.
3. 로그아웃 후 패스키로 로그인한다. 최초 등록한 계정 및 최근 사용 일시를 확인한다.
4. 등록을 취소하거나 비밀번호 확인에 실패해도 기존 세션을 유지해야 한다.
5. 삭제 후 기존 패스키로 다시 로그인할 수 없는지 확인하고 비밀번호로 로그인한다.

같은 셸에서 `passkey_compose down`으로 종료한다. 기존 DB 볼륨을 재사용할 때는 처음 사용한 비밀번호를 유지한다. 로컬 전용 Redis에는 호스트 포트를 열지 않는다.

## 인증 및 저장

- MySQL V15의 passkey_user는 회원마다 32바이트 임의 핸들을 유지한다. member_passkey는 하나의 회원에 여러 공개키와 인증기 카운터, 백업 상태, 이름, 등록·사용·폐기 시각을 기록한다.
- 로그인 요청과 등록 요청을 세션과 용도로 구분한다. 등록 요청은 회원 ID에도 연결한다. Redis 6.2 이상에서 SET NX EX 120으로 저장하고 GETDEL로 한 번만 소진한다. 실패·취소·만료 시 새 요청으로 시작한다.
- RP ID와 허용 origin을 고정하고, 검증 성공 시 비밀번호 로그인과 동일한 세션 ID 교체 및 CSRF 갱신을 사용한다. 모든 변경 요청은 X-CSRF-TOKEN 헤더가 필요하다.
- 비밀번호 재확인은 기존 로그인 실패 제한을 공유한다. 패스키 로그인은 요청과 검증 각각 IP별 5분에 60회로 제한한다. 제한은 API 프로세스 단위다.
- Redis의 인증 요청에는 이메일이 포함될 수 있다. 전용 비공개 Redis, 전송 암호화, 키 접두사 sunnytech:passkey:v1: 범위의 접근 제어를 사용한다. 인증 요청·응답 본문, Redis 연결 문자열, 세션 및 CSRF 값은 로그에 기록하지 않는다.

## 운영 적용 조건

기본값은 비활성이다. 다음 값은 배포 환경에 따로 설정하고 실제 인증기를 검증한 뒤 사용자 화면에 노출한다.

| 설정 | 위치 | 값 |
| --- | --- | --- |
| SUNNYTECH_PASSKEYS_ORIGIN | API | 사용자가 여는 고정 HTTPS origin. 경로와 마지막 슬래시 제외 |
| SUNNYTECH_PASSKEYS_RP_ID | API | 위 origin의 호스트명. 스킴과 포트 제외 |
| SUNNYTECH_PASSKEYS_REDIS_URL | API | 전용 Redis의 rediss 연결 문자열. 비밀 저장소에서 주입 |
| VITE_PASSKEYS_ENABLED | Vue 빌드 | true |

Vercel의 /api 프록시를 사용할 때 사용자가 접속하는 프론트엔드 호스트를 기준으로 한다. 운영 도메인을 변경하면 기존 패스키 이용에 영향을 준다. 임시 미리보기 도메인은 운영 RP에 추가하지 않는다. API 서버가 여러 대라면 후속 요청이 같은 서버 세션을 사용하도록 구성한다. Redis에 저장하는 인증 요청만으로 HttpSession이 공유되지는 않는다.

설정 장애 시 비밀번호 로그인을 사용할 수 있다. 화면 노출 중단은 Vue 플래그를 해제하고 다시 빌드한다. API 차단은 RP ID와 origin 설정을 비우고 API를 재시작한다. V15 테이블은 유지한다. 거래 추가 인증과 위험도 평가는 이 변경에 포함하지 않는다.
