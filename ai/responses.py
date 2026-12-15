"""Response contracts shared with the Spring client."""

from typing import Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field


class Response(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)


class Failure(Response):
    code: str


class Health(Response):
    status: Literal["UP"]
    service: Literal["sunnytech-ai"]
    version: str


class ForecastMonth(Response):
    month: str = Field(pattern=r"^[0-9]{4}-(0[1-9]|1[0-2])$")
    estimatedGenerationKwh: float = Field(ge=0)
    estimatedSmpPriceKrwPerKwh: float
    estimatedRecPriceKrwPerRec: float = Field(ge=0)


class ForecastAssumptions(Response):
    generationModel: Literal["PREVIOUS_YEAR_SAME_MONTH"]
    marketPriceModel: Literal["RECENT_COMPLETED_MONTHS"]
    marketPriceLookbackMonths: Literal[3]


class Forecast(Response):
    plantId: int
    asOf: AwareDatetime
    modelVersion: Literal["seasonal-baseline-v1"]
    forecastMonths: list[ForecastMonth] = Field(min_length=1, max_length=13)
    assumptions: ForecastAssumptions
    warnings: list[str]


class Analysis(Response):
    plantId: int
    status: Literal["COMPLETED", "FALLBACK"]
    summary: str
    strengths: list[str]
    risks: list[str]
    limitations: list[str]
    generatedAt: AwareDatetime


RiskLevel = Literal["LOW", "MEDIUM", "HIGH"]


class Metrics(Response):
    generationVolatilityPct: float
    smpVolatilityPct: float
    recVolatilityPct: float
    revenueVolatilityPct: float


class Risk(Response):
    plantId: int
    riskLevel: RiskLevel
    riskScore: float = Field(ge=0, le=100)
    metrics: Metrics
    modelVersion: Literal["risk-v1"]
    explanation: str


class Conditions(Response):
    region: str | None
    minDividendYieldPct: float | None
    riskLevel: RiskLevel | None


class Search(Response):
    conditions: Conditions
    sortBy: Literal["NAME", "PRICE", "DIVIDEND_YIELD"]
    sortDirection: Literal["ASC", "DESC"]
