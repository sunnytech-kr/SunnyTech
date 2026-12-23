# SunnyTech 내부 AI 서비스

Spring과 같은 호스트에서 Python 3.12 이상으로 실행한다. 저장소 루트에서 아래 명령을 사용한다.

```sh
python3 -m venv ai/.venv
. ai/.venv/bin/activate
python -m pip install -r ai/requirements.txt
python -m unittest discover -s ai -t .
python -m uvicorn ai.main:app --host 127.0.0.1 --port 8000
```

두 프로세스에 같은 `AI_SERVICE_TOKEN` 비밀값을 환경 변수로 주입한다. Spring 기본 `AI_SERVICE_URL`은 `http://127.0.0.1:8000`이다. 호스트를 분리할 때는 내부망 및 암호화된 전송을 사용한다. 모든 요청은 `Authorization: Bearer <토큰>` 헤더가 필요하다. 서버 토큰 미설정은 503, 인증 실패는 401이다. 실시간 문서 경로는 비활성화했다. 계약은 로컬에서 `python -c 'from ai.main import app; print(app.openapi())'`로 확인할 수 있다.

## 동작

- `GET /health`는 외부 서비스에 접속하지 않고 프로세스 상태를 반환한다.
- `POST /internal/v1/forecasts`는 Spring이 기준 시점까지 공개된 자료로 만든 월별 집계를 받는다. 월은 KST 기준이며 진행 중인 월, 미래 월, 중복 월 입력은 거부한다. 발전량은 seasonal-mean-v1로 예측한다. 요청 이력에서 해당 달의 모든 과거 COMPLETE 실측값을 동일 가중치로 평균 내며 누락값과 부분 집계는 제외한다. 실측 0은 유지한다. 필요한 월을 추정할 수 없으면 503을 반환한다.
- 시장가격은 최근 완료 자료 최대 3개월의 SMP를 발전량(kWh), 전국 REC를 거래량(REC)으로 각각 가중평균한다. 가격 단위는 원/kWh와 원/REC이다. 월별로 `generationKwh`와 `tradeVolume`을 보낸다. 가중치가 없을 때는 단일 가격이나 동일한 가격만 사용할 수 있다. 최근 3개월 중 비어 있는 월을 경고한다. 예측은 1~13개월이며 정산 금액을 확정하지 않는다. `ai.forecast.backtest`는 월별 kWh 사전을 입력받아 과거 관측치만 사용하는 순차 검증으로 MAE와 RMSE를 계산한다.
- `POST /internal/v1/plant-analysis`는 기본적으로 Spring의 수치를 그대로 사용해 FALLBACK 설명을 제공한다. 선택적으로 신뢰하는 HTTPS 채팅 완성 API의 전체 주소 `AI_CHAT_COMPLETIONS_URL`, `AI_CHAT_MODEL`, `AI_CHAT_API_KEY`를 모두 설정하면 식별자를 뺀 수치와 가정으로 시장가격 및 계절성 중 먼저 설명할 항목을 선택한다. 모델의 자유 문장이나 숫자는 출력에 사용하지 않는다. 네트워크 오류나 응답 검증 실패 시 같은 수치로 FALLBACK 설명을 제공한다.
- `POST /internal/v1/search-conditions`는 한국어 지역명, 최소 배당률, 위험 등급, 이름·가격·배당률 정렬 표현을 규칙으로 해석한다. 예를 들어 “전남 지역에서 예상 배당률 8% 이상인 발전소”를 지원한다. 해석할 수 없는 조건을 포함한 문장은 422로 거절한다.
- `POST /internal/v1/risk-analysis`는 연속 12개월 이상 자료에서 발전량·SMP·REC·배당 가능 소득의 표준편차를 각각 평균의 절댓값으로 나눈 백분율을 사용한다. 네 값의 단순 평균을 최대 100으로 제한하고 20 미만 LOW, 40 미만 MEDIUM, 그 이상 HIGH로 구분한다. 기간 부족이나 평균이 0에 가까운 경우 422를 반환한다. 이 기준은 실데이터로 보정하기 전의 시범 지표이며 손실 확률을 나타내지 않는다.
