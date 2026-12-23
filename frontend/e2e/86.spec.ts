import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { example } from "./contract";

for (const width of [320, 360, 390]) {
  test("plant analysis, source data and expiry " + width, async ({ page }) => {
    const jeju = width === 390;
    const report =
      "전력 판매와 REC 판매로 얻는 수익에서 운영비를 뺀 금액이 배당의 기준이 됩니다.\n발전량이나 판매 단가가 달라지면 배당금도 달라질 수 있습니다.";
    const basic =
      "저장된 예측과 현재 기준가격으로 계산한 연간 모의 배당률은 9.8%입니다.";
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
          horizonMonths: Number(query.get("horizonMonths")),
          dataAsOf: plant.dataAsOf,
          estimatedDividendKrw: 980,
          riskLevel: jeju ? "MEDIUM" : "LOW",
          explanation: jeju ? basic : report,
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
          period: hourly
            ? period(7 + i)
            : data.granularity === "DAILY"
              ? "2026-08-" + (26 + i)
              : "2026-0" + (3 + i),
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
    const header = page.getByRole("banner");
    const back = header.getByRole("button", { name: "뒤로 가기" });
    const close = header.getByRole("link", { name: "닫기" });
    await expect(close).toHaveCount(0);
    await expect(back).toHaveCSS("background-color", "rgba(0, 0, 0, 0)");
    await expect(back.locator("svg")).toHaveAttribute("width", "28");
    const area = await back.boundingBox();
    expect(area?.width).toBeGreaterThanOrEqual(44);
    expect(area?.height).toBeGreaterThanOrEqual(44);
    const title = await header.locator("strong").boundingBox();
    expect(title!.x + title!.width / 2).toBeCloseTo(width / 2);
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
    await expect(page.getByText("9.80%", { exact: true })).toBeVisible();
    await expect(page.locator("main li")).toHaveCount(4);
    const buy = page.getByRole("button", { name: "조각 매수하기" });
    const sell = page.getByRole("button", { name: "매도하기" });
    await expect(buy).toBeEnabled({ enabled: !jeju });
    await expect(sell).toBeEnabled();
    const buyBox = await buy.boundingBox();
    const sellBox = await sell.boundingBox();
    expect(buyBox?.width).toBe(sellBox?.width);
    expect(buyBox?.height).toBe(sellBox?.height);
    expect(buyBox?.y).toBe(sellBox?.y);
    expect(await buy.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(
      true,
    );
    const heading = jeju ? "기본 설명" : "AI 발전소 분석 리포트";
    await expect(page.getByRole("heading", { name: heading })).toBeVisible();
    await expect(
      page.getByText(jeju ? basic.replace("9.8%", "9.80%") : report),
    ).toBeVisible();
    await expect(page.getByText(/모의 배당은 예상치/)).toBeVisible();
    if (jeju)
      await expect(page.getByText("AI 발전소 분석 리포트")).toHaveCount(0);
    await expect(page.locator(".legend")).toContainText("1개월 AI 예측");
    await capture("plant");
    const chart = page.getByRole("slider", { name: "발전량" });
    await chart.click();
    await expect(chart.locator("output")).toContainText("kWh");
    await page.getByRole("button", { name: "일별" }).click();
    await expect(page.getByText("일별 수치 확인")).toBeVisible();
    await expect(page.locator(".legend")).not.toContainText("AI 예측");
    await capture("daily");
    await page.getByText("배당 산출 근거 보기", { exact: false }).click();
    await expect(close).toHaveCount(0);
    await expect(back.locator("svg")).toHaveAttribute("width", "28");
    await expect(page.getByText("조각당 추정 가치")).toBeVisible();
    await expect(page.locator("main li")).toHaveCount(4);
    await expect(page.getByRole("heading", { name: heading })).toBeVisible();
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
    await expect(chart.locator("i.missing")).toHaveCount(1);
    await chart.press("ArrowRight");
    await expect(chart.locator("output")).toContainText("결측");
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

test("direct plant entry returns to the catalog", async ({ page }) => {
  await page.route("**/api/v1/**", (r) => r.fulfill({ status: 404 }));
  await page.goto("/plants/1");
  await page.getByRole("button", { name: "뒤로 가기" }).click();
  await expect(page).toHaveURL("/");
});
