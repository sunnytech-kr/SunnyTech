import os
import unittest
from unittest.mock import patch

import httpx
from fastapi.testclient import TestClient

from .forecast import backtest, shift
from .main import app

PLANT = {"plantId": 1, "asOf": "2026-12-02T09:00:00+09:00"}


def forecast_body():
    return {
        **PLANT,
        "forecastStartMonth": "2026-12",
        "horizonMonths": 13,
        "generationHistory": [
            {
                "month": shift("2025-12", i),
                "generationKwh": 100 * i,
                "dataStatus": "COMPLETE",
            }
            for i in range(12)
        ],
        "marketHistory": [
            {
                "month": "2026-10",
                "dataStatus": "COMPLETE",
                "generationKwh": 3,
                "tradeVolume": 1,
                "smpPriceKrwPerKwh": -5,
                "recPriceKrwPerRec": 70_000,
            },
            {
                "month": "2026-11",
                "dataStatus": "COMPLETE",
                "generationKwh": 1,
                "tradeVolume": 3,
                "smpPriceKrwPerKwh": 7,
                "recPriceKrwPerRec": 60_000,
            },
        ],
    }


def analysis_body():
    return {
        **PLANT,
        "dataAsOf": "2026-08-31",
        "currentUnitPriceKrw": 10000,
        "estimatedUnitValueKrw": 10000,
        "estimatedAnnualDividendPerUnitKrw": 980,
        "expectedAnnualDividendYieldPct": 9.8,
        "forecastAnnualGenerationKwh": 120000,
        "estimatedAnnualRevenueKrw": 24000000,
        "annualOperatingCostKrw": 4400000,
        "estimatedAnnualDistributableIncomeKrw": 19600000,
        "assumptions": {
            "discountRatePct": 8,
            "recWeight": 1,
            "generationModel": "HISTORICAL_SAME_MONTH_MEAN",
        },
    }


class InternalTests(unittest.TestCase):
    def setUp(self):
        env = patch.dict(
            os.environ, {"AI_SERVICE_TOKEN": "test", "AI_CHAT_COMPLETIONS_URL": ""}
        )
        env.start()
        self.addCleanup(env.stop)
        self.client = TestClient(app, headers={"Authorization": "Bearer test"})
        self.addCleanup(self.client.close)

    def post(self, path, body, expected=200):
        response = self.client.post("/internal/v1/" + path, json=body)
        self.assertEqual(response.status_code, expected, response.text)
        return response.json()

    def test_auth_and_health(self):
        with patch("ai.main.httpx.post") as llm:
            self.assertEqual(
                self.client.get("/health").json(),
                {"status": "UP", "service": "sunnytech-ai", "version": "1.0.0"},
            )
            llm.assert_not_called()
        self.client.headers.clear()
        self.assertEqual(self.client.get("/health").status_code, 401)
        self.post("forecasts", forecast_body(), 401)
        del os.environ["AI_SERVICE_TOKEN"]
        self.assertEqual(self.client.get("/health").status_code, 503)

    def test_market_weights_and_generation_zero(self):
        result = self.post("forecasts", forecast_body())
        months = result["forecastMonths"]
        self.assertEqual(len(months), 13)
        self.assertEqual(
            months[0],
            {
                "month": "2026-12",
                "estimatedGenerationKwh": 0,
                "estimatedSmpPriceKrwPerKwh": -2,
                "estimatedRecPriceKrwPerRec": 62_500,
            },
        )
        self.assertEqual(months[-1]["month"], "2027-12")
        self.assertEqual(months[-1]["estimatedGenerationKwh"], 0)
        self.assertIn("MARKET_HISTORY_MONTHS:2/3", result["warnings"])

    def test_seasonal_mean_uses_only_complete_same_month_actuals(self):
        body = forecast_body()
        for month, value, status in [
            ("2022-12", 150, "COMPLETE"),
            ("2024-12", 90, "COMPLETE"),
            ("2023-12", 999, "PARTIAL"),
            ("2021-12", None, "COMPLETE"),
        ]:
            body["generationHistory"].append(
                {"month": month, "generationKwh": value, "dataStatus": status}
            )
        result = self.post("forecasts", body)
        self.assertEqual(result["modelVersion"], "seasonal-mean-v1")
        self.assertEqual(
            result["assumptions"]["generationModel"], "HISTORICAL_SAME_MONTH_MEAN"
        )
        months = result["forecastMonths"]
        # Include the measured zero in December 2025, even for the 13th month.
        for i in (0, 12):
            self.assertEqual(months[i]["estimatedGenerationKwh"], 80)
        self.assertEqual(months[1]["estimatedGenerationKwh"], 100)
        self.assertFalse(any("SAME_MONTH" in w for w in result["warnings"]))

    def test_forecast_refuses_incomplete_inputs(self):
        body = forecast_body()
        body["generationHistory"][0]["dataStatus"] = "UNAVAILABLE"
        self.assertEqual(
            self.post("forecasts", body, 503)["code"], "FORECAST_UNAVAILABLE"
        )
        body = forecast_body()
        del body["marketHistory"][0]["tradeVolume"]
        self.post("forecasts", body, 503)
        body = forecast_body()
        body["marketHistory"][0]["month"] = "2026-12"
        self.post("forecasts", body, 422)
        body["marketHistory"][0]["month"] = "2026-11"
        self.post("forecasts", body, 422)
        self.post("forecasts", {**forecast_body(), "horizonMonths": 14}, 422)

    def test_backtest_observes_only_earlier_months(self):
        self.assertEqual(
            backtest({"2025-01": 7, "2023-01": 0, "2024-01": 3}),
            {"mae": 4.25, "rmse": 19.625**0.5},
        )

    def test_region_codes(self):
        for query, code in (("서울", "SEOUL"), ("seoul", "SEOUL"), ("경기도", "GYEONGGI"), ("GYEONGGI", "GYEONGGI")):
            result = self.post("search-conditions", {"query": query})
            self.assertEqual(result["conditions"]["region"], code)
        self.post("search-conditions", {"query": "자유지역"}, 422)

    def test_search(self):
        response = self.post(
            "search-conditions", {"query": "전남 지역에서 예상 배당률 8% 이상인 발전소"}
        )
        self.assertEqual(
            response,
            {
                "conditions": {
                    "region": "JEONNAM",
                    "minDividendYieldPct": 8,
                    "riskLevel": None,
                },
                "sortBy": "DIVIDEND_YIELD",
                "sortDirection": "DESC",
            },
        )
        result = self.post("search-conditions", {"query": "제주 저위험 가격 낮은순"})
        self.assertEqual(result["conditions"]["riskLevel"], "LOW")
        self.assertEqual(result["sortBy"], "PRICE")
        for query in (
            "전남 배당률 8% 이하",
            "제주; DROP TABLE plant",
            "서울 부산",
            " ",
            "전남 가격 5000원",
        ):
            self.assertEqual(
                self.post("search-conditions", {"query": query}, 422)["code"],
                "UNSUPPORTED_SEARCH_CONDITION",
            )

    def test_risk_needs_full_season(self):
        rows = [
            {
                "month": shift("2025-12", i),
                "generationKwh": 1000,
                "smpPriceKrwPerKwh": 125,
                "recPriceKrwPerRec": 70000,
                "distributableIncomeKrw": 100,
            }
            for i in range(12)
        ]
        self.post("risk-analysis", {**PLANT, "monthlyHistory": rows[:2]}, 422)
        result = self.post("risk-analysis", {**PLANT, "monthlyHistory": rows})
        self.assertEqual(result["riskScore"], 0)
        self.assertEqual(result["riskLevel"], "LOW")

    def test_explanation_never_accepts_generated_numbers(self):
        body = analysis_body()
        fallback = self.post("plant-analysis", body)
        self.assertEqual(fallback["status"], "FALLBACK")
        self.assertIn("9.8%", fallback["summary"])
        self.post("plant-analysis", {**body, "accountId": 123}, 422)
        with (
            patch.dict(
                os.environ,
                {
                    "AI_CHAT_COMPLETIONS_URL": "https://example.invalid/chat",
                    "AI_CHAT_MODEL": "model",
                    "AI_CHAT_API_KEY": "test",
                },
            ),
            patch("ai.main.httpx.post") as chat,
        ):
            for content, status in [
                ('{"firstRisk":"SEASONAL","yield":99}', "FALLBACK"),
                ('{"firstRisk":"SEASONAL"}', "COMPLETED"),
            ]:
                chat.return_value.json.return_value = {
                    "choices": [{"message": {"content": content}}]
                }
                response = self.post("plant-analysis", body)
                self.assertEqual(response["status"], status)
                self.assertEqual(response["summary"], fallback["summary"])
            chat.side_effect = httpx.ReadTimeout("timeout")
            self.assertEqual(self.post("plant-analysis", body)["status"], "FALLBACK")
