import json
import os
import unittest
from unittest.mock import patch

import httpx
from fastapi.testclient import TestClient

from .forecast import backtest, shift
from .main import LOCAL_CHAT, _reports, app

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
            os.environ,
            {
                "AI_SERVICE_TOKEN": "test",
                "AI_CHAT_COMPLETIONS_URL": "",
                "GMS_KEY": "",
                "GMS_MODEL": "",
            },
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

    def test_analysis_without_credentials(self):
        body = analysis_body()
        with patch("ai.main.httpx.post") as chat:
            fallback = self.post("plant-analysis", body)
            self.assertEqual(fallback["status"], "FALLBACK")
            self.assertIn("9.8%", fallback["summary"])
            self.post("plant-analysis", {**body, "accountId": 123}, 422)
            for url in (
                "https://example.invalid/chat",
                "http://example.invalid/chat",
                LOCAL_CHAT + "?x",
            ):
                with patch.dict(
                    os.environ,
                    {
                        "AI_CHAT_COMPLETIONS_URL": url,
                        "AI_CHAT_MODEL": "model",
                        "AI_CHAT_API_KEY": "",
                    },
                ):
                    self.assertEqual(
                        self.post("plant-analysis", body)["status"], "FALLBACK"
                    )
            chat.assert_not_called()

    def test_gms_key_pins_endpoint_and_uses_only_gms_model(self):
        text = "운영비가 증가하면 배당 가능 소득이 줄어들 수 있습니다."
        for settings, expected in (
            ({}, "gpt-4.1"),
            (
                {
                    "GMS_MODEL": "gpt-4.1-mini",
                    "AI_CHAT_COMPLETIONS_URL": "https://example.invalid/chat",
                    "AI_CHAT_MODEL": "custom",
                    "AI_CHAT_API_KEY": "custom-key",
                },
                "gpt-4.1-mini",
            ),
        ):
            with patch.dict(os.environ, {"GMS_KEY": "test-gms", **settings}), patch(
                "ai.main.httpx.post"
            ) as chat, patch.dict(_reports, clear=True):
                chat.return_value.json.return_value = {
                    "choices": [{"message": {"content": json.dumps({"summary": text})}}]
                }
                result = self.post("plant-analysis", analysis_body())
                self.assertEqual(result["status"], "COMPLETED")
                chat.assert_called_once()
                self.assertEqual(
                    chat.call_args.args[0],
                    "https://gms.ssafy.io/gmsapi/api.openai.com/v1/chat/completions",
                )
                call = chat.call_args.kwargs
                self.assertFalse(call["follow_redirects"])
                self.assertEqual(call["headers"], {"Authorization": "Bearer test-gms"})
                self.assertEqual(call["json"]["model"], expected)
                self.assertNotIn("test-gms", json.dumps(call["json"]))

    def test_analysis_exposes_validated_text_and_reuses_only_matching_inputs(self):
        body = analysis_body()
        text = "예상보다 운영비가 늘면 배당 가능 소득이 줄어들 수 있습니다."
        for endpoint, key in (
            ("https://example.invalid/chat", "test"),
            (LOCAL_CHAT, ""),
            (LOCAL_CHAT, "private"),
        ):
            with patch.dict(
                os.environ,
                {
                    "AI_CHAT_COMPLETIONS_URL": endpoint,
                    "AI_CHAT_MODEL": "model",
                    "AI_CHAT_API_KEY": key,
                },
            ), patch("ai.main.httpx.post") as chat, patch.dict(_reports, clear=True):
                chat.return_value.json.return_value = {
                    "choices": [{"message": {"content": json.dumps({"summary": text})}}]
                }
                result = self.post("plant-analysis", body)
                self.assertEqual(result["status"], "COMPLETED")
                self.assertIn(text, result["summary"])
                self.assertIn("9.8%", result["summary"])
                self.assertLessEqual(len(result["summary"]), 500)
                call = chat.call_args.kwargs
                self.assertEqual(
                    call["headers"],
                    {} if endpoint == LOCAL_CHAT else {"Authorization": "Bearer test"},
                )
                facts = json.loads(call["json"]["messages"][1]["content"])
                self.assertEqual(
                    set(facts),
                    {
                        "forecastAnnualGenerationKwh",
                        "estimatedAnnualRevenueKrw",
                        "annualOperatingCostKrw",
                        "estimatedAnnualDistributableIncomeKrw",
                        "assumptions",
                    },
                )
                self.assertEqual(facts["annualOperatingCostKrw"], 4400000)
                next_result = self.post(
                    "plant-analysis", {**body, "expectedAnnualDividendYieldPct": 7}
                )
                self.assertIn("7%", next_result["summary"])
                chat.assert_called_once()
                changed = self.post(
                    "plant-analysis", {**body, "annualOperatingCostKrw": 25000000}
                )
                self.assertIn("넘지 않습니다", changed["summary"])
                self.assertEqual(chat.call_count, 2)

    def test_report_handles_gms_explanations_in_one_call(self):
        for text in (
            "운영비가 예상보다 늘어나면 전체 비용이 증가해 배당 가능 소득이 줄어들 수 있습니다.",
            "발전량이 예상보다 적으면 전력 판매 수입이 줄어 배당 가능 소득이 줄어들 수 있습니다.",
            "전력 판매 단가가 하락하면 매출이 감소해 배당 가능 소득이 줄어들 수 있습니다.",
        ):
            with self.subTest(text=text), patch.dict(
                os.environ, {"GMS_KEY": "test-gms"}
            ), patch("ai.main.httpx.post") as chat, patch.dict(_reports, clear=True):
                chat.return_value.json.return_value = {
                    "choices": [{"message": {"content": json.dumps({"summary": text})}}]
                }
                result = self.post("plant-analysis", analysis_body())
                self.assertEqual(result["status"], "COMPLETED")
                self.assertIn(text, result["summary"])
                self.assertIn("9.8%", result["summary"])
                chat.assert_called_once()

    def test_analysis_rejects_unsafe_or_invalid_reports(self):
        with patch.dict(
            os.environ,
            {
                "AI_CHAT_COMPLETIONS_URL": "https://example.invalid/chat",
                "AI_CHAT_MODEL": "model",
                "AI_CHAT_API_KEY": "test",
            },
        ), patch("ai.main.httpx.post") as chat, patch.dict(_reports, clear=True):
            for text in (
                "운영비가 예상보다 늘어나면 매출이 감소해 배당 가능 소득이 줄어들 수 있습니다.",
                "발전량이 감소하면 전체 비용이 증가해 배당 가능 소득이 줄어들 수 있습니다.",
                "운영비가 줄어들면 배당 가능 소득이 줄어들 수 있습니다.",
                "운영비가 증가하면 매도를 추천해 배당 가능 소득이 줄어들 수 있습니다.",
                "발전량이 예상보다 적으면 배당금이 증가할 수 있습니다.",
                "발전량이 늘면 배당률이 42%까지 오를 수 있습니다.",
                "발전량이 늘면 배당금을 보장할 수 있습니다.",
                "배당이 늘면 발전량이 많아 매수를 추천할 수 있습니다.",
                "봄에는 발전량이 커지면 배당이 증가할 수 있습니다.",
                "운영비가 크면 배당이 줄어들 수 있습니다." * 15,
                "<script>alert(1)</script>",
            ):
                _reports.clear()
                chat.return_value.json.return_value = {
                    "choices": [{"message": {"content": json.dumps({"summary": text})}}]
                }
                result = self.post("plant-analysis", analysis_body())
                self.assertEqual(result["status"], "FALLBACK")
                self.assertIn("9.8%", result["summary"])
                self.assertNotIn(text, result["summary"])
            _reports.clear()
            chat.side_effect = httpx.ReadTimeout("timeout")
            self.assertEqual(
                self.post("plant-analysis", analysis_body())["status"], "FALLBACK"
            )
