# 관리자 공공데이터 수집

API와 배치는 같은 DB 및 원천 설정을 사용한다. API의 Flyway 마이그레이션을 먼저 완료한다.
관리자 세션과 X-CSRF-TOKEN을 주고 POST /api/v1/admin/data/imports 로 요청한다.

```json
{"dataSource":"REC","from":"2024-01-01","to":"2024-02-01","importMethod":"FILE","fileId":"jan24"}
```

한국시간 시작일 포함·종료일 제외로 완료된 날을 최대 5년까지 받는다.
202 응답의 importId로 GET /api/v1/admin/data/imports/{importId}를 조회한다.
같은 데이터 종류·기간은 파일이나 방식이 달라도 진행 중인 실행 ID를 반환한다.
관리자 요청의 mode는 MANUAL이며 본문에서 바꿀 수 없다.

## 실행

배포 설정에 원천을 등록한 뒤 backend 디렉터리에서 실행한다.

```sh
./gradlew :batch:bootRun --args='--imports.run.enabled=true'
```

배포 환경에서는 같은 인자를 주어 배치 JAR을 주기적으로 호출한다. 한 프로세스가 최대 10건을 처리하고 종료한다.
요청만 접수하고 배치를 호출하지 않으면 QUEUED로 남는다. 자동 수집 일정을 새로 생성하지 않는다.
MySQL 8의 FOR UPDATE SKIP LOCKED로 하나씩 가져오며 외부 수집 시에는 DB 잠금을 유지하지 않는다.

## 사전 등록 파일

API와 배치 양쪽에 예를 들어 `imports.files.rec.jan24=/srv/imports/rec-2024-01.csv`를 지정한다.
실제 파일은 배치에서 읽을 수 있어야 한다. 키는 imports.files.{generation|smp|rec}.{fileId}다.
입력은 아래 헤더와 동일한 UTF-8 CSV다. 쉼표를 포함하는 값이나 인용부호·BOM은 지원하지 않는다.
요청 범위와 일치하는 파일을 사용한다. 숫자의 천 단위 구분 기호를 제거하고 원천 단위를 먼저 변환한다.

| 종류 | 헤더 | 예시 |
| --- | --- | --- |
| GENERATION | externalId,hourAt,generationKwh | A:1,2024-01-01T00:00,0 |
| SMP | marketRegion,hourAt,priceKrwPerKwh | MAINLAND,2024-01-01T00:00,123.45 |
| REC | marketRegion,tradeDate,averagePriceKrw,tradeVolume | NATIONAL,2024-01-04,70000,123 |

발전량은 등록된 KOEN 원천의 ippt:hogi, SMP는 MAINLAND 또는 JEJU다. 시간은 KST 정각 시작 기준으로
설비·권역별 하루 24행이 필요하다. 결측인 가격·발전량·거래량은 빈 칸으로 두고 0은 실측값으로 보존한다.
REC는 전국 거래일별 원/REC와 거래량(REC)을 사용한다. 지역 가격을 단순 평균하거나 거래 건수를 거래량으로 대체하지 않는다.
거래일 달력은 별도로 검증해야 한다. 파일 내 중복 키, 범위 밖 자료, 잘못된 단위 헤더, 50만 행 초과는 전체 거절한다.

## API 수집

두 프로세스 모두 사용 가능한 원천만 `imports.api.{generation|smp|rec}.enabled=true`로 켠다.
나머지는 503 DATA_UNAVAILABLE이다. 인증키와 토큰은 배치 실행 환경에서만 제공한다.

- GENERATION은 [남동발전](KOEN.md)의 KOEN_SERVICE_KEY와 koen.source-unit이 필요하다. 등록된 KOEN 설비별로 날짜와 호기를 대조한다. 설비 수와 일수에 비례해 호출하므로 제공기관 쿼터에 맞게 기간을 나눈다.
- SMP·REC는 별도 정규화 API가 있을 때만 사용한다. `imports.api.smp.url` 또는 `imports.api.rec.url`에 쿼리가 없는 HTTPS 주소를 지정한다. 선택적인 .token 속성은 Bearer 인증에 쓴다. GET 쿼리는 from, to, page(1부터), size(1000)다. 응답은 위 CSV 형식이며 페이지마다 헤더와 X-Has-Next(true/false)가 필요하다. 최대 1000페이지다. 공공데이터포털의 원본 JSON 주소는 이 형식과 다르므로 직접 지정하지 않는다. 별도 API가 없으면 FILE을 사용한다.

## 결과와 복구

동일 값은 건너뛰고 변경분만 500행씩 저장한다. 정상값을 결측으로 덮어쓰지 않으며 이 경우
PARTIAL_FAILED와 INCOMPLETE_SOURCE로 보존한 행 수를 알린다. 원본에 처음부터 결측인 행은 UNAVAILABLE로 기록한다.
검증·저장 실패 시 전체 롤백하며 FAILED 실행의 반영 건수는 0이다. 실패 원인은 failureCode로 확인한다.
종료 후 동일 구간을 다시 요청할 수 있다. 프로세스 강제 종료로 PROCESSING이 남으면 먼저 작업자가 종료되었는지 확인한다.
운영자가 해당 DATA_IMPORT 행의 ID, 상태, 시작 시각을 대조한 뒤 동일 행만 QUEUED로 복구하고 started_at을 비운다.
처리 중인 작업을 임의로 재접수하지 않는다. 원본 변경과 최종 상태는 한 트랜잭션에서 커밋한다.
