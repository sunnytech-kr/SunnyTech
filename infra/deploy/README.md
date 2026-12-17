# main 병합 후 EC2 자동 배포

main에 들어온 커밋이 실제 병합된 PR의 결과인지 확인한다. ARM64 통합 테스트와 GHCR 게시를 마치면 해당 실행이 기록한 digest로 AI, 앱과 배치, Vercel 순서로 배포한다. 이전 SHA의 재실행은 현재 main 검사를 통과하지 못한다. 중지한 AI 서버는 시작하지 않는다. AI를 켠 후 현재 main의 Publish SunnyTech images 실행에서 Re-run all jobs를 선택한다.

## 최초 설정 및 배포 스크립트 변경

시드니의 두 서버 ID와 인스턴스 역할은 setup.sh에 지정한다. 두 서버에 SSM Agent, AWS CLI, Docker Compose v2, flock, /opt/sunnytech/production 아래의 기존 Compose 파일, /etc/sunnytech 환경 파일과 인증서가 필요하다. 앱 서버에는 기존 sunnytech-batch.service와 timer, check-tls.sh 및 rds.p12가 필요하다. 서비스의 정산 활성화 여부는 그대로 유지한다.

운영 관리자 계정에서 AWS_PROFILE=sunnytech-prod bash infra/deploy/setup.sh 를 실행한다. CloudFormation이 OIDC 공급자(없을 때), main 전용 IAM 역할, 임시 토큰 읽기 정책과 두 SSM 문서를 관리한다. host.sh와 stack.py를 바꿀 때도 스택을 갱신한다. main 병합 권한과 워크플로 변경 권한은 운영 배포 권한으로 관리한다.

GITHUB_TOKEN은 EC2 배포 작업에 한정된 읽기 토큰이다. Parameter Store SecureString /sunnytech/release/ghcr에 잠시 저장하고 종료 시 삭제한다. 실행 강제 중단 시 잔여 파라미터를 확인한다. 서버는 /run 임시 디렉터리에서 별도로 Docker 로그인한다. 신뢰 가능한 릴리스만 병합한다.

## 실패 대응

Actions 로그에 기록된 명령 ID로 SSM Run Command에서 결과를 확인한다. 기존 배치가 끝나지 않거나 입력 검증에 실패하면 교체하지 않는다. 기존 타이머가 켜져 있었으면 재개한다. 배치 이미지 변경은 다음 타이머 실행에 적용하며 실제 데이터 수집이나 정산을 별도로 트리거하지 않는다.

헬스체크 실패 시 해당 호스트의 기존 환경 파일과 이미지를 복원한다. 앞서 성공한 다른 호스트와 DB 마이그레이션은 되돌리지 않는다. ROLLBACK FAILED가 보이면 타이머와 이전 이미지, DB 호환성을 먼저 확인한다. API 단일 컨테이너 교체 중 짧은 중단이 가능하다. 호스트 설정과 디스크 여유 공간은 별도 관리한다.

로컬 테스트는 bash infra/deploy/test.sh 로 실행한다.
