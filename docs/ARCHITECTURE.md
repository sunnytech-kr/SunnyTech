# 책임과 데이터 흐름

실제 발전소별 계측 데이터와 시장 가격 → 출처·설비 식별 및 단위 검증 → 발전소별 발전 실적·모의 매출 → 월 정산 입력 → Spring Batch 지급 → 개인별 원장·포트폴리오.

서비스 기준은 서버의 현재 시각이며 조회·월 경계는 한국 시간으로 해석한다. 원천 측정 구간과 수집 시각을 따로 보존한다. 수집 지연 시 마지막으로 확인한 측정 구간을 표시하고, 필수 구간이 누락되면 월말 배당 권리만 확정하고 정산을 보류한다. 기존 지역별 설비 용량 환산 지침은 실적 산정에 적용하지 않는다.

금융 상태는 Spring 백엔드와 MySQL 트랜잭션에서 관리한다. AI 분석은 같은 발전 데이터를 읽어 예상 발전량·배당·조각 가치를 계산한다. 예측 결과는 조회용이며 정산 입력은 확정한 월 자료에서 가져온다. 화면과 서버 간 계약은 docs/openapi.yaml에서 관리한다.

API 시작 시 Flyway가 서비스 DB에 미적용 마이그레이션을 실행한다. 배치는 해당 버전의 마이그레이션이 끝난 후 실행한다. 기존 DB 전환은 [MySQL 운영 안내](../infra/mysql/README.md)를 따른다.

## 실행 경계

- `backend/api`는 상시 실행하며 마지막으로 검증된 집계와 기준 시각을 조회한다.
- `backend/batch`는 필요할 때 실행하고 종료한다. 수집·정제와 정산·지급은 별개의 Spring Batch Job으로 구현한다. 스케줄러가 작업명과 대상 기간을 지정하며 수집 재실행은 지급을 호출하지 않는다.
- `ai/`는 집계 결과를 읽어 예측을 갱신한다. 정산은 필수 월 자료가 완비됐을 때 진행한다.

### 배당 배치 중단 복구

배당 배치 프로세스가 대기 중인 요청을 가져간 뒤 Spring Batch 실행을 만들기 전에 중단되면 해당 요청이 `PROCESSING`에 남을 수 있다. 요청을 가져간 뒤 5분 이상 실행 ID가 연결되지 않으면 배당 실행 API가 `409 SETTLEMENT_RECOVERY_REQUIRED`를 반환한다.

배치 프로세스가 종료된 것을 확인하고 해당 정산의 운영 로그 ID를 지정해 실행한다.

```shell
java -jar <batch-jar> --settlement.run.enabled=true --settlement.run.recover-id=<runId>
```

복구는 작업자가 가져간 뒤 5분 이상 경과했고 Spring Batch 실행 기록이 없는 요청에만 적용한다. 같은 운영 로그 ID를 대기 상태로 돌려 정산을 처리한다.

Spring Batch 실행이 생성된 뒤 프로세스가 중단된 경우, 기존 작업자가 완전히 종료됐는지 확인한 후 운영 로그 ID로 복구한다. `worker-stopped=true`는 운영자의 확인을 기록하는 옵션이다.

```shell
java -jar <batch-jar> --settlement.run.enabled=true --settlement.run.recover-interrupted-id=<runId> --settlement.run.worker-stopped=true
```

연결된 실행이 중단되면 복구 전까지 배당 실행 API는 진행 중인 실행 ID를 반환한다. 복구 명령은 지급이 남은 실행을 실패로 정리한다. 이후 배당 실행 API에 같은 상품과 월로 다시 요청하면 새 실행 ID로 재시작한다. 확정된 지급 계획과 이미 반영된 지급 원장은 유지하고 미지급 건만 처리한다. 정산이 이미 끝났으면 운영 로그를 완료 상태로 정리한다.

## 백엔드 의존 규칙

API는 `generation`, `revenue`처럼 도메인별로 나눈다. 각 도메인 안에서 필요한 역할만 만든다. 예를 들어 발전 수익 조회는 `RevenueController → RevenueService → RevenueRepository` 순서로 요청을 처리한다.

| 역할 | 위치와 책임 |
| --- | --- |
| 컨트롤러 | `<도메인>.controller`에 둔다. HTTP 입력을 해석하고 서비스를 호출해 응답을 반환한다. 저장소 호출과 SQL 실행은 금지한다. |
| 서비스 | `<도메인>.service`에 둔다. 업무 규칙을 판단하고 여러 쓰기를 원자적으로 처리해야 할 때 트랜잭션 경계를 소유한다. 컨트롤러에 의존하지 않는다. |
| 저장소 | `<도메인>.repository`에 둔다. JDBC 접근과 결과 매핑을 담당한다. 서비스나 컨트롤러를 호출하지 않는다. 저장소 인터페이스는 구현을 교체할 필요가 생길 때 도입한다. |
| 데이터와 공통 처리 | 요청·응답 타입은 `<도메인>.dto`, 집계 단위 등 업무 개념은 도메인에 둔다. 공통 예외 타입은 `global.exception`, HTTP 오류 응답 변환은 `global.GlobalExceptionHandler`가 담당한다. |

서비스와 저장소는 컨트롤러, Spring Web·HTTP, Servlet 타입을 직접 참조하지 않는다. JDBC와 DataSource 참조는 API 저장소 패키지 안에 둔다. API 도메인 간 의존은 한 방향이어야 한다. 두 도메인이 서로의 구현을 필요로 하면 업무 책임과 호출 방향을 먼저 정한다. API와 배치는 서로의 운영 클래스를 참조하지 않는다. 배치의 수집·저장 작업에는 API의 컨트롤러 패키지 구조를 적용하지 않는다.

두 모듈의 ArchUnit 테스트는 `backend/`에서 `./gradlew :api:test :batch:test`로 실행한다. 코드 의존 방향은 이 테스트에서 검증한다. 트랜잭션 원자성, 재시도 시 원장 중복 방지, 잔액·보유량 정합성은 [금융 규칙](BUSINESS_RULES.md)에 따른 시나리오 테스트로 검증한다.

`backend/`에서 `./gradlew :api:bootJar :batch:bootJar`로 독립 실행 JAR을 만든다. 개발 시 API는 `./gradlew :api:bootRun`으로 시작한다. 배치는 MySQL 접속 환경 변수 `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`와 Batch 메타데이터 테이블을 준비한 뒤 `./gradlew :batch:bootRun`으로 시작한다. 팀 로컬 DB는 [MySQL Compose 실행 안내](../infra/mysql/README.md)에 따라 준비한다. 업무 테이블의 컬럼과 관계는 [최종 ERD](ERD.md), 발전량 수집 절차는 [남동발전 배치 안내](../backend/batch/KOEN.md)에 있다.

관리자 수집 API와 수집 작업자 실행 방법은 [공공데이터 수집](../backend/batch/IMPORTS.md)을 따른다.
