# SunnyTech 이미지 게시

#100의 Compose 구성을 먼저 병합한다. EC2가 ARM64인 경우에만 이 이미지를 배포한다.

1. main 병합 전에 조직의 GHCR 패키지 생성 권한과 web, api, ai 패키지의 공개 범위 및 저장소 접근 권한을 확인한다.
2. main 대상 PR이 병합되면 Publish SunnyTech images가 병합 결과 커밋을 체크아웃한다. PR 생성·수정, 병합 없이 닫기, dev 병합, 직접 push, 수동 호출로는 빌드하거나 게시하지 않는다.
3. ARM64에서 Compose 빌드와 통합 검사를 한 번 실행하고 리소스 사용량을 기록한다. 검사에 성공하면 실행 중인 컨테이너의 이미지 ID를 그대로 사용해 전체 커밋 SHA 태그로 web, api, ai를 GHCR에 게시한다. MySQL은 검사 전용이다.
4. 세 건의 push가 모두 성공한 실행에서만 작업 요약에 있는 digest 세 개를 한 세트로 채택한다. 하나라도 실패하면 부분 게시된 태그를 배포하지 않는다. 동일 SHA를 다시 빌드해도 의존성에 따라 digest가 달라질 수 있다.
5. 서버에서는 패키지 읽기 전용 권한으로 ghcr.io에 인증한 뒤 요약의 전체 참조(예: ghcr.io/sunnytech-kr/sunnytech/api@sha256:…)로 pull한다. 롤백 시 이전 성공 실행의 세 참조와 DB 호환성을 확인한다. 이 워크플로는 EC2에 접속하지 않는다.

코드, Dockerfile, Compose 설정은 Git에서 관리한다. 이미지 안에 런타임 암호나 API 키를 넣지 않는다. 실행 시 서버에서 별도로 주입한다.
