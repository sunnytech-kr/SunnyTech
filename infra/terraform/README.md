# SunnyTech 시드니 네트워크

대상 프로젝트의 지정 리전인 시드니(ap-southeast-2)를 사용한다. 루트 디렉터리는 #98 계정 확인 전용이며 network는 #101 네트워크 계획용이다. 두 디렉터리는 각각 별도 상태와 잠금 파일을 사용한다.

## 네트워크 원격 상태 (#108)

시드니 CloudShell의 원본 디렉터리에서 S3로 한 번 이전했다. 새 체크아웃은 아래 계획 스크립트로 연결한다. **새 체크아웃에서 apply 또는 init -migrate-state를 실행하지 않는다.** 이전 전 로컬 상태, 저장한 계획, 예전 브랜치로 배포하지 않는다. 이전 후 lineage가 바뀌고 serial이 25에서 1로 시작했다. 관리 리소스 24개와 출력은 동일하다.

- 네트워크와 별도로 만든 시드니 버킷 이름은 plan-network.sh에서 확인한다. 기본 작업 공간의 network/terraform.tfstate를 사용한다. 공개 접근 차단 4개, ACL 비활성화, SSE-S3, 버전 관리가 켜져 있다.
- 팀 역할에는 버킷 ListBucket과 상태 키 GetObject, PutObject만 부여한다. network/terraform.tfstate.tflock에만 GetObject, PutObject, DeleteObject가 필요하다. 백업 읽기와 버전 복구는 별도 관리 권한으로 제한한다. 장기 키와 상태 파일은 커밋하지 않는다.
- 저장된 이전 버전과 잠금 파일 버전도 저장 용량에 포함된다. S3 Standard 저장량과 요청 건수를 월별로 확인한다. 별도 잠금 테이블은 사용하지 않는다.

### 복구

1. 모든 실행을 중단하고 계정, 리전, 키, 실행 중인 잠금 소유자를 확인한다. 잠금을 우회하지 않는다.
2. S3 콘솔에서 버전 표시를 켜고 현재 버전 ID를 기록한다. 복구할 버전의 lineage와 serial, VPC ID, 리소스 목록을 검토한다. 이전 직전 백업 backups/network-before-108.tfstate는 계보가 다르므로 직접 덮어쓰지 않는다.
3. 복구 담당자가 확인한 정상 버전을 같은 키로 복사해 새 최신 버전을 만든다. 삭제로 되돌리지 않는다. 복구 후 새 폴더에서 아래 계획을 검증한다. 실제 AWS와 차이가 있으면 적용을 중단하고 이후 변경 내역과 대조한다.

## 실행

저장소 루트에서 실행한다. macOS에서는 `brew install hashicorp/tap/terraform`으로 설치하거나 프로젝트에 설치한 .tools/bin/terraform을 사용한다. 두 스크립트 모두 AWS Settings에서 확인한 12자리 프로젝트 계정 ID를 입력받아 STS 결과와 비교한다. 자격 증명이나 인증 코드를 저장소에 넣지 않는다.

```sh
export AWS_PROFILE=sunnytech-4648 AWS_REGION=ap-southeast-2
# 세션 만료 시 같은 프로젝트를 선택하고 인증 코드는 로컬 터미널에만 입력
aws login --remote --profile "$AWS_PROFILE" --region "$AWS_REGION"
bash infra/terraform/check.sh
bash infra/terraform/plan-network.sh
```

첫 스크립트는 변경 0건과 잘못된 계정 차단을 검사한다. 두 번째는 모의 AWS 테스트 후 실제 리전 조회와 네트워크 계획을 실행한다. 기준 계획은 변경 0건이다. 종료 코드 0은 일치, 1은 오류, 2는 변경을 뜻한다. 생성 권한과 실제 연결은 계획만으로 검증되지 않는다. 두 스크립트 모두 apply를 실행하지 않는다. CI는 자격 증명 없이 fmt, validate, 모의 테스트만 실행한다.

## 통신 경로

VPC는 10.42.0.0/16이다. 앱(10.42.1.0/24)과 AI(10.42.2.0/24)는 ap-southeast-2a에 둔다. 영역 장애 시 두 서버가 같이 중단되는 개발용 구성이다.

| 출발 | 목적지 | 허용 TCP 포트 |
| --- | --- | --- |
| 인터넷 | 앱 Nginx | 80, 443 |
| 앱 보안 그룹 | DB 보안 그룹 | 3306 |
| 앱 보안 그룹 | AI 보안 그룹의 사설 주소 | 8000 |
| 두 서버 | 외부 HTTPS API와 이미지 저장소 | 443 |

SSH, MySQL, Spring 포트는 외부에 공개하지 않는다. 앱과 AI 모두 인터넷 게이트웨이 경로가 있는 퍼블릭 서브넷이다. 자동 공인 IP 할당은 끈다. #102에서 두 인스턴스에 각각 공인 IPv4를 명시해야 이 구성으로 인터넷에 접속할 수 있다. AI에는 인터넷 인바운드 규칙을 추가하지 않는다. 공인 IPv4 두 개의 사용료를 예산에 포함하고 NAT 게이트웨이는 만들지 않는다. HTTP 전용 패키지 저장소나 외부 API는 현재 송신 규칙에서 차단되므로 이미지와 설치 스크립트는 HTTPS를 사용한다.

실제 적용 전 기존 네트워크와 CIDR 중복, 시드니 요금, 계정 정책, 상태 파일의 안전한 보관 방법을 확인한다. 적용 후 앱에서 AI 인증 호출, 외부에서 웹 접속, 외부에서 AI·DB 접속 차단을 검증한다.


## EC2 실습 (#102)

1. 시드니 EC2 콘솔에서 sunnytech-app과 sunnytech-ai를 찾는다. 각 인스턴스의 네트워킹 탭에서 서브넷과 사설 IP를 비교한다. 앱은 10.42.1.0/24, AI는 10.42.2.0/24에 있다.
2. 보안 탭에서 앱과 AI의 인바운드 규칙을 비교한다. AI의 TCP 8000 소스가 앱 보안 그룹인지, RDS의 TCP 3306 소스도 앱 보안 그룹인지 확인한다. AI 서버가 DB에 직접 접속할 필요가 없기 때문이다.
3. network/ec2.tf에서 for_each가 두 서버를 만드는 과정을 따라간다. GHCR 이미지가 ARM64라 시드니 Amazon Linux 2023 ARM64 AMI를 고정했다. AMI와 bootstrap.sh 변경은 인스턴스 교체를 유발할 수 있다. 변경 전 plan에서 교체 대상을 확인한다.
4. 실행 중인 서버는 Systems Manager Session Manager로 접속한다. 각 역할에는 AmazonSSMManagedInstanceCore를 연결했다. SSH 키와 22번 포트는 사용하지 않는다. cloud-init status --wait, systemctl is-enabled docker, sudo docker info 순으로 초기화와 자동 시작, 엔진 응답을 확인한다. 첫 부팅에는 패키지 설치 시간이 필요하다.
5. 재부팅 전후 cat /proc/sys/kernel/random/boot_id 값이 달라졌는지 확인한다. 두 서버에서 Docker를 다시 확인한다. 앱 배포 전에는 80, 443, 8000에서 상시 응답하는 서비스가 없다.
6. 실습 종료 시 두 EC2만 중지한다. 종료(terminate)는 루트 볼륨까지 삭제하므로 주의한다. 중지 후에도 gp3 두 개는 월 약 $3.84이고 RDS는 별도로 계속 실행된다. 다시 시작하면 공인 IPv4가 바뀔 수 있다.

## DB 전용 네트워크 (#101)

10.42.3.0/24(ap-southeast-2a)와 10.42.4.0/24(ap-southeast-2b)는 전용 라우팅 테이블을 공유한다. VPC 내부 경로만 사용하며 인터넷 게이트웨이나 NAT로 가는 기본 경로가 없다. DB 보안 그룹은 앱 보안 그룹에서 오는 TCP 3306 연결만 허용한다. AI와 외부에서 직접 연결할 수 없다. 앱 보안 그룹을 부여한 모든 인스턴스에 적용되므로 앱 이외의 서버에는 부여하지 않는다.

## RDS MySQL 8.4 (#107)

network/rds.tf는 위 두 서브넷에 DB Subnet Group을 만들고 앱과 같은 ap-southeast-2a에 Single-AZ 인스턴스 한 대를 둔다. 두 번째 서브넷에 대기 DB는 없다. 로컬 Compose의 MySQL은 통합 검증용으로 유지한다.

### 비용과 적용 전 점검

시드니 온디맨드 730시간 기준 db.t4g.micro $18.25, gp3 20 GiB $2.76, RDS 관리형 관리자 암호 한 개 약 $0.40으로 월 약 $21.41이다. Linux t4g.micro 2대, gp3 각 20 GiB와 공인 IPv4 2개를 가정하면 합계 약 $48.03다. 세금, 전송, 초과 CPU 크레딧, 추가 백업 및 API 요청은 별도다. 생성 전 플랜과 크레딧을 확인하고 예산 승인을 받는다.

#108 이전 검증이 끝난 S3 상태에서만 계획한다. 최초 DB 추가 시 기존 관리 리소스 24개, 생성 3개(DB 인스턴스, 파라미터 그룹, 서브넷 그룹), 변경·삭제 0개를 확인한다. 생성 후 DB가 available이고 파라미터 그룹이 in-sync인지 확인한다. 이후 계획은 변경 0건이어야 한다.

### 앱 연결 및 초기 적재 (#102, #103)

1. 관리자 암호는 RDS가 Secrets Manager에 보관한다. 앱 서브넷에서 별도 마이그레이션 계정과 런타임 계정을 발급한다. 권한은 sunnytech 스키마로 한정하고 런타임에는 필요한 DML만 허용한다. 관리자 암호를 앱에 주입하지 않는다.
2. 앱 JVM 신뢰 저장소에 RDS CA를 등록한다. SPRING_DATASOURCE_URL은 jdbc:mysql://<RDS DNS>:3306/sunnytech?connectionTimeZone=Asia/Seoul&sslMode=VERIFY_IDENTITY 로 지정한다. Flyway 계정은 SPRING_FLYWAY_USER와 SPRING_FLYWAY_PASSWORD로 분리한다. 암호는 실행 시에만 주입한다.
3. V13 포함 배포는 [발전량 사전 집계 배포 절차](../perf/generation-api.md)의 트리거 권한과 마이그레이션 순서를 먼저 확인한다. API 한 대에서 Flyway를 실행하고 flyway_schema_history에서 전체 버전의 성공 및 누락 여부를 확인한다. SHOW SESSION STATUS LIKE 'Ssl_cipher' 결과가 비어 있으면 중단한다. 외부와 AI에서 TCP 3306 연결이 실패하는지 별도로 확인한다.
4. 관리자 수집으로 발전량, 지역별 SMP, 전국 REC를 같은 기간에 적재한다. 원천별 건수와 기간, 중복, 결측을 확인한 뒤 발행한다. 로컬 회원이나 거래 기록은 이관하지 않는다. 검증 계정으로 조회, 매수·매도, 정산 재실행 시 중복 지급 여부를 확인한다.

### 복구와 종료 (#104)

무료 플랜에서 7일 설정이 거부되어 자동 백업을 1일 유지한다. 장애 시 쓰기와 배치를 중단하고 마지막 정상 시점에서 새 식별자로 복원한다. 동일한 비공개 서브넷, 보안 그룹, TLS 설정을 확인하고 스키마, 잔액, 보유량, 원장 및 정산 합계를 대조한다. 복원 시점 이후 누락된 거래를 확인하고 앱 연결 대상과 자격 증명을 전환한다. 전환 후 쓰기가 있다면 양쪽 변경을 조정하기 전까지 원래 DB로 되돌리지 않는다. 복원 인스턴스와 Terraform 상태를 대조한 뒤 다음 변경을 계획한다.

삭제 보호는 종료 승인 후 별도 변경으로 해제한다. 최종 스냅샷 이름 sunnytech-mysql-final이 이미 존재하면 고유한 새 이름을 지정한다. 최종 스냅샷의 생성 완료와 보관 비용을 확인한다.
