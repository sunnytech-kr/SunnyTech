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
            monthlyTotals: empty
              ? []
              : [
                  { month: "2026-04", paidAmountKrw: 1200, count: 1 },
                  { month: "2025-09", paidAmountKrw: 3000, count: 2 },
                  { month: "2025-02", paidAmountKrw: 4100, count: 3 },
                ],
            items: empty ? [] : items,
            totalPages: 2,
            totalElements: 12,
          },
        }),
      );
      await page.route("**/api/v1/dividends/1", (r) =>
        r.fulfill({
          json: {
            ...example("dividends/{dividendId}"),
            accountingAdjustmentKrw: -2e-12,
          },
        }),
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
      const year = page.getByLabel("지급 연도");
      await year.selectOption("2025");
      await expect(page.locator(".paid strong")).toHaveText("7,100원");
      await page.getByRole("button", { name: "이전", exact: true }).click();
      await expect(page).toHaveURL(/page=0/);
      await expect(year).toHaveValue("2025");
      await expect(page.locator(".paid")).toContainText("지급 완료 5건");
      await page.goBack();
      await expect(page).toHaveURL(/page=1/);
      await expect(year).toHaveValue("2025");
      await paidCard.click();
      await expect(page.getByRole("alert")).toContainText("접근할 수 없는");
      await page.getByRole("button", { name: "다시 시도" }).click();
      await expect(page.getByText("5,184,000 조각·초")).toBeVisible();
      await expect(
        page
          .locator(".detail-row")
          .filter({ hasText: "회계 조정액" })
          .locator("strong"),
      ).toHaveText("0원");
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

for (const width of [360, 390]) {
  test("배당 마지막 페이지 보정과 상세 복귀 " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    const list = example("dividends");
    let count = 0;
    await page.route("**/api/v1/members/me", (r) =>
      r.fulfill({ json: example("members/me") }),
    );
    await page.route("**/api/v1/dividends/1", (r) =>
      r.fulfill({ json: example("dividends/{dividendId}") }),
    );
    await page.route("**/api/v1/dividends?*", (r) => {
      const index = Number(new URL(r.request().url()).searchParams.get("page"));
      expect(index).toBeGreaterThanOrEqual(0);
      expect(index).toBeLessThanOrEqual(2147483647);
      const rows = Array.from({ length: count }, (_, i) => ({
        ...list.items[0],
        dividendId: count - i,
      }));
      return r.fulfill({
        json: {
          ...list,
          items: rows.slice(index * 10, index * 10 + 10),
          page: index,
          totalElements: count,
          totalPages: Math.ceil(count / 10),
          hasNext: (index + 1) * 10 < count,
        },
      });
    });
    const empty = page.getByText("확정된 배당 내역이 없어요");
    const paid = page.getByRole("link", { name: /지급 완료/ });
    for (count of [0, 1, 11]) {
      const url = count === 11 ? /\/dividends\?page=1$/ : /\/dividends$/;
      await page.goto("/dividends?page=2");
      await expect(page).toHaveURL(url);
      await expect(count ? paid : empty).toBeVisible();
      await page.reload();
      await expect(count ? paid : empty).toBeVisible();
      if (count === 11) await expect(page.getByText("2 / 2")).toBeVisible();
      else
        await expect(
          page.getByRole("button", { name: "이전", exact: true }),
        ).toHaveCount(0);
      if (count !== 1)
        await fullScreen(
          page,
          "test-results/screens/dividend-" +
            (count ? "last" : "empty") +
            "-" +
            width +
            ".png",
        );
      if (!count) continue;
      await expect(empty).toHaveCount(0);
      await paid.click();
      await page.getByRole("button", { name: "배당 목록으로" }).click();
      await expect(page).toHaveURL(url);
      await expect(paid).toBeVisible();
    }
    for (const value of ["-1", "abc", "1.5"]) {
      await page.goto("/dividends?page=" + value);
      await expect(page).toHaveURL(/\/dividends$/);
      await expect(page.getByText("1 / 2")).toBeVisible();
    }
    await page.goto("/dividends?page=999999999999999999999");
    await expect(page).toHaveURL(/\/dividends\?page=1$/);
    await expect(page.getByText("2 / 2")).toBeVisible();
  });
}
