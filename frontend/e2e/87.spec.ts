import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { example } from "./contract";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

for (const width of [360, 390]) {
  test("simulation controls and affordability " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/csrf", (r) =>
      r.fulfill({ json: example("/csrf") }),
    );
    await page.route("**/api/v1/plants/1", (r) =>
      r.fulfill({ json: example("/plants/{plantId}") }),
    );
    await page.route("**/api/v1/plants/1/simulation", (r) => {
      const body = r.request().postDataJSON();
      expect(
        Object.keys(body).filter((k) =>
          ["quantity", "investmentAmountKrw"].includes(k),
        ),
      ).toHaveLength(1);
      const ten = body.quantity === 10;
      const amount = body.investmentAmountKrw;
      return r.fulfill({
        json: {
          ...example("/plants/{plantId}/simulation", "post"),
          ...body,
          quantity: amount ? 100 : body.quantity,
          estimatedDividendKrw: amount ? 48000 : ten ? 6400 : 3200,
          estimatedTradingPnlKrw: amount ? 50000 : 0,
          estimatedTotalPnlKrw: amount ? 98000 : ten ? 6400 : 3200,
          estimatedReturnPct: amount ? 9.8 : 6.4,
          investedAmountKrw: amount ?? (ten ? 100000 : 50000),
          affordable: ten ? false : amount ? true : null,
        },
      });
    });
    await page.goto("/plants/1/simulation");
    const header = page.getByRole("banner");
    await expect(header.getByText("닫기")).toHaveCount(0);
    const back = header.getByRole("button", { name: "뒤로 가기" });
    await expect(back.locator("svg")).toHaveAttribute("width", "28");
    const snap = async (label: string) => {
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth),
      ).toBe(width);
      await fullScreen(
        page,
        `test-results/screens/simulation-${label}-${width}.png`,
      );
    };
    await expect(
      page.getByRole("button", { name: "로그인 후 매수 검토" }),
    ).toBeVisible();
    await expect(page.locator("main")).toContainText("3,200원");
    await snap("five");
    await page.getByRole("button", { name: "10조각" }).click();
    await expect(page.getByText("예수금이 부족해요.")).toBeVisible();
    await snap("ten");
    await page.getByRole("button", { name: "금액으로" }).click();
    await page.getByRole("button", { name: "6개월" }).click();
    await page.getByLabel("가정 매도가", { exact: false }).fill("10500");
    await page.getByLabel("투자 금액", { exact: false }).fill("1000000");
    await expect(page.getByText("9.80%")).toBeVisible();
    await snap("amount");
  });
}
