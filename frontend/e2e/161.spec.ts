import { test, expect } from "@playwright/test";
import { example } from "./contract";
import { fullScreen } from "./screen";

for (const adjustment of [-0.4, -2e-12, 0, 0.4, null]) {
  test("dividend statement adjustment " + adjustment, async ({ page }) => {
    const skipped = adjustment === -0.4;
    const width = skipped ? 360 : 390;
    await page.setViewportSize({ width, height: 812 });
    const data = {
      ...example("/dividends/{dividendId}"),
      rawPnlNumerator: adjustment === null ? null : skipped ? "0" : "1200",
      rawPnlDenominator: adjustment === null ? null : "1",
      accountingAdjustmentKrw: adjustment,
      allocatedPnlKrw: skipped ? -0.4 : 1200 + (adjustment ?? 0),
      ...(skipped
        ? {
            status: "SKIPPED",
            paidAt: null,
            paidAmountKrw: null,
            scheduledAmountKrw: 0,
          }
        : {}),
      ...(adjustment === null || skipped
        ? {
            payoutNumerator: skipped ? "0" : null,
            payoutDenominator: skipped ? "1" : null,
          }
        : {}),
    };
    await page.route("**/api/v1/members/me", (r) =>
      r.fulfill({ json: example("/members/me") }),
    );
    await page.route("**/api/v1/dividends/1", (r) => r.fulfill({ json: data }));
    await page.goto("/dividends/1");
    const row = (label: string) =>
      page.locator(".detail-row").filter({ hasText: label }).locator("strong");
    await expect(row("실지급액")).toHaveText(skipped ? "—" : "1,200원");
    if (adjustment === null) {
      await expect(row("회계 조정액")).toHaveCount(0);
      await expect(row("조정 전 손익")).toHaveCount(0);
      await expect(row("배분 손익")).toHaveText("1,200원");
      return;
    }
    await expect(row("조정 전 손익")).toHaveText(skipped ? "0원" : "1,200원");
    const tiny = adjustment === -2e-12;
    await expect(row("회계 조정액")).toHaveText(
      tiny ? "0원" : adjustment + "원",
    );
    if (tiny) await expect(page.getByText(/음수 조정액/)).toHaveCount(0);
    await expect(row("조정 후 배분 손익")).toHaveText(
      skipped ? "-0.4원" : adjustment === 0.4 ? "1,200.4원" : "1,200원",
    );
    if (skipped) {
      await expect(page.getByText(/차감된 금액이 없어요/)).toBeVisible();
      await expect(page.getByText(/월 매출을 원 단위로 반올림/)).toBeVisible();
    }
    if (adjustment && !tiny)
      await fullScreen(
        page,
        "test-results/screens/dividend-adjustment-" + width + ".png",
      );
  });
}
