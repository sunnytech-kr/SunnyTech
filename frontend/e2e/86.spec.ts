import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { example } from "./contract";

for (const width of [360, 390]) {
  test("plant analysis, source data and expiry " + width, async ({ page }) => {
    const jeju = width === 390;
    const id = jeju ? 2 : 1;
    const path = "/plants/" + id;
    const source = "/plants/{plantId}";
    const plant = {
      ...example(source),
      plantId: id,
      name: jeju ? "제주 햇살발전소" : "해남 햇살발전소",
      region: jeju ? "제주" : "전남 해남",
      marketRegion: jeju ? "JEJU" : "MAINLAND",
      validUntilAt: null,
      status: jeju ? "SUSPENDED" : "ACTIVE",
      buyable: !jeju,
    };
    const period = (hour: number) =>
      "2026-08-31T" + String(hour).padStart(2, "0") + ":00:00+09:00";
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/**", async (route) => {
      const url = new URL(route.request().url());
      const query = url.searchParams;
      const endpoint = url.pathname.slice("/api/v1".length);
      if (endpoint === path) return route.fulfill({ json: plant });
      if (endpoint === path + "/photo")
        return route.fulfill(
          jeju
            ? { status: 204 }
            : {
                path: "src/shared/assets/plant-placeholder.jpg",
                contentType: "image/jpeg",
              },
        );
      const contract = endpoint.replace(path, source);
      const data = example(contract);
      if ("plantId" in data) data.plantId = id;
      if (contract.endsWith("/analysis")) {
        Object.assign(data, {
          units: 1,
          horizonMonths: 12,
          estimatedDividendKrw: 980,
          riskLevel: jeju ? "MEDIUM" : "LOW",
          analysisStatus: jeju ? "FALLBACK" : "COMPLETED",
        });
      }
      if (contract.endsWith("/generation")) {
        const hourly = query.get("granularity") === "HOURLY";
        const points = hourly
          ? [0, null, 42, 65, 87, 100]
          : [7600, 8400, 9700, 7800, 9900, 9400];
        data.granularity = query.get("granularity");
        data.dataStatus = hourly ? "PARTIAL" : "COMPLETE";
        data.totalGenerationKwh = hourly ? 294 : 52900;
        data.items = points.map((generationKwh, i) => ({
          period: hourly ? period(7 + i) : "2026-0" + (3 + i),
          generationKwh,
          dataStatus: generationKwh == null ? "UNAVAILABLE" : "COMPLETE",
        }));
      }
      if (contract === "/market/smp") {
        expect(query.get("region")).toBe(plant.marketRegion);
        data.items = [0, null, 91, 101, 115, 120].map((priceKrwPerKwh, i) => ({
          period: period(7 + i),
          priceKrwPerKwh,
        }));
      }
      if (contract === "/market/rec")
        expect(query.get("region")).toBe("NATIONAL");
      await route.fulfill({ json: data });
    });
    const capture = async (name: string) => {
      await expect
        .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
        .toBe(width);
      await fullScreen(
        page,
        "test-results/screens/" + name + "-" + width + ".png",
      );
    };
    await page.goto(path);
    await expect(page.locator("h1")).toHaveText(plant.name);
    const photo = page.locator(".intro .plant-photo img");
    await expect(photo).toHaveAttribute("loading", "lazy");
    await expect(photo).toHaveAttribute("fetchpriority", "auto");
    if (jeju) {
      await expect(photo).toHaveAttribute("src", /plant-placeholder.*\.webp/);
      await expect(page.getByText("예시 이미지")).toBeVisible();
    } else {
      await expect(photo).toHaveAttribute("src", "/api/v1" + path + "/photo");
      await expect(page.getByText("예시 이미지")).toHaveCount(0);
    }
    await expect
      .poll(() => photo.evaluate((img: HTMLImageElement) => img.naturalWidth))
      .toBeGreaterThan(0);
    await expect(page.getByText("9.8%", { exact: true })).toBeVisible();
    await expect(page.locator("main li")).toHaveCount(4);
    const buy = page.getByRole("button", { name: "조각 매수하기" });
    const sell = page.getByRole("button", { name: "매도" });
    await expect(buy).toBeEnabled({ enabled: !jeju });
    await expect(sell).toBeEnabled();
    if (jeju) await expect(page.getByText(/기본 설명/)).toBeVisible();
    await capture("plant");
    await page.getByText("AI 분석 근거 보기", { exact: false }).click();
    await expect(page.getByText("조각당 추정 가치")).toBeVisible();
    await expect(page.locator("main li")).toHaveCount(4);
    await capture("analysis");
    await page.getByText("시간별 실적 보기", { exact: false }).click();
    await expect(page.locator("tbody tr").first().locator("td")).toHaveText([
      "0",
      "0",
    ]);
    await expect(page.locator("tbody tr").nth(1).locator("td")).toHaveText([
      "결측",
      "결측",
    ]);
    await expect(page.getByText("1,900,000원")).toBeVisible();
    await expect(page.getByText("70,000원")).toBeVisible();
    await expect(
      page.getByRole("heading", {
        name: jeju
          ? "시간별 발전량과 제주 전력 가격"
          : "시간별 발전량과 육지 전력 가격",
      }),
    ).toBeVisible();
    await capture("generation");
    Object.assign(plant, { region: "JEJU", marketRegion: null });
    await page.reload();
    await expect(page.getByText(/전력 시장이 등록되지/)).toBeVisible();
    await expect(page.locator("tbody tr").first().locator("td")).toHaveText([
      "0",
    ]);
    await expect(page.getByText("70,000원")).toBeVisible();
    await capture("generation-no-market");
    Object.assign(plant, { validUntilAt: "2001-01-01T00:00:00Z" });
    await page.route("**/api/v1/plants/*/analysis?*", (r) =>
      r.fulfill({ status: 503, json: { code: "FORECAST_UNAVAILABLE" } }),
    );
    await page.getByText("발전소 상세로").click();
    await expect(page.getByText("현재 예측할 수 없어요")).toBeVisible();
    await expect(page.locator("h1")).toHaveText(plant.name);
    await expect(buy).toBeDisabled();
    await expect(sell).toBeDisabled();
  });
}
