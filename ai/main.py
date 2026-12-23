import hmac
import os
import re
from collections import OrderedDict
from datetime import date, datetime
from decimal import Decimal
from threading import BoundedSemaphore, Lock
from time import monotonic
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import Field, model_validator

from .forecast import KST, Amount, Input, Plant, Signed, forecast, risk
from .responses import Analysis, Failure, Forecast, Health, Risk, Search
from .search import search

bearer = HTTPBearer(auto_error=False)


def authorize(
    authorization: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
):
    token = os.getenv("AI_SERVICE_TOKEN", "").strip()
    if not token:
        raise HTTPException(503, "SERVICE_UNAVAILABLE")
    if not authorization or not hmac.compare_digest(
        authorization.credentials.encode(), token.encode()
    ):
        raise HTTPException(401, "UNAUTHORIZED")


app = FastAPI(
    title="SunnyTech AI",
    version="1.0.0",
    dependencies=[Depends(authorize)],
    responses={code: {"model": Failure} for code in (401, 422, 503)},
    openapi_url=None,
    docs_url=None,
    redoc_url=None,
)


@app.exception_handler(HTTPException)
async def failure(request, exc):
    return JSONResponse(status_code=exc.status_code, content={"code": exc.detail})


@app.exception_handler(RequestValidationError)
async def invalid(request, exc):
    code = (
        "UNSUPPORTED_SEARCH_CONDITION"
        if request.url.path.endswith("/search-conditions")
        else "INVALID_INPUT"
    )
    return JSONResponse(status_code=422, content={"code": code})


@app.get("/health", response_model=Health)
def health():
    return {"status": "UP", "service": "sunnytech-ai", "version": app.version}


app.post("/internal/v1/forecasts", response_model=Forecast)(forecast)
app.post("/internal/v1/risk-analysis", response_model=Risk)(risk)
app.post("/internal/v1/search-conditions", response_model=Search)(search)


class Assumptions(Input):
    discountRatePct: Amount
    recWeight: Amount
    generationModel: str = Field(pattern=r"^[A-Za-z0-9_-]{1,80}$")
    marketPriceModel: Literal["RECENT_COMPLETED_MONTHS"] | None = None


class AnalysisRequest(Plant):
    dataAsOf: date
    currentUnitPriceKrw: Amount | None
    estimatedUnitValueKrw: Amount
    estimatedAnnualDividendPerUnitKrw: Amount
    expectedAnnualDividendYieldPct: Decimal = Field(ge=0, le=1e20, decimal_places=18)
    forecastAnnualGenerationKwh: Amount
    estimatedAnnualRevenueKrw: Signed
    annualOperatingCostKrw: Amount
    estimatedAnnualDistributableIncomeKrw: Signed
    assumptions: Assumptions

    @model_validator(mode="after")
    def check_date(self):
        if self.dataAsOf > self.asOf.astimezone(KST).date():
            raise ValueError("dataAsOf is after asOf")
        return self


LOCAL_CHAT = "http://127.0.0.1:11434/v1/chat/completions"
GMS_CHAT = "https://gms.ssafy.io/gmsapi/api.openai.com/v1/chat/completions"
PROMPT = """태양광 발전소의 연간 모의 배당 전망을 설명하세요.
연간 예상 발전량, 매출, 운영비, 배당 가능 소득과 예측 가정을 바탕으로 가장 관련 있는
요인 하나를 고르세요. 운영비 증가는 비용 증가로, 발전량 감소와 전력 판매 단가 하락은
판매 수입 감소로 이어질 수 있습니다. 아래 예시의 조건문 구조로만 한 문장을 작성하세요.
숫자, 실제 추세 단정, 투자 조언, 등급, 수익 보장은 금지합니다.
summary 필드만 있는 JSON 객체 한 개를 반환하세요. 설명이나 마크다운을 덧붙이지 마세요.
{"summary":"운영비가 예상보다 늘어나면 전체 비용이 증가해 배당 가능 소득이 줄어들 수 있습니다."}
{"summary":"발전량이 예상보다 적으면 전력 판매 수입이 줄어 배당 가능 소득이 줄어들 수 있습니다."}
{"summary":"전력 판매 단가가 하락하면 매출이 감소해 배당 가능 소득이 줄어들 수 있습니다."}"""


# Validate the intermediate effect against the cause. Higher operating costs
# reduce distributable income but do not imply a drop in electricity sales.
_DOWNSIDE = re.compile(
    r"(?:예상보다|예측보다|실제|연간|예상|태양광){0,2}"
    r"(?:(?P<sales>발전량|전력판매단가|전력가격|판매단가|전력판매가격)[이가은는]"
    r"(?:예상보다|예측보다|예상치보다|크게|더){0,2}"
    r"(?:감소하|줄어들|줄|낮아지|떨어지|적으|하락하|줄어드)"
    r"|(?:운영비|운영비용)[이가은는](?:예상보다|예측보다|예상치보다|크게|더){0,2}"
    r"(?:늘|늘어나|증가하|오르|커지|높아지|상승하|많으))"
    r"(?:면|는경우|경우|때|할경우|할때|들경우|들때),?"
    r"(?:(?(sales)"
    r"(?:전력|판매|예상|연간){0,3}(?:매출|수입|수익)[이도가은는]?"
    r"(?:감소해|감소하여|줄어|줄어들어|낮아져|감소하고|줄고)"
    r"|(?:전체|총|연간|추가)?(?:비용|지출|비용부담|지출부담)[이도가은는]?"
    r"(?:증가해|증가하여|늘어|늘어나|커져|증가하고|늘고)),?)?"
    r"(?:이에따라|그만큼|연간|예상|모의){0,2}"
    r"(?:배당가능(?:소득|금액|수익|이익|재원)|배당금|배당|순수익|소득)[이도가은는]?"
    r"(?:함께|더|크게|그만큼|예상보다){0,2}(?:감소할|줄어들|줄|적어질|낮아질|축소될)수있습니다\."
)


class Report(Input):
    summary: str = Field(min_length=20, max_length=150)

    @model_validator(mode="after")
    def check_content(self):
        if not _DOWNSIDE.fullmatch(self.summary.replace(" ", "")):
            raise ValueError("Unsupported report")
        return self


# Share identical requests across repeated detail views without storing credentials.
_report_slots = BoundedSemaphore(2)
_reports = OrderedDict()
_pending = set()
_cache_lock = Lock()


def generate_report(endpoint, model, key, facts):
    headers = {} if endpoint == LOCAL_CHAT else {"Authorization": f"Bearer {key}"}
    try:
        response = httpx.post(
            endpoint,
            timeout=httpx.Timeout(7, connect=1),
            trust_env=False,
            follow_redirects=False,
            headers=headers,
            json={
                "model": model,
                "max_tokens": 200,
                "response_format": {"type": "json_object"},
                "messages": [
                    {"role": "system", "content": PROMPT},
                    {"role": "user", "content": facts},
                ],
            },
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"]["content"]
        return Report.model_validate_json(content).summary
    except (
        httpx.HTTPError,
        httpx.InvalidURL,
        ValueError,
        KeyError,
        TypeError,
        IndexError,
    ):
        return None


def report(req: AnalysisRequest):
    key = os.getenv("GMS_KEY", "").strip()
    if key:
        # Never send a GMS credential to a configurable destination.
        endpoint = GMS_CHAT
        model = os.getenv("GMS_MODEL", "").strip() or "gpt-4.1"
    else:
        endpoint = os.getenv("AI_CHAT_COMPLETIONS_URL", "").strip()
        model = os.getenv("AI_CHAT_MODEL", "").strip()
        key = os.getenv("AI_CHAT_API_KEY", "").strip()
    if not model or (
        endpoint != LOCAL_CHAT and not (endpoint.startswith("https://") and key)
    ):
        return None
    facts = req.model_dump_json(
        include={
            "forecastAnnualGenerationKwh": True,
            "estimatedAnnualRevenueKrw": True,
            "annualOperatingCostKrw": True,
            "estimatedAnnualDistributableIncomeKrw": True,
            "assumptions": {"discountRatePct", "recWeight"},
        }
    )
    cache_key = (endpoint, model, facts)
    with _cache_lock:
        cached = _reports.get(cache_key)
        if cached and cached[0] > monotonic():
            return cached[1]
        if cache_key in _pending or not _report_slots.acquire(blocking=False):
            return None
        _pending.add(cache_key)
    try:
        summary = generate_report(endpoint, model, key, facts)
        with _cache_lock:
            _reports[cache_key] = (monotonic() + (1800 if summary else 15), summary)
            _reports.move_to_end(cache_key)
            if len(_reports) > 256:
                _reports.popitem(last=False)
        return summary
    finally:
        with _cache_lock:
            _pending.remove(cache_key)
            _report_slots.release()


@app.post("/internal/v1/plant-analysis", response_model=Analysis)
def analysis(req: AnalysisRequest):
    insight = report(req)
    rate = format(req.expectedAnnualDividendYieldPct, "f")
    if "." in rate:
        rate = rate.rstrip("0").rstrip(".")
    summary = f"연간 예상 모의 배당수익률은 {rate}%입니다."
    if insight:
        if req.estimatedAnnualRevenueKrw > req.annualOperatingCostKrw:
            summary += " 연간 예상 매출이 운영비보다 큽니다."
        else:
            summary += " 연간 예상 매출이 운영비를 넘지 않습니다."
        summary += f" {insight}"
    return {
        "plantId": req.plantId,
        "status": "COMPLETED" if insight else "FALLBACK",
        "summary": summary,
        "strengths": ["과거 발전실적 활용"],
        "risks": ["SMP 및 REC 가격 변동", "계절별 발전량 편차"],
        "limitations": [
            f"원천 데이터 기준일 {req.dataAsOf:%Y년 %m월}",
            "미래 수익은 확정값이 아님",
        ],
        "generatedAt": datetime.now(KST),
    }
