# SunnyTech 데이터 모델 제안

2026-12-02 기준 [Notion 팀 검토용 API 계약 v1.0](https://app.notion.com/p/42ab4605f12d8083b851f753a48f973a)과 [개별 API 38건](https://app.notion.com/p/42ab4605f12d8085a554ecd21bc7901b)을 [거래·정산 규칙](BUSINESS_RULES.md)에 맞춰 해석한 MySQL 8 논리 ERD다. [OpenAPI](openapi.yaml)는 발전량·포트폴리오 2건의 초기 초안으로 별도 동기화가 필요하다. 아래 테이블 분리, 컬럼명, 타입과 인덱스는 제안이며 마이그레이션은 포함하지 않는다.

[전체 관계도 원본](ERD.mmd)에는 업무 테이블 21개를 모았다. 아래 도식은 같은 모델을 영역별로 나눈 것이다.

## 최신 요구와 API 계약의 차이

발전량은 실제 발전소의 계측값을 사용하고 거래·매출·배당은 모의 계산한다. 지역 통계·설비 용량 비례 환산·일사량 추정으로 실적을 채우지 않는다. 현재 시각과 마지막 계측 시각은 다를 수 있다. 공급자와 실제 제공 주기는 아직 검증하지 않았다.

- ADM-01·02는 sourcePlantId를 plant.external_id로 매핑하고 generationScaleFactor를 제거한다. ADM-06은 발전소별 계측 데이터를 수집한다. 지역·기상 자료는 실적 입력에서 제외한다.
- DAT-01·02와 PLT-02는 계측 기반 데이터에 SOURCE를 사용하고 모의 수익임을 별도 표시한다. 마지막 수신 시각과 지연 여부는 응답 필드 추가를 제안한다. 월말 권리는 계측 지연과 무관하게 확정한다. ADM-09의 지급 배치는 월 종료 후 필수 계측 구간과 시장 가격이 모두 갖춰질 때만 실행한다. 결측 시 WAITING_DATA로 보류하며 예측값으로 대체하지 않는다.
- Notion, OpenAPI 및 저장소의 지역 발전량 환산 지침은 별도 동기화가 필요하다. 이 변경은 ERD에만 반영했다.

## 핵심 관계

```mermaid
erDiagram
    plant ||--o| product : "발행"
    plant ||--o| plant_photo : "대표 사진"
    product ||--o{ holding : "조각"
    account ||--o{ holding : "현재 보유"
    product ||--o{ trade : "매수·환매"
    account ||--o{ trade : "체결"
    product ||--o{ settlement : "월 정산"
    settlement ||--o{ dividend : "권리 확정"
    account ||--o{ dividend : "배당"
```

현재 보유량, 체결 당시 잔고, 배당 기준일 보유량은 서로 다른 시점의 기록이다. 발전소의 월 실적과 미래 예측도 별도로 보존한다. API는 체결, 배치는 실적·정산, FastAPI는 예측·설명을 담당한다. DB 반영은 Spring에서 수행한다.

발전소 대표 사진은 비공개 S3 버킷에 저장한다. `plant_photo`의 기본 키이자 외래 키인 `plant_id`마다 `photo_url`에 서명과 만료 시각이 없는 HTTPS URL 한 개를 기록한다. API가 조회 권한을 확인하고 이미지를 반환한다. 미발행 발전소 사진은 관리자만 조회할 수 있다. 교체하거나 발전소를 삭제하면 DB 커밋 후 이전 객체를 정리한다.

### 표기와 단위

- 같은 이름의 박스는 같은 엔터티다. PK가 여러 개면 복합 기본 키다. FK는 참조 키, UK는 단일 유일 키다. 복합 유일 키와 교차 영역 참조는 본문에 명시한다. 선은 논리 관계이며 원·막대·갈래는 각각 선택·하나·다수를 뜻한다.
- 내부 ID는 BIGINT를 제안한다. API 문자열 ID 변환 방식은 미결이다. 금액은 원 단위 signed BIGINT, 수량은 정수, 에너지·단가·비율은 DECIMAL(24,8) 제안. 계산은 BigDecimal로 수행하고 수익률은 % 값으로 반환한다.
- 시각은 UTC DATETIME(6), 영업일과 월은 KST DATE(월은 1일)로 저장한다. 조회는 시작 포함·종료 제외다. 개인 데이터는 세션 회원으로 소유권을 확인한다.

## 상품 발행

```mermaid
erDiagram
    plant ||--|{ plant_cost : "운영비 적용"
    plant ||--o| product : "최대 한 번 발행"
    product ||--o{ product_price : "거래 조건 이력"
    plant {
        BIGINT id PK
        VARCHAR source_code
        VARCHAR external_id
        VARCHAR name
        VARCHAR description
        VARCHAR region
        DECIMAL capacity_kw
        DECIMAL rec_weight
        VARCHAR status
        DATETIME created_at
        DATETIME updated_at
    }
    plant_cost {
        BIGINT plant_id PK, FK
        DATE effective_month PK
        BIGINT monthly_cost_krw
    }
    product {
        BIGINT id PK
        BIGINT plant_id FK, UK
        DATE operation_start_date
        DATE operation_end_date
        BIGINT target_initial_price_krw
        DECIMAL discount_rate_pct
        BIGINT total_issued_units
        VARCHAR status
        VARCHAR current_version FK
        DATETIME issued_at
        BIGINT last_trade_seq
        DATETIME updated_at
    }
    product_price {
        BIGINT product_id PK, FK
        VARCHAR version PK
        BIGINT valuation_id FK
        BIGINT unit_price_krw
        VARCHAR product_status
        VARCHAR change_reason
        DATETIME effective_at
        DATETIME valid_until_at
    }
```

- plant는 실제 발전소다. 원천 제공자와 외부 발전소 ID에 UNIQUE(source_code, external_id)를 둔다. 발전소별 계측값을 직접 연결한다. 발행 전 발전소는 상품이 없어도 된다. 발행 후 물리 삭제 금지. 운영비는 대상 월 이하의 가장 최근 적용월을 선택하고 변경분은 기본 다음 달부터 적용한다.
- 최초 DCF와 목표가는 양수다. [API-ADM-04 상세 명세](https://app.notion.com/p/7dbb4605f12d83cf922c013aaef1e87d)에 따라 발행량은 floor(DCF / 목표가), 최초가는 floor(DCF / 발행량)으로 산정한다. 발행량이나 최초가가 0이면 발행을 거절한다. 발행량은 고정하고 최초 전량을 플랫폼 보유로 기록한다.
- 복합 FK product(id, current_version) → product_price(product_id, version). DRAFT 생성 시 버전을 NULL로 두고 가격·초기 원장·계좌·준비금 확보 후 ACTIVE로 전환한다. 거래 가능한 가격은 양수다. 가격 또는 거래 조건이 바뀌면 버전을 새로 발급한다. SUSPENDED는 조건부 환매만, CLOSED는 기존 배당권만 유지한다.

## 회원 · 보유 · 체결

POST /api/v1/trades 한 번으로 플랫폼과 전량 즉시 체결한다. 호가·매칭·미체결 주문 테이블은 두지 않는다. 수수료와 세금은 0원이다.

| 방향 | 개인 계좌 | 상품별 TRADING 계좌 |
| --- | --- | --- |
| BUY | 예수금 차감, 조각 증가 | 준비금 증가, 재고 감소 |
| REDEEM | 예수금 증가, 조각 감소 | 준비금 차감, 재고 증가 |


```mermaid
erDiagram
    member |o--o| account : "개인 계좌"
    product |o--o{ account : "플랫폼 계좌"
    account ||--o{ holding : "보유"
    product ||--o{ holding : "조각"
    account ||--o{ trade : "개인 체결"
    member ||--o{ trade : "요청"
    product_price ||--o{ trade : "체결 버전"
    member {
        BIGINT id PK
        VARCHAR email UK
        VARCHAR password_hash
        VARCHAR role
    }
    account {
        BIGINT id PK
        BIGINT member_id FK, UK
        BIGINT product_id FK
        VARCHAR kind
        BIGINT initial_cash_krw
        BIGINT balance_krw
    }
    holding {
        BIGINT account_id PK, FK
        BIGINT product_id PK, FK
        BIGINT quantity
        BIGINT acquisition_cost_krw
    }
    trade {
        BIGINT id PK
        BIGINT member_id FK
        BIGINT account_id FK
        BIGINT product_id FK
        VARCHAR price_version FK
        BIGINT trade_seq
        VARCHAR idempotency_key
        VARCHAR side
        BIGINT quantity
        BIGINT unit_price_krw
        BIGINT amount_krw
        BIGINT acquisition_cost_krw
        BIGINT realized_pnl_krw
        BIGINT remaining_cash_krw
        BIGINT holding_quantity
        DATETIME executed_at
    }
```

- 계좌 종류는 USER(회원 필수, 상품 NULL), TRADING(환매 준비금·재고), BUSINESS(정산 재원)로 제안한다. 뒤 두 종류는 상품 필수, 회원 NULL. CHECK로 종류별 조합을 강제하고 UNIQUE(product_id, kind)를 둔다. 일반 회원 가입 시 정규화 이메일·단방향 해시·개인 계좌·초기 지급을 한 번에 저장한다. 로그인·로그아웃은 Spring Security 세션으로 처리한다.
- trade의 (account_id, member_id)는 account의 UNIQUE(id, member_id)를, (product_id, price_version)은 product_price의 PK를 참조한다. UNIQUE(member_id, idempotency_key)는 대소문자를 구분한다. 성공만 저장한다. 재요청 시 최신 가격 검사 **전에** 상품·방향·수량·버전을 비교한다. 같으면 당시 잔고와 보유량까지 복원해 200, 다르면 409. 동시 삽입 경합도 롤백 후 기존 성공을 다시 조회한다.
- 잠금 순서 제안은 product → account(ID 오름차순) → holding(계좌 ID 오름차순)이다. SELECT FOR UPDATE로 잠그고 최신 커밋 기준으로 성공 키 재확인 후 상태·가격·잔고·재고·보유·준비금을 검증한다. 신규 보유 행 생성도 부모 잠금 아래 처리한다. BUY/REDEEM의 수량은 양수, 잔고·보유·취득원가는 0 이상. 가격 갱신도 같은 상품 잠금을 쓴다. 체결액 = 해당 버전 단가 × 수량. 체결·잔고·보유·원장 변경은 단일 트랜잭션이다. 실패 시 전부 롤백, 커밋 후 201을 반환한다. 통신 장애는 같은 키로 재시도하고 PRICE_CHANGED는 가격 재확인 후 새 키를 쓴다.
- 평균단가 = 취득원가 / 수량. 부분 환매 원가는 비례 배분 후 원 단위 반올림, 전량 환매는 잔여 원가 전부 차감한다. 자산은 예수금 + 보유 평가액, 손익은 지급 배당 + 실현 + 미실현이다. 동일 읽기 스냅샷을 사용하고 0수량은 목록에서 제외한다.

## 자금 · 조각 원장

```mermaid
erDiagram
    ledger_event ||--o{ cash_entry : "자금 이동"
    ledger_event ||--o{ unit_entry : "조각 이동"
    account ||--o{ cash_entry : "입출금"
    holding ||--o{ unit_entry : "수량 증감"
    trade |o--|| ledger_event : "체결"
    dividend |o--o| ledger_event : "지급"
    settlement |o--o| ledger_event : "월 재원 생성"
    ledger_event {
        BIGINT id PK
        VARCHAR kind
        BIGINT trade_id FK, UK
        BIGINT dividend_id FK, UK
        BIGINT settlement_id FK, UK
        BIGINT funded_account_id FK, UK
        BIGINT issued_product_id FK, UK
        DATETIME created_at
    }
    cash_entry {
        BIGINT id PK
        BIGINT event_id FK
        BIGINT account_id FK
        BIGINT delta_krw
        BIGINT balance_after_krw
        DATETIME created_at
    }
    unit_entry {
        BIGINT id PK
        BIGINT event_id FK
        BIGINT account_id FK
        BIGINT product_id FK
        BIGINT delta_units
        BIGINT quantity_after
        DATETIME created_at
    }
```

- 이벤트의 원인 FK 다섯 개 중 종류에 맞는 정확히 하나만 NOT NULL로 제한한다. funded_account_id → account, issued_product_id → product. UNIQUE로 최초 지급·준비금 조성·발행·체결·월 재원·개인 지급의 중복 기록을 막는다.
- 원장 행은 각각 UNIQUE(event_id, account_id). unit_entry(account_id, product_id) → holding 복합 PK. 0수량 보유 행도 이력 참조를 위해 유지한다. 사용자 화면의 transactionId는 cash_entry.id, direction·amount는 증감 부호·절댓값, referenceId는 원인 FK다.
- 거래는 개인↔해당 상품 TRADING의 자금 2행·조각 2행, 지급은 BUSINESS→개인의 자금 2행이다. 양편 합계는 자산별 0이다. 최초 지급·준비금·발행·월 재원은 별도 생성 이벤트다. 원장은 추가만 허용한다. 금액·수량·방향이 체결과 일치하는지 확인하고 대사에서 계좌·보유별 원장 합계와 현재 잔고·수량, 상품별 총 보유와 발행량을 비교한다.

## 발전소 계측 · 시장 가격 · 월별 모의 수익

```mermaid
erDiagram
    import_job ||--o{ observation : "검증 후 반영"
    plant |o--o{ observation : "설비 관측"
    observation }o..o{ generation_hour : "집계 입력 ID"
    plant ||--o{ generation_hour : "시간별 계측 합계"
    plant ||--o{ plant_month : "월별 집계"
    import_job {
        BIGINT id PK
        VARCHAR data_source
        VARCHAR mode
        VARCHAR file_id
        DATE from_date
        DATE to_date
        VARCHAR status
        VARCHAR active_range_key UK
        JSON counts_json
        VARCHAR failure_code
        DATETIME requested_at
        DATETIME started_at
        DATETIME completed_at
    }
    observation {
        BIGINT id PK
        BIGINT import_id FK
        BIGINT plant_id FK
        VARCHAR source_code
        VARCHAR series_key
        VARCHAR region
        VARCHAR metric
        DATETIME period_at
        DATETIME period_end_at
        DATETIME received_at
        BIGINT revision
        DATETIME published_at
        DECIMAL value_decimal
        VARCHAR unit
        DECIMAL volume_decimal
        VARCHAR data_type
        VARCHAR data_status
    }
    generation_hour {
        BIGINT id PK
        BIGINT plant_id FK
        DATETIME hour_at
        BIGINT revision
        DECIMAL generation_kwh
        VARCHAR method
        JSON inputs_json
        VARCHAR data_type
        VARCHAR data_status
        DATETIME data_as_of
    }
    plant_month {
        BIGINT id PK
        BIGINT plant_id FK
        DATE target_month
        BIGINT revision
        DECIMAL generation_kwh
        DECIMAL weighted_smp_decimal
        BIGINT smp_revenue_krw
        DECIMAL rec_quantity_decimal
        DECIMAL rec_price_decimal
        BIGINT rec_revenue_krw
        BIGINT operating_cost_krw
        JSON inputs_json
        VARCHAR data_type
        VARCHAR data_status
        DATETIME data_as_of
        BOOLEAN settlement_eligible
    }
```

- 서버의 실제 현재 시각을 Asia/Seoul로 해석한다. 모의 시계는 두지 않는다. 계측 구간은 [period_at, period_end_at), 원천 공개 시각은 published_at(미제공 시 NULL), 수신 시각은 received_at이다. 발전량은 plant_id 필수, SMP·REC는 권역별로 저장하며 plant_id는 NULL이다.
- 발전소·계량기별 구간 kWh를 시간 단위로 합산한다. 누적 계량값이면 같은 계량기의 연속 유효 값 차이를 사용한다. 중복·겹침·계량기 초기화·시간 경계에 맞지 않는 자료는 검증 전 집계에서 제외한다. 입력 ID 목록은 generation_hour.inputs_json에 둔다(점선은 논리 참조).
- 현재까지 종료된 계측 구간만 반영한다. dataAsOf는 마지막 반영 구간의 종료 시각이며 중간 누락 여부는 별도 검사한다. 현재 진행 중인 월은 잠정 실적이다. 기대 주기와 허용 지연을 넘겨도 미수신이면 지연 표시와 함께 PARTIAL 또는 UNAVAILABLE로 반환한다. 늦게 수신하면 해당 시간·월을 새 버전으로 집계한다. 이미 확정된 정산은 변경하지 않는다.
- 원천은 UNIQUE(source_code, series_key, period_at, revision). series_key는 설비 또는 권역·지표·주기·시장/거래 구분을 포함한다. 동일 원본은 재적재해도 한 건, 정정은 새 버전으로 보존한다. 수집 중에만 active_range_key에 데이터 종류와 기간의 정규화 키를 채운다. FILE은 등록된 file_id만 허용한다. counts_json은 전체·추가·수정·건너뜀·실패 건수다.
- 시간/월 집계 각각 UNIQUE(plant_id, hour_at 또는 target_month, revision). inputs_json에는 사용한 불변 입력 ID·REC 가중치·운영비 버전과 집계 방식을 기록한다. JSON 안의 참조는 논리 관계다. 조회는 기간별 유효 버전 하나만 사용한다.
- SMP 매출은 시간별 kWh × 해당 권역 원/kWh 합계. 차트의 시장 평균과 발전량 가중평균은 분리한다. REC 매출은 월 kWh / 1000 × 가중치 × 월 원/REC. 거래량 가중평균 우선, 대체 방식 표시. 비거래일과 수집 실패를 구분한다.
- 관측 0과 결측 NULL을 구분한다. COMPLETE / PARTIAL / UNAVAILABLE과 SOURCE / TEST를 별도 관리한다. FORECAST는 아래 예측에만 저장한다. 필수 입력 누락 시 계산 불가 필드 NULL, 정산 불가. TEST는 격리된 테스트 환경에서만 사용한다.

MVP는 Spring Batch와 MySQL로 집계한다. 과거 대량 재집계에 Spark를 쓰더라도 observation → generation_hour → plant_month만 대상으로 삼는다. 동일 입력·계산 버전은 기존 결과를 재사용하고 검증 완료된 버전만 공개한다. 거래·스냅샷·지급 원장은 Spark에서 변경하지 않는다.

## 예측 · 가치평가

```mermaid
erDiagram
    plant ||--o{ forecast : "예측 기준"
    forecast ||--|{ forecast_month : "월별 결과"
    forecast ||--o{ valuation : "DCF 입력"
    product ||--o{ valuation : "평가 이력"
    valuation ||--o{ product_price : "가격 근거"
    forecast {
        BIGINT id PK
        BIGINT plant_id FK
        DATETIME as_of
        DATETIME data_as_of
        DATE start_month
        BIGINT horizon_months
        VARCHAR model_version
        VARCHAR input_hash UK
        JSON inputs_json
        JSON assumptions_json
        JSON warnings_json
    }
    forecast_month {
        BIGINT forecast_id PK, FK
        DATE target_month PK
        DECIMAL generation_kwh
        DECIMAL smp_price_decimal
        DECIMAL rec_price_decimal
    }
    valuation {
        BIGINT id PK
        BIGINT product_id FK
        BIGINT forecast_id FK
        BIGINT estimated_plant_value_krw
        DECIMAL discount_rate_pct
        DECIMAL remaining_years_decimal
        JSON assumptions_json
        DATETIME valued_at
        BIGINT annual_dividend_per_unit_krw
        VARCHAR risk_level
        JSON risk_json
        JSON explanation_json
        VARCHAR analysis_status
        DATETIME generated_at
    }
```

- 입력 해시는 발전소·기준시각·기간·모델·집계 버전·가정을 포함한다. 기준시각까지 수신했고 공개 시각이 알려진 경우 그 시각도 기준시각 이전인 버전만 사용한다. forecast_month에 전체 기간이 존재하는지 검증한다. 연간 배당률·DCF에는 12개월 예측을 사용한다. 가격이 같아도 평가 이력은 남길 수 있다.
- 별도 분석 테이블 없이 평가별 예상 연간 조각당 배당·위험도·설명을 valuation에 둔다. 설명에는 계산 당시 기준가격과 버전을 함께 기록한다. 목록·검색의 배당률은 최신 유효 평가의 연간 조각당 배당 / 현재 기준가격 × 100이다. 가격이 그대로면 새 평가만 저장할 수 있으므로 최신 평가는 상품과 평가시각으로 찾는다. 평가·가격의 상품과 예측 발전소 일치를 확인한다.
- 위험도 미산출은 NULL. 설명만 실패하면 FALLBACK, 기준가격이나 입력이 오래된 설명은 STALE로 표시한다. 설명 재생성은 정량 평가값을 변경하지 않는다.
- FastAPI 호출은 금융 잠금 밖에서 수행하고 결과 반영 전 입력과 버전을 다시 확인한다. Spring이 금액을 계산한다. 시뮬레이션은 월별 배당을 절사해 합산하는 읽기 전용 연산이다. 검색어·시뮬레이션·서버 상태 확인용 테이블은 두지 않는다.

## 월 정산 · 개인 배당

```mermaid
erDiagram
    product ||--o{ settlement : "월별 정산"
    plant_month |o--o| settlement : "확정 입력"
    settlement ||--o{ dividend : "기준일 권리"
    account ||--o{ dividend : "개인 수령"
    settlement {
        BIGINT id PK
        BIGINT product_id FK
        DATE settlement_month
        BIGINT plant_month_id FK
        DATETIME record_at
        BIGINT cutoff_trade_seq
        DATETIME snapshot_fixed_at
        BIGINT total_issued_units
        BIGINT platform_units
        BIGINT distributable_income_krw
        BIGINT paid_total_krw
        BIGINT platform_amount_krw
        BIGINT rounding_remainder_krw
        VARCHAR status
        JSON missing_sources_json
    }
    dividend {
        BIGINT id PK
        BIGINT settlement_id FK
        BIGINT account_id FK
        BIGINT snapshot_units
        BIGINT scheduled_amount_krw
        BIGINT paid_amount_krw
        VARCHAR status
        DATETIME paid_at
    }
```

- UNIQUE(product_id, settlement_month), UNIQUE(plant_month_id). 정산 대상 발전소·월 일치를 확인한다. WAITING_DATA는 입력 FK와 runId가 NULL일 수 있다. 입력 확정 후 해당 월 집계 버전을 고정한다. 배분 가능액 = max(0, SMP 매출 + REC 매출 − 운영비).
### 월말 권리 확정 제안

1. 발행 시 issued_at과 last_trade_seq = 0을 기록한다. 체결은 잠금·검증 후 별도 SQL에서 DB 현재 시각을 읽어 executed_at으로 고정한다. 상품별 last_trade_seq를 1 증가시켜 trade_seq에 복사한다. UNIQUE(product_id, trade_seq)를 두고 순번도 체결과 함께 롤백한다. 직전 체결·마감보다 DB 시계가 뒤로 가면 새 거래를 보류한다.
2. record_at은 다음 달 1일 00:00 KST다. 월말 마감도 상품 잠금을 획득한 뒤 최신 커밋을 읽는다. 발행된 상품에서 executed_at < record_at을 만족하는 최대 순번(거래가 없으면 0)을 cutoff_trade_seq로 한 번 저장한다. **잠금 안에서 23:59:59에 체결 후 00:00:01에 커밋하면 전월 포함**, 롤백 또는 정확히 00:00 체결이면 전월 제외다. 이 체결 시각 기준은 팀 승인 전 제안이다.
3. 지연 실행도 최초 발행 원장과 해당 상품의 cutoff_trade_seq 이하 체결 원장만 계좌별 합산한다(unit_entry → ledger_event → trade). 현재 holding은 사용하지 않는다. 개인의 양수 수량은 dividend.snapshot_units, 플랫폼 수량은 settlement.platform_units에 저장한다. 합계 = 총 발행량을 확인하고 snapshot_fixed_at까지 한 트랜잭션으로 확정한다. 정산 행 잠금과 UNIQUE(settlement_id, account_id)로 중복을 막는다. 개인 계좌 소유자는 불변이다.
4. 계측 지연 시에도 기준 수량은 고정한다. 예정액은 NULL인 내부 행으로 두고 개인 배당 목록·지급 대상에서 제외한다. 입력 확보 후 예정액과 월 재원을 한 번만 기록한다.

### 지급과 재시작

- 예정액 = floor(배분 가능액 × 기준 수량 / 총 발행량). 0원은 SKIPPED, 지급 전 지급액·시각은 NULL. 개인 예정액 합 + 플랫폼 몫 + 절사 잔액 = 배분 가능액. 월 잔액은 해당 월 재원 − 누적 지급액이다. 기준일 후 환매·상품 종료도 기존 권리를 변경하지 않는다.
- 실행 전용 테이블은 만들지 않는다. runId는 Spring Batch의 BATCH_JOB_EXECUTION.JOB_EXECUTION_ID다. 실행 상태·시작·종료·종료 코드를 메타데이터에서 읽고 실행 파라미터의 상품·월로 정산을 찾는다. 실행 조회가 필요한 기간에는 메타데이터를 보존한다. JobInstance 식별자는 상품·월, FAILED 재시작만 새 실행 ID를 부여한다. 확정 입력·스냅샷·예정액은 재계산하지 않는다. 청크별로 계좌 ID 오름차순 잠금 후 양수 미지급 건을 잠그고 상태를 다시 확인한다. 계좌·원장·PAID를 같은 트랜잭션에서 반영한다. 롤백된 청크만 다시 처리하고 이미 지급한 건은 건너뛴다. 지급액 합계 = 개인 예정액 합계, 양수 미지급 0건일 때만 완료한다. 지급 건수와 합계는 실행별이 아닌 정산 전체 기준이다.
- 상품 상태와 변경 사유는 가격 버전의 product_status와 change_reason에 남긴다. 관리자 감사 테이블은 제외했다. 이 구성만으로는 [요구사항 색인](REQUIREMENTS.md)의 ADM-02 감사 기록 전체(행위자·변경 전후·삭제 이력)를 보존할 수 없다. 별도 운영 로그의 범위와 보존 정책은 팀 결정 사항이다.

## 조회 인덱스 후보

- 개인 최신순 조회는 trade(member_id, executed_at, id), cash_entry(account_id, created_at, id), dividend(account_id, settlement_id).
- 시장·예측 조회는 observation(metric, region, period_at, published_at), forecast(plant_id, as_of), valuation(product_id, valued_at, id).
- 기준일 복원은 trade(product_id, executed_at, trade_seq)와 원장 이벤트 FK, 재지급은 dividend(settlement_id, status, id). 경계 확정 기준이 바뀌면 복원 인덱스도 조정한다. 실제 데이터에서 EXPLAIN ANALYZE 후 채택한다.

## API별 주요 데이터

각 ID는 Notion 상세 명세로 연결된다. 내부 API의 화살표는 Spring이 보내는 입력과 응답을 반영할 위치다.

| 명세 | 우선순위 | 경로 | 주요 데이터 |
| --- | --- | --- | --- |
| [API-ADM-01](https://app.notion.com/p/137b4605f12d82b88fc081ed47030e9e) | P1 | `POST /api/v1/admin/plants` | plant, plant_cost |
| [API-ADM-02](https://app.notion.com/p/838b4605f12d82a69843019951f4e7a4) | P1 | `PATCH /api/v1/admin/plants/{plantId}` | plant, plant_cost |
| [API-ADM-03](https://app.notion.com/p/1b6b4605f12d82438c04816f7c9709fc) | P1 | `DELETE /api/v1/admin/plants/{plantId}` | plant, product |
| [API-ADM-04](https://app.notion.com/p/7dbb4605f12d83cf922c013aaef1e87d) | P0 | `POST /api/v1/admin/plants/{plantId}/issuance` | plant, valuation, plant_price, account, holding, ledger_event |
| [API-ADM-05](https://app.notion.com/p/5ffb4605f12d82ae8c3681b290f4b115) | P1 | `PATCH /api/v1/admin/products/{productId}/status` | product, product_price |
| [API-ADM-06](https://app.notion.com/p/c40b4605f12d833bac1501fea9aed6d5) | P0 | `POST /api/v1/admin/data/imports` | import_job, observation, generation_hour, plant_month |
| [API-ADM-07](https://app.notion.com/p/c19b4605f12d838da6ab810ecdb11134) | P0 | `GET /api/v1/admin/data/imports/{importId}` | import_job |
| [API-ADM-08](https://app.notion.com/p/df6b4605f12d83f08bb78112628e3a13) | P0 | `POST /api/v1/admin/products/{productId}/valuations` | forecast, valuation, product_price, product |
| [API-ADM-09](https://app.notion.com/p/a00b4605f12d8365b31a81fa3ee49b32) | P0 | `POST /api/v1/admin/settlements/{productId}/{month}/runs` | settlement, Spring Batch 메타데이터, dividend, ledger_event |
| [API-ADM-10](https://app.notion.com/p/d7eb4605f12d83a980e40141a2207804) | P0 | `GET /api/v1/admin/settlement-runs/{runId}` | Spring Batch 메타데이터, settlement, dividend |
| [API-ADM-11](https://app.notion.com/p/3e9b4605f12d8385a2a5011b68d8a6d9) | P2 | `GET /api/v1/admin/reconciliation` | account, holding, trade, 원장, settlement, dividend |
| [API-AI-01](https://app.notion.com/p/8b3b4605f12d82af989d0161f147fc72) | P0 | `GET /api/v1/plants/{plantId}/analysis` | valuation, forecast_month, product_price |
| [API-AI-02](https://app.notion.com/p/d7ab4605f12d829ab72081dff6dedc21) | P0 | `POST /api/v1/plants/{plantId}/simulation` | forecast_month, product_price, account, holding |
| [API-AI-03](https://app.notion.com/p/863b4605f12d8276b61801fdf2fc3be0) | P1 | `POST /api/v1/ai/search` | plant, product, product_price, valuation |
| [API-DAT-01](https://app.notion.com/p/04eb4605f12d83d793fd81b6e01f1a7c) | P0 | `GET /api/v1/plants/{plantId}/generation` | generation_hour, plant_month |
| [API-DAT-02](https://app.notion.com/p/092b4605f12d820eaaa201da9295829a) | P0 | `GET /api/v1/plants/{plantId}/revenue` | plant_month |
| [API-DAT-03](https://app.notion.com/p/71bb4605f12d831893ff810904b2cf5f) | P1 | `GET /api/v1/market/smp` | observation (SMP) |
| [API-DAT-04](https://app.notion.com/p/801b4605f12d82dbaf6a0155d6e49bb3) | P1 | `GET /api/v1/market/rec` | observation (REC) |
| [API-DIV-01](https://app.notion.com/p/622b4605f12d829e95b801c3400fc63c) | P1 | `GET /api/v1/dividends` | dividend, settlement |
| [API-DIV-02](https://app.notion.com/p/02ab4605f12d83c5bfa9012b457e5892) | P1 | `GET /api/v1/dividends/{dividendId}` | dividend, settlement, plant_month |
| [API-INT-01](https://app.notion.com/p/0ecb4605f12d83b3949e0160fcdb7fe9) | P0 | `POST /internal/v1/forecasts` | plant_month → forecast, forecast_month |
| [API-INT-02](https://app.notion.com/p/798b4605f12d820797a081a5672e1cfe) | P0 | `POST /internal/v1/plant-analysis` | valuation |
| [API-INT-03](https://app.notion.com/p/471b4605f12d83f7afb68121bfd66470) | P1 | `POST /internal/v1/search-conditions` | 조건 반환 · 저장 없음 |
| [API-INT-04](https://app.notion.com/p/8ceb4605f12d824ba43f018ad4a772de) | P1 | `POST /internal/v1/risk-analysis` | plant_month → valuation |
| [API-INT-05](https://app.notion.com/p/a99b4605f12d835f8c7201822056aa84) | P0 | `GET /health` | 저장 없음 |
| [API-INV-01](https://app.notion.com/p/8b4b4605f12d820e8f53018c4106f6c0) | P0 | `POST /api/v1/trades` | trade, product_price, account, holding, 원장 |
| [API-INV-02](https://app.notion.com/p/d8fb4605f12d82488e8881c5587ae40e) | P1 | `GET /api/v1/trades` | trade |
| [API-INV-03](https://app.notion.com/p/b91b4605f12d8314ae1501bdcf8cbd5e) | P1 | `GET /api/v1/products/{productId}/prices` | product_price |
| [API-MEM-01](https://app.notion.com/p/d44b4605f12d83a898860143962ddeea) | P0 | `POST /api/v1/members` | member, account, 원장 |
| [API-MEM-02](https://app.notion.com/p/da0b4605f12d83b4b7ad015fe7a838b4) | P0 | `POST /api/v1/sessions` | member, 세션 |
| [API-MEM-03](https://app.notion.com/p/493b4605f12d83d39b1b01be9c5d2f1c) | P0 | `DELETE /api/v1/sessions/current` | 세션 |
| [API-MEM-04](https://app.notion.com/p/676b4605f12d82b0bd4f814e0677beef) | P0 | `GET /api/v1/members/me` | member, 세션 |
| [API-MEM-05](https://app.notion.com/p/d9bb4605f12d831185650183148b05d1) | P1 | `GET /api/v1/accounts/me` | account |
| [API-MEM-06](https://app.notion.com/p/19fb4605f12d832ca90f01ec42a8caec) | P1 | `GET /api/v1/accounts/me/transactions` | cash_entry, ledger_event |
| [API-PLT-01](https://app.notion.com/p/a84b4605f12d835fa81a01d6ee53aa6a) | P0 | `GET /api/v1/plants` | plant, product, product_price, holding, valuation |
| [API-PLT-02](https://app.notion.com/p/012b4605f12d83839db601084ccd2814) | P0 | `GET /api/v1/plants/{plantId}` | 목록과 동일 + plant_cost |
| [API-PTF-01](https://app.notion.com/p/f3eb4605f12d82e995248121f564b21f) | P0 | `GET /api/v1/portfolio` | account, holding, product_price, dividend, trade |
| [API-PTF-02](https://app.notion.com/p/636b4605f12d821db8b4013ff8b9fee0) | P0 | `GET /api/v1/portfolio/holdings` | holding, product_price |

## 구현 전 팀 결정

1. 초기 가상금·환매 준비금, 준비금의 상품별 분리 여부, ID 타입과 공통 잠금 순서.
2. 계측 공급자·접근 권한·주기·허용 지연, 발전량과 공급량의 구분 및 원천 단위, 권역 매핑, 설비 용량·운영비, SMP/REC 실수집 및 대체 평균 정책.
3. DCF 소수 연도 계산, 가격 만료와 동일 가격 재평가 시 유효기간 갱신 방식, 위험도 공식·최소 이력.
4. 월말 권리에 잠금 후 체결 시각을 적용할지, 배치 강제 종료 시 기존 실행 중단을 어떻게 확인할지.
5. 세션 만료·CSRF 전달, 내부 AI 인증·타임아웃.

## 구현 검증 기준

- 재고 10개에 동시 100건의 1개 매수 시 성공 10건. 가격 갱신 후 성공 키 재시도 시 같은 거래와 당시 잔고 반환. 타 회원의 배당 상세는 404.
- 원본 재적재 시 건수·합계 불변. 필수 가격 누락 시 WAITING_DATA와 실행 없음. 예측 실패 시 기존 유효 가격 유지.
- 마감 전후 체결·롤백·마감 지연을 각각 검증한다. 월말 직후 환매와 지급 중단·재시작에도 기준 수량·예정액 불변. 지급 완료 건마다 원장 이벤트 하나, 완료 정산의 미지급 양수 건수 0.

## 패스키 인증

[등록·로그인 및 로컬 검증 절차](PASSKEYS.md)에서 V15의 회원 핸들과 인증 수단 관계를 설명한다.
