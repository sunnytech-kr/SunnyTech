import { fullScreen } from "./screen";
import { readFileSync } from "node:fs";
import { test, expect } from "@playwright/test";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

const { paths } = JSON.parse(readFileSync("../docs/openapi.yaml", "utf8"));
const example = (path: string) =>
  paths["/api/v1/" + path].get.responses[200].content["application/json"]
    .example;
for (const width of [360, 390]) {
  test(
    "portfolio, refreshed holdings and first purchase " + width,
    async ({ page }) => {
      await page.setViewportSize({ width, height: 812 });
      let empty = false;
      await page.route("**/api/v1/members/me", (r) =>
        r.fulfill({ json: example("members/me") }),
      );
      await page.route("**/api/v1/portfolio", (r) =>
        r.fulfill({
          json: empty
            ? {
                ...example("portfolio"),
                availableCashKrw: 10000000,
                totalHoldingValueKrw: 0,
                totalAssetsKrw: 10000000,
                paidDividendsKrw: 0,
                unrealizedPnlKrw: 0,
                totalPnlKrw: 0,
                totalReturnPct: 0,
              }
            : example("portfolio"),
        }),
      );
      await page.route("**/api/v1/portfolio/holdings", (r) =>
        r.fulfill({
          json: empty ? { items: [] } : example("portfolio/holdings"),
        }),
      );
      await page.route("**/api/v1/trades?*", (r) =>
        r.fulfill({
          json: empty ? { items: [], hasNext: false } : example("trades"),
        }),
      );
      await page.goto("/portfolio");
      await expect(page.getByText("-400원 (-2%)")).toBeVisible();
      await expect(page.getByText("500원", { exact: true })).toBeVisible();
      await expect(
        page.getByRole("link", { name: "써니솔라 1호" }),
      ).toHaveAttribute("href", "/plants/1");
      for (const [name, side] of [
        ["매수하기", "BUY"],
        ["매도하기", "REDEEM"],
      ]) {
        await expect(page.getByRole("link", { name })).toHaveAttribute(
          "href",
          "/plants/1/trade?side=" + side,
        );
      }
      await expect
        .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
        .toBe(width);
      await fullScreen(
        page,
        "test-results/screens/portfolio-" + width + ".png",
      );
      empty = true;
      await page.reload();
      await expect(page.getByText("첫 투자를 시작해요")).toBeVisible();
      await expect(
        page.getByRole("link", { name: "투자상품 둘러보기" }),
      ).toHaveAttribute("href", "/");
      await fullScreen(
        page,
        "test-results/screens/portfolio-empty-" + width + ".png",
      );
    },
  );
}
