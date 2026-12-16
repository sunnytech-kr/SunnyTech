## 개요

- 관련 이슈: [#42 발전소 상세](https://github.com/SunnyTech-kr/SunnyTech/issues/42)
- 요약: 인증 없이 발전소 상세와 현재 가격·재고·기대배당률·일반 거래 가능 여부를 조회한다.

## 변경 사항

- [x] 기능 추가 (`feat`)
- [x] 테스트 추가/수정 (`test`)
- [x] 문서/설정 변경 (`docs`)

`GET /api/v1/plants/{plantId}`를 컨트롤러 → 서비스 → MyBatis 저장소로 구현한다. 현재 DB 스키마의 `plant`, `plant_price`, `valuation`, `forecast`, `account`, `holding`을 사용하며 스키마 변경은 없다. `plant.current_version`에 연결된 가격과 가치평가를 사용하고, 재고는 해당 발전소 TRADING 계좌의 보유량이다.

상태·가격 유효기간으로 매수·환매 가능 여부를 판단한다. 가격 시작 시각은 포함하고 종료 시각은 제외한다. 운영 종료 상태(ENDED/CLOSED) 또는 KST 운영 종료일 도달 시 신규 매수를 막는다. 미발행은 DRAFT이고 거래 가능 여부는 모두 false다. 미설정 값은 null로 반환한다.

기대 연 배당률은 현재 가격에 연결된 조각당 연 배당금 ÷ 조각 가격 × 100을 소수 8자리 HALF_UP으로 계산한다. 예측 입력 기준 시각은 KST 날짜로, 가격 유효 시각은 KST 오프셋으로 반환한다. 값과 정책은 `docs/openapi.yaml`에 명시한다.

## 테스트 및 확인 사항

- [x] `./scripts/verify.sh`: 저장소 구조 및 OpenAPI 7개 작업의 요청·응답 예제 검사 통과.
- [x] `backend/`에서 `./gradlew spotlessCheck :api:test :batch:test :api:bootJar :batch:bootJar`: BUILD SUCCESSFUL.
- [x] API 107건, batch 4건 테스트 결과 실패·오류·건너뜀 0건. batch 테스트는 UP-TO-DATE 결과를 사용했다.
- [x] 신규 API 통합 테스트 9건과 서비스 경계 테스트 11건 통과.
- [x] `git diff --check` 통과.

H2 MySQL 모드의 실제 SQL 조회와 MockMvc 보안 필터를 사용했다. 익명 GET은 200이며 현재 버전 v12의 가격 10000, TRADING 재고 15000, 수익률 9.8, 연결 예측의 KST 기준일 2026-08-31을 확인했다. 이전 가격 버전과 개인·배당 계좌의 보유량은 결과에 섞이지 않았다. 양수가 아닌 ID·문자·소수·Long 초과는 400, 존재하지 않는 Long 최댓값은 404였다. 미발행과 예측 미설정은 null을 유지했다. 고정 시각으로 상태별 거래 가능 여부, 유효 시작 포함·종료 제외, 종료 상한 없음, 운영 종료일 KST 자정 전후를 검증했다.

## 리뷰 포인트

- 상태와 가격 유효성은 사용자별 잔액·보유량과 무관한 일반 가능 여부다. 실제 거래 시 잔액·재고·보유량·환매 준비금 검증이 필요하다.
- 현재 가격 이외의 과거 또는 미래 버전·다른 발전소의 예측·개인 계좌 보유량을 조회값에 섞지 않는다.
- 입력 오류는 400 `INVALID_PLANT_ID`, 미존재는 404 `PLANT_NOT_FOUND`다.

## 연동 영향 및 미검증 항목

프론트엔드는 공개 GET을 사용하며 nullable 필드를 처리해야 한다. 프론트엔드 화면은 이번 범위에 포함하지 않는다. 기존 발전량·매출 API의 입력 오류 계약은 유지한다.

실제 MySQL 운영 DB, 실행 HTTP 서버, 프론트엔드 화면 연동은 검증하지 않았다. DB 검증 범위는 H2의 조회 SQL과 응답 매핑이며 운영 MySQL의 스키마 제약·드라이버 차이는 포함하지 않는다.
