import { expect, test } from "@playwright/test";
import { example } from "./contract";

for (const retry of [false, true]) {
  test(
    "parallel detail and shared analysis " +
      (retry ? "with retry" : "without retry"),
    async ({ page }) => {
      await page.setViewportSize({ width: retry ? 360 : 390, height: 812 });
      const counts: Record<string, number> = {};
      let release!: () => void;
      const held = new Promise<void>((resolve) => {
        release = resolve;
      });
      await page.route("**/api/v1/plants/1**", async (route) => {
        const url = new URL(route.request().url());
        const suffix = url.pathname.slice("/api/v1/plants/1".length);
        if (suffix === "/photo") return route.fulfill({ status: 204 });
        const key =
          suffix === "/analysis" &&
          url.searchParams.get("horizonMonths") === "1"
            ? "monthlyForecast"
            : suffix.slice(1) || "detail";
        counts[key] = (counts[key] ?? 0) + 1;
        const data = example("/plants/{plantId}" + suffix);
        data.plantId = 1;
        if (key === "detail") {
          await held;
          data.validUntilAt = null;
        }
        if (key === "analysis" || key === "monthlyForecast") {
          if (key === "analysis" && retry && counts.analysis === 1)
            return route.fulfill({
              status: 503,
              json: { code: "UNAVAILABLE" },
            });
          Object.assign(data, {
            analysisStatus: "COMPLETED",
            units: 1,
            horizonMonths: Number(url.searchParams.get("horizonMonths")),
          });
        }
        return route.fulfill({ json: data });
      });
      try {
        await page.goto("/plants/1", { waitUntil: "domcontentloaded" });
        await expect
          .poll(() => ({ ...counts }))
          .toEqual({ detail: 1, analysis: 1, prices: 1 });
      } finally {
        release();
      }
      if (retry) {
        await expect(
          page.getByText("AI 분석을 불러오지 못했어요"),
        ).toBeVisible();
        await page.getByRole("button", { name: "다시 시도" }).click();
      }
      const link = page.getByText("AI 분석 근거 보기", { exact: false });
      await expect.poll(() => counts.generation).toBe(1);
      await link.click();
      await expect(page.getByText("배당과 기준가 산출 근거")).toBeVisible();
      await page.goBack();
      await expect(link).toBeVisible();
      await page.waitForLoadState("networkidle");
      expect(counts).toEqual({
        detail: 1,
        analysis: retry ? 2 : 1,
        prices: 1,
        generation: 1,
        monthlyForecast: 1,
      });
    },
  );
}
