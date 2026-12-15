import hmac
import os
from datetime import date, datetime
from decimal import Decimal
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import Field, ValidationError, model_validator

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


class Emphasis(Input):
    firstRisk: Literal["MARKET", "SEASONAL"]


def emphasis(req: AnalysisRequest):
    endpoint = os.getenv("AI_CHAT_COMPLETIONS_URL", "")
    model = os.getenv("AI_CHAT_MODEL", "")
    key = os.getenv("AI_CHAT_API_KEY", "")
    if not endpoint.startswith("https://") or not model or not key:
        return None
    # Let the model select the order only. Never return raw generated text or numbers.
    facts = req.model_dump_json(exclude={"plantId", "asOf"})
    try:
        response = httpx.post(
            endpoint,
            timeout=3,
            headers={"Authorization": f"Bearer {key}"},
            json={
                "model": model,
                "response_format": {"type": "json_object"},
                "messages": [
                    {
                        "role": "system",
                        "content": "Choose which risk to describe first. Return only a JSON object "
                        "with firstRisk equal to MARKET or SEASONAL.",
                    },
                    {"role": "user", "content": facts},
                ],
            },
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"]["content"]
        return Emphasis.model_validate_json(content).firstRisk
    except (
        httpx.HTTPError,
        ValidationError,
        ValueError,
        KeyError,
        TypeError,
        IndexError,
    ):
        return None


@app.post("/internal/v1/plant-analysis", response_model=Analysis)
def analysis(req: AnalysisRequest):
    first = emphasis(req)
    risks = ["SMP 및 REC 가격 변동", "계절별 발전량 편차"]
    if first == "SEASONAL":
        risks.reverse()
    return {
        "plantId": req.plantId,
        "status": "COMPLETED" if first else "FALLBACK",
        "summary": f"제공된 가정에 따른 연간 모의 배당률은 {req.expectedAnnualDividendYieldPct:f}%입니다.",
        "strengths": ["과거 발전실적 활용"],
        "risks": risks,
        "limitations": [
            f"원천 데이터 기준일 {req.dataAsOf:%Y년 %m월}",
            "미래 수익은 확정값이 아님",
        ],
        "generatedAt": datetime.now(KST),
    }
