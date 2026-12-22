# SunnyTech 백엔드 성능 개선 보고서

월 정산에서는 지급 한도 확인, 계좌 조회와 원장 기록, 발전소별 대기 시간을 각각 측정했다. 조회에서는 원본이 바뀐 뒤에도 같은 값을 반환하는지 확인했다. 아래 수치는 로컬 실험 결과다. 운영 배포와 운영 처리량은 검증하지 않았다.

## 1. 월 정산에서 가장 큰 비용 찾기

![기지급액 합산과 지급 SQL 실험별 전후 정산 시간](settlement-comparison.svg)

| 실험 | 고정 조건 | 관찰한 변화 | 판단 |
|---|---|---|---|
| [#142 스냅샷 저장](dividend.md) | 합성 배당 2,000건, 저장 호출만 측정 | JDBC 단건 → 500건 묶음과 드라이버 재작성. INSERT 2,000 → 4회, 첫 실험 1,139 → 39ms | 1,000건 묶음은 재실험에서 500건보다 느려 500건 선택 |
| [#155 지급 단위](trade-load.md) | 발전소당 500명, 매수·환매 초당 25쌍 | 100명과 50명 묶음의 정산 1,227 / 1,240ms, 거래 p99 461 / 77ms | 단독 정산은 100명이 빨랐으나 거래 지연과 재처리 범위를 고려해 50명 권장 |
| [#156 반복 합산](paid-total.md) | 5,000명 × 4곳, 50명 묶음 | 정산 23.44 → 8.33초, SUM 검사 1억 → 4만 행 | 묶음마다 누적액 갱신, 시작과 완료 시 대사 |
| [#157 지급 SQL](https://github.com/sunnytech-kr/SunnyTech/blob/6136183350b7320f99f1193291daa2592315fc1f/infra/perf/payment-sql.md) | 5,000명 × 4곳, 50명 묶음 | 정산 8.20 → 3.33초, SQL 222,513 → 44,099회, 메모리 2,038 → 2,363MiB | bulk를 선택적으로 적용. 기본 단건 유지 |
| [#147 병렬 정산](https://github.com/sunnytech-kr/SunnyTech/blob/c3a2e22983a95382060eb88f09109a747fd03fd1/infra/perf/parallel.md) | 500명 × 4곳, 50명 묶음, #157 제외 | 네 곳 전체 4.867 → 2.141초, 최대 메모리 566 → 945MiB | 같은 발전소는 순차 처리. 풀과 메모리 여유 확인 전 기본 병렬도 1 |

#156과 #157 시간은 각각 별도 실행에서 첫 발전소를 제외한 세 곳의 중앙값이다. SQL 건수와 검사 행은 첫 발전소 포함 4곳 합계다. #147은 첫 작업 시작부터 마지막 작업 완료까지다. 세 실험의 개선율을 곱하거나 더하지 않는다. #156의 500명 조건에서는 전체 시간 차이가 0.8%에 그쳐 1,000명과 5,000명으로 확대했다.

**장애 검증** 50명 묶음의 65번째 수령자에서 장애를 주입했다. #157에서는 원장 쓰기를 거부하고 #147에서는 다른 세 발전소의 완료 후 JVM을 종료했다. 각각 첫 50명 지급분이 보존됐고 재시작 후 2,000명의 지급 결과와 원장 해시가 정상 기준과 일치했다. #147의 메타데이터 생성 잠금은 단일 JVM 범위다.

## 2. 조회 비용과 정합성

| 실험 | 비교 기준 | p95 | 한계와 선택 |
|---|---|---|---|
| [#144 발전량](https://github.com/sunnytech-kr/SunnyTech/blob/572d4804ceb4993a8657ae1fc64b56dbb1cf24a9/infra/perf/rollup.md) | 시간별 35,040행, 1년 월별 SQL 100회 | 원본 7.515 → 월별 0.105ms | 부분월은 일별 자료 재합산. 정정 자동 연계 전 적용 보류 |
| [#145 상품](https://github.com/sunnytech-kr/SunnyTech/blob/127d76c3a01cacd99384e8ac07614e8fb7698869/infra/perf/plant-query.md) | 500개 상품·평가 11,000건, k6 4 VU, 120회 | 첫 페이지 HTTP 105.44 → 22.91ms | 조건별 조인과 인덱스 동시 변경. 상세 차이는 작았고 쓰기 비용 미측정 |
| [#146 Redis](https://github.com/sunnytech-kr/SunnyTech/blob/1248d36a30c9f5fae26f02bd43714994e35f66cf/infra/perf/cache.md) | 동일 키 200회, 과거 12개월 발전량 | Python 클라이언트 7.602 → 0.733ms | 199회 적중. 실제 키 분포와 다중 인스턴스 무효화 검증 전 적용 보류 |

일·월 집계는 시간 삭제와 0kWh, 자료 정정, 부분월 경계를 대조했다. 상품은 5개 요청의 전체 응답 해시, 현재 가격과 최신 성공 평가를 검증했다. Redis 실험은 만료 직후 16개 요청에서 DB 1회, 장애 중 원본 조회와 복구 후 최신값을 확인했다. 잔액·재고는 캐시 대상에서 제외했다. #143 매매 API 개선은 별도 담당 범위다.

## 3. 재현 순서

JDK 17, Docker Desktop Linux, MySQL 8.4, k6 1.3.0, Python을 사용했다. [로컬 준비](README.md)에 따라 각 실험의 링크가 가리키는 커밋에서 필요한 JAR을 빌드한다. 미병합 브랜치의 파일은 현재 dev에 없을 수 있다. 다른 실험을 동시에 실행하지 않는다. 결과 파일이 이미 있으면 별도 폴더에 보관한다.

| 이슈 | infra/perf에서 실행할 명령과 입력 |
|---|---|
| [#141 기준선](baseline.md) | `python -B baseline.py local-run.jsonl` · 회원 10만, 거래 100만, 8 VU. #145의 다른 표본과 직접 비교하지 않는다 |
| #142 | `python -B dividend.py local-dividend.csv` |
| #155 | `python -B payment.py`와 `python -B trade_load.py` |
| #156 | 기준 cefd72a와 변경 46e7fac JAR로 `python -B paid_total.py before --large`, `python -B paid_total.py after --large` |
| #157 | `python -B payment_sql.py --recipients 5000 single accounts cash bulk` |
| #147 | `python -B parallel.py 1 2 4 stop` |
| #144 | `python -B rollup.py` |
| #145 | 2c24f6e 기준 JAR을 backend/api/build/plant-before.jar에 보관 후 `python -B plant_query.py` |
| #146 | 별도 가상환경에서 `python -m pip install -r requirements-cache.txt` 후 `python -B redis_probe.py` |

## 포트폴리오 요약

월 정산에서 반복 합산을 제거한 뒤에도 남은 계좌 조회와 분개 저장 비용을 단계별로 측정했다. 로컬 MySQL에서 50명 지급 단위를 유지하고 계좌 조회, 분개 저장, 잔액 갱신을 묶어 발전소당 5,000명 정산 중앙값을 8.20초에서 3.33초로 59.5% 단축했다. 네 발전소 총 2만 명의 원장과 잔액을 대조했다. 최대 메모리가 15.9% 증가해 병렬 실행과 함께 적용하기 전 추가 부하 검증이 필요하다.
