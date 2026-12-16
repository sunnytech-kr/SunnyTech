from datetime import timedelta, timezone
from itertools import pairwise
from statistics import fmean, pstdev
from typing import Annotated, Literal

from fastapi import HTTPException
from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator

KST = timezone(timedelta(hours=9))
Month = Annotated[str, Field(pattern=r"^[1-9]\d{3}-(0[1-9]|1[0-2])$")]
Amount = Annotated[float, Field(strict=True, ge=0, le=1e30)]
Signed = Annotated[float, Field(strict=True, ge=-1e30, le=1e30)]


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)


class Plant(Input):
    plantId: int = Field(strict=True, gt=0)
    asOf: AwareDatetime

    @property
    def current_month(self):
        return self.asOf.astimezone(KST).strftime("%Y-%m")

    def check_history(self, rows):
        seen = set()
        for row in rows:
            if row.month >= self.current_month or row.month in seen:
                raise ValueError("Expected unique months completed before asOf")
            seen.add(row.month)


class Historical(Input):
    month: Month
    dataStatus: Literal["COMPLETE", "PARTIAL", "UNAVAILABLE", "INCOMPLETE", "MISSING"]


class Generation(Historical):
    generationKwh: Amount | None


class Market(Historical):
    smpPriceKrwPerKwh: Signed | None
    recPriceKrwPerRec: Amount | None
    generationKwh: Amount | None = None
    tradeVolume: Amount | None = None


def shift(month: str, delta: int) -> str:
    year, m = map(int, month.split("-"))
    year, zero_based = divmod(year * 12 + m - 1 + delta, 12)
    return f"{year:04}-{zero_based + 1:02}"


class ForecastRequest(Plant):
    forecastStartMonth: Month
    horizonMonths: int = Field(strict=True, ge=1, le=13)
    generationHistory: list[Generation] = Field(max_length=1200)
    marketHistory: list[Market] = Field(max_length=1200)

    @model_validator(mode="after")
    def check(self):
        if (
            self.forecastStartMonth < self.current_month
            or len(shift(self.forecastStartMonth, self.horizonMonths - 1)) != 7
        ):
            raise ValueError("Invalid forecast interval")
        self.check_history(self.generationHistory)
        self.check_history(self.marketHistory)
        return self


def weighted(rows, field, weight):
    pairs = [(getattr(r, field), getattr(r, weight)) for r in rows]
    if not pairs or any(value is None for value, _ in pairs):
        raise HTTPException(503, "FORECAST_UNAVAILABLE")
    if all(w is None for _, w in pairs):
        # Older clients can send one already aggregated price; never guess missing weights.
        if len(pairs) == 1:
            return pairs[0][0]
        if len({v for v, _ in pairs}) == 1:
            return pairs[0][0]
        raise HTTPException(503, "FORECAST_UNAVAILABLE")
    if any(w is None for _, w in pairs) or not sum(w for _, w in pairs):
        raise HTTPException(503, "FORECAST_UNAVAILABLE")
    return sum(v * w for v, w in pairs) / sum(w for _, w in pairs)


def seasonal(observed, month):
    previous = shift(month, -12)
    if previous in observed:
        return observed[previous], False
    available = [v for m, v in observed.items() if m < month and m[-2:] == month[-2:]]
    if not available:
        raise HTTPException(503, "FORECAST_UNAVAILABLE")
    return fmean(available), True


def backtest(observed):
    """One-month rolling origin. Only past observations are visible at each step."""
    errors = []
    past = {}
    for month, value in sorted(observed.items()):
        if any(m[-2:] == month[-2:] for m in past):
            prediction, _ = seasonal(past, month)
            errors.append(prediction - value)
        past[month] = value
    if not errors:
        return None
    return {"mae": fmean(map(abs, errors)), "rmse": fmean(e * e for e in errors) ** 0.5}


def forecast(req: ForecastRequest):
    observed = {
        r.month: r.generationKwh
        for r in req.generationHistory
        if r.dataStatus == "COMPLETE" and r.generationKwh is not None
    }
    markets = sorted(
        (r for r in req.marketHistory if r.dataStatus == "COMPLETE"),
        key=lambda r: r.month,
    )[-3:]
    warnings = []
    if len(markets) < 3:
        warnings.append(f"MARKET_HISTORY_MONTHS:{len(markets)}/3")
    for offset in range(1, 4):
        expected = shift(req.current_month, -offset)
        if not any(r.month == expected for r in markets):
            warnings.append(f"MISSING_RECENT_MARKET_MONTH:{expected}")
    for row in markets:
        if row.generationKwh is None:
            row.generationKwh = observed.get(row.month)
    smp = weighted(markets, "smpPriceKrwPerKwh", "generationKwh")
    rec = weighted(markets, "recPriceKrwPerRec", "tradeVolume")
    months = []
    for index in range(req.horizonMonths):
        month = shift(req.forecastStartMonth, index)
        generation, used_average = seasonal(observed, month)
        if used_average:
            warnings.append(f"HISTORICAL_SAME_MONTH_MEAN:{month}")
        months.append(
            {
                "month": month,
                "estimatedGenerationKwh": generation,
                "estimatedSmpPriceKrwPerKwh": smp,
                "estimatedRecPriceKrwPerRec": rec,
            }
        )
    return {
        "plantId": req.plantId,
        "asOf": req.asOf,
        "modelVersion": "seasonal-baseline-v1",
        "forecastMonths": months,
        "warnings": warnings,
        "assumptions": {
            "generationModel": "PREVIOUS_YEAR_SAME_MONTH",
            "marketPriceModel": "RECENT_COMPLETED_MONTHS",
            "marketPriceLookbackMonths": 3,
        },
    }


class RiskMonth(Input):
    month: Month
    generationKwh: Amount
    smpPriceKrwPerKwh: Signed
    recPriceKrwPerRec: Amount
    distributableIncomeKrw: Signed


class RiskRequest(Plant):
    monthlyHistory: list[RiskMonth] = Field(max_length=1200)

    @model_validator(mode="after")
    def check(self):
        self.check_history(self.monthlyHistory)
        return self


def risk(req: RiskRequest):
    rows = sorted(req.monthlyHistory, key=lambda r: r.month)
    if len(rows) < 12 or any(shift(a.month, 1) != b.month for a, b in pairwise(rows)):
        raise HTTPException(422, "RISK_DATA_INSUFFICIENT")
    metrics = {}
    for label, field in (
        ("generation", "generationKwh"),
        ("smp", "smpPriceKrwPerKwh"),
        ("rec", "recPriceKrwPerRec"),
        ("revenue", "distributableIncomeKrw"),
    ):
        values = [getattr(row, field) for row in rows]
        mean = abs(fmean(values))
        if mean < 1e-12:
            raise HTTPException(422, "RISK_DATA_INSUFFICIENT")
        metrics[label + "VolatilityPct"] = round(100 * pstdev(values) / mean, 2)
    score = min(100, round(fmean(metrics.values()), 2))
    level = "LOW" if score < 20 else "MEDIUM" if score < 40 else "HIGH"
    return {
        "plantId": req.plantId,
        "riskLevel": level,
        "riskScore": score,
        "modelVersion": "risk-v1",
        "metrics": metrics,
        "explanation": "월 발전량·SMP·REC·배당 가능 소득 변동계수의 단순 평균입니다. "
        "시범 기준이며 투자 손실 확률을 의미하지 않습니다.",
    }
