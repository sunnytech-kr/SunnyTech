import { expect, test } from "@playwright/test";
import { example } from "./contract";
import { noPlantPhoto } from "./plantPhoto";
import { fullScreen } from "./screen";

test.beforeEach(noPlantPhoto);

for (const width of [360, 390]) {
  test(`시뮬레이션 기준가 유지와 갱신 ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/csrf", (r) =>
      r.fulfill({ json: example("/csrf") }),
    );
    await page.route("**/api/v1/plants/1", (r) =>
      r.fulfill({
        json: {
          ...example("/plants/{plantId}"),
          unitPriceKrw: 1000,
          priceVersion: "v1",
          buyable: true,
        },
      }),
    );
    let updated = false;
    await page.route("**/api/v1/plants/1/simulation", (r) => {
      const body = r.request().postDataJSON();
      const currentUnitPriceKrw = updated ? 1200 : 1000;
      const investedAmountKrw = currentUnitPriceKrw * body.quantity;
      const pnl =
        (body.assumedSellPriceKrw - currentUnitPriceKrw) * body.quantity;
      return r.fulfill({
        json: {
          ...example("/plants/{plantId}/simulation", "post"),
          ...body,
          currentUnitPriceKrw,
          priceVersion: updated ? "v2" : "v1",
          investedAmountKrw,
          requestedInvestmentAmountKrw: null,
          unusedAmountKrw: null,
          estimatedDividendKrw: 100,
          estimatedTradingPnlKrw: pnl,
          estimatedTotalPnlKrw: pnl + 100,
          estimatedReturnPct: ((pnl + 100) / investedAmountKrw) * 100,
          estimatedProceedsKrw: investedAmountKrw + pnl + 100,
        },
      });
    });
    await page.goto("/plants/1/simulation");
    const sale = page.getByLabel("가정 매도가", { exact: false });
    const amount = page
      .locator(".detail-row")
      .filter({ hasText: "모의 매입 금액" });
    const notice = page.getByRole("status").filter({ hasText: "기준가" });
    await expect(amount).toContainText("5,000원");
    await expect(page.getByText(/현재 기준가 1,000원/)).toBeVisible();
    await expect(notice).toHaveCount(0);
    updated = true;
    await sale.fill("1500");
    await expect(amount).toContainText("6,000원");
    await expect(page.getByText(/현재 기준가 1,200원/)).toBeVisible();
    await expect(sale).toHaveValue("1500");
    await expect(notice).toContainText("1,000원에서 1,200원으로 변경");
    await expect(
      page.getByRole("button", { name: "매수 조건 확인" }),
    ).toBeVisible();
    await fullScreen(
      page,
      `test-results/screens/simulation-price-change-${width}.png`,
    );

    // The detail can already be stale when the first estimate arrives.
    await page.reload();
    await expect(amount).toContainText("6,000원");
    await expect(page.getByText(/현재 기준가 1,200원/)).toBeVisible();
    await expect(notice).toContainText("1,000원에서 1,200원으로 변경");
    await expect(sale).toHaveValue("1000");
  });
}
