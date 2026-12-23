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
- `POST /internal/v1/plant-analysis`는 연간 예상 매출과 운영비를 비교하고, LLM이 작성한 배당 감소 요인 해설 한 문장을 검증해 `summary`에 덧붙인다. 연간 모의 배당수익률은 Spring이 제공한 값을 사용한다. 설정 누락, 호출 오류 또는 검증 실패 시 같은 배당률로 `FALLBACK` 설명을 반환한다.
- `POST /internal/v1/search-conditions`는 한국어 지역명, 최소 배당률, 위험 등급, 이름·가격·배당률 정렬 표현을 규칙으로 해석한다. 예를 들어 “전남 지역에서 예상 배당률 8% 이상인 발전소”를 지원한다. 해석할 수 없는 조건을 포함한 문장은 422로 거절한다.
- `POST /internal/v1/risk-analysis`는 연속 12개월 이상 자료에서 발전량·SMP·REC·배당 가능 소득의 표준편차를 각각 평균의 절댓값으로 나눈 백분율을 사용한다. 네 값의 단순 평균을 최대 100으로 제한하고 20 미만 LOW, 40 미만 MEDIUM, 그 이상 HIGH로 구분한다. 기간 부족이나 평균이 0에 가까운 경우 422를 반환한다. 이 기준은 실데이터로 보정하기 전의 시범 지표이며 손실 확률을 나타내지 않는다.

## 배당 전망 해설

가상 환경을 활성화하고 의존성을 설치한 뒤, 로컬 Ollama에서 `gemma3:4b`가 실행 가능한 상태라면 저장소 루트에서 `./scripts/preview-plant-report.sh`로 예시 입력을 검증한다. 별도 Spring 서버나 DB는 필요 없다. `COMPLETED`는 모델 문장이 검증을 통과한 경우이고 `FALLBACK`은 기본 설명을 사용한 경우다.

- SSAFY GMS를 사용하려면 AI 서버에 `GMS_KEY`만 비밀값으로 주입한다. 기본 모델은 `gpt-4.1`이며 필요하면 `GMS_MODEL`로 변경한다. 키가 설정되면 다른 모델 설정을 무시하고 `https://gms.ssafy.io/gmsapi/api.openai.com/v1/chat/completions`로만 요청한다. 리디렉션이나 호출 실패 시 다른 서비스로 재전송하지 않는다.
- `GMS_KEY`가 비어 있을 때 다른 외부 모델을 사용하려면 `AI_CHAT_COMPLETIONS_URL`에 신뢰하는 HTTPS Chat Completions 전체 주소를, `AI_CHAT_MODEL`에 모델명을 지정한다. `AI_CHAT_API_KEY`는 서버에만 비밀값으로 주입한다. JSON 객체 출력을 지원하는 모델이 필요하다.
- 로컬에서 Python과 Ollama를 같은 호스트에서 직접 실행할 때만 `http://127.0.0.1:11434/v1/chat/completions`를 사용할 수 있다. 이 주소에는 인증 정보를 보내지 않는다.
- 모델에는 연간 발전량·매출·운영비·배당 가능 소득 예상치와 할인율·REC 가중치만 보낸다. 식별자, 보유 수량, 거래 기록은 제외한다. 응답은 발전량 감소, 전력 판매 단가 하락, 운영비 상승과 배당 감소를 연결하는 한국어 조건문만 허용한다. 수치, 투자 권유, 실적 단정이나 허용한 문장 구조를 벗어난 문구는 사용하지 않는다.
- 프로세스당 동시 호출은 최대 두 건이다. 같은 모델과 입력의 중복 호출 또는 한도 초과 시 기본 설명을 사용한다. 생성 결과는 최대 256개를 메모리에 보관하고 성공 시 30분, 실패 시 15초 동안 재사용한다. 배당률은 매 요청마다 다시 반영한다.
