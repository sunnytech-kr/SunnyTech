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
    "dividends, denied statement, retry and return " + width,
    async ({ page }) => {
      await page.setViewportSize({ width, height: 812 });
      const list = example("dividends");
      const paid = list.items[0];
      const items = [
        {
          ...paid,
          dividendId: 2,
          status: "PENDING",
          paidAt: null,
          paidAmountKrw: null,
          settlementMonth: "2026-12",
        },
        paid,
      ];
      let empty = false;
      await page.route("**/api/v1/members/me", (r) =>
        r.fulfill({ json: example("members/me") }),
      );
      await page.route("**/api/v1/dividends?*", (r) =>
        r.fulfill({
          json: {
            ...list,
            page: 1,
            items: empty ? [] : items,
            totalPages: 2,
            totalElements: 12,
          },
        }),
      );
      await page.route("**/api/v1/dividends/1", (r) =>
        r.fulfill({ json: example("dividends/{dividendId}") }),
      );
      await page.route(
        "**/api/v1/dividends/1",
        (r) => r.fulfill({ status: 404, json: { code: "DIVIDEND_NOT_FOUND" } }),
        { times: 1 },
      );
      await page.goto("/dividends?page=1");
      await expect(page.getByText("지급 예정")).toBeVisible();
      const paidCard = page.getByRole("link", { name: /지급 완료/ });
      await expect(paidCard).toBeVisible();
      await expect(page.getByText(/지급 완료 1건/)).toBeVisible();
      await fullScreen(
        page,
        "test-results/screens/dividends-" + width + ".png",
      );
      await paidCard.click();
      await expect(page.getByRole("alert")).toContainText("접근할 수 없는");
      await page.getByRole("button", { name: "다시 시도" }).click();
      await expect(page.getByText("5,184,000 조각·초")).toBeVisible();
      await expect(
        page.getByText("1,200원", { exact: true }).first(),
      ).toBeVisible();
      await expect
        .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
        .toBe(width);
      await fullScreen(
        page,
        "test-results/screens/dividend-detail-" + width + ".png",
      );
      await page.getByRole("button", { name: "배당 목록으로" }).click();
      await expect(page).toHaveURL(/dividends\?page=1$/);
      await expect(paidCard).toBeVisible();
      empty = true;
      await page.reload();
      await expect(page.getByText("확정된 배당 내역이 없어요")).toBeVisible();
    },
  );
}
