import { fullScreen } from "./screen";
import { test, expect, type Page } from "@playwright/test";

async function capture(page: Page, screen: string, width: number) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBe(width);
  await fullScreen(page, `test-results/screens/trade-${screen}-${width}.png`);
}
for (const width of [360, 390]) {
  for (const side of ["BUY", "REDEEM"] as const) {
    test(`${side} confirmation and recovery at ${width}`, async ({ page }) => {
      await page.setViewportSize({ width, height: 812 });
      const buy = side === "BUY";
      const label = buy ? "매수" : "매도";
      const quantity = buy ? 5 : 2;
      let price = 10000;
      let cash = 300000;
      let owned = 10;
      let accountReads = 0;
      let positionReads = 0;
      let historyReads = 0;
      const keys: string[] = [];
      await page.route("**/api/v1/**", async (route) => {
        const req = route.request();
        const url = new URL(req.url());
        if (url.pathname.endsWith("/photo"))
          return route.fulfill({ status: 204 });
        const path = url.pathname.slice("/api/v1".length);
        if (path === "/members/me")
          return route.fulfill({
            json: { memberId: 1, role: "USER", email: "demo@example.com" },
          });
        if (path === "/csrf")
          return route.fulfill({
            json: { headerName: "X-CSRF-TOKEN", token: "example-csrf-token" },
          });
        if (path === "/accounts/me") {
          accountReads++;
          return route.fulfill({
            json: {
              accountId: 1,
              currency: "KRW",
              initialCashKrw: 10000000,
              availableCashKrw: cash,
            },
          });
        }
        if (path === "/portfolio/holdings") {
          positionReads++;
          return route.fulfill({
            json: { items: [{ plantId: 1, quantity: owned }] },
          });
        }
        const priceVersion = price === 10000 ? "v12" : "v13";
        if (path === "/plants/1")
          return route.fulfill({
            json: {
              plantId: 1,
              name: "해남 햇살발전소",
              priceVersion,
              unitPriceKrw: price,
              buyable: buy,
              redeemable: true,
              availableUnits: 15000,
              validUntilAt: null,
            },
          });
        if (path !== "/trades") return route.abort();
        if (req.method() === "GET") {
          historyReads++;
          return route.fulfill({
            json: {
              items: [{ quantity, executedAt: "2026-12-02T10:00:00+09:00" }],
            },
          });
        }
        expect(req.method()).toBe("POST");
        expect(req.headers()["x-csrf-token"]).toBe("example-csrf-token");
        const key = req.headers()["idempotency-key"];
        expect(key).toBeTruthy();
        keys.push(key);
        const body = { plantId: 1, quantity, side, priceVersion };
        expect(req.postDataJSON()).toEqual(body);
        if (keys.length === 1 && buy) {
          price = 10500;
          return route.fulfill({
            status: 409,
            json: { code: "PRICE_VERSION_MISMATCH" },
          });
        }
        if (buy || keys.length === 1) {
          cash += (buy ? -1 : 1) * quantity * price;
          owned += buy ? quantity : -quantity;
          if (!buy) return route.abort("connectionreset");
        }
        return route.fulfill({
          status: buy ? 201 : 200,
          json: {
            ...body,
            tradeId: 1,
            status: "COMPLETED",
            unitPriceKrw: price,
            amountKrw: quantity * price,
            remainingCashKrw: cash,
            holdingQuantity: owned,
          },
        });
      });
      await page.goto(`/plants/1/trade?side=${side}`);
      const input = page.getByLabel("주문 수량", { exact: true });
      await input.fill(buy ? "31" : "11");
      await expect(page.getByRole("alert")).toContainText(
        buy ? "예수금이 부족" : "보유한 조각이 부족",
      );
      const review = page.getByRole("button", { name: label + " 주문 확인" });
      await expect(review).toBeDisabled();
      await input.fill(String(quantity));
      await expect(review).toBeEnabled();
      await capture(page, side.toLowerCase(), width);
      await review.click();
      const sheet = page.getByRole("dialog");
      await expect(sheet).toContainText(buy ? "250,000원" : "320,000원");
      await capture(page, side.toLowerCase() + "-confirm", width);
      const confirm = sheet.getByRole("button", { name: /확정/ });
      await confirm.click();
      if (buy) {
        await expect(page.getByRole("alert")).toContainText("기준가가 변경");
        await expect(
          page.locator(".card").getByText("52,500원", { exact: true }),
        ).toBeVisible();
        expect(keys).toHaveLength(1);
        await review.click();
        await expect(sheet).toContainText("247,500원");
        await confirm.click();
      } else {
        await expect(sheet).not.toBeVisible();
        await expect(page.getByText(/최근 매도/)).toBeVisible();
        await expect(page.getByText("매도가 완료됐어요")).toHaveCount(0);
        await page.reload();
        await expect(page.getByText(/최근 매도/)).toBeVisible();
        expect(historyReads).toBeGreaterThanOrEqual(2);
        expect(keys).toHaveLength(1);
        await page.getByRole("button", { name: "같은 주문 다시 확인" }).click();
        await sheet.getByRole("button", { name: "같은 주문 재전송" }).click();
      }
      await expect(
        page.getByRole("heading", { name: label + "가 완료됐어요" }),
      ).toBeVisible();
      await expect(
        page.getByText(buy ? "247,500원" : "320,000원", { exact: true }),
      ).toBeVisible();
      await expect
        .poll(() => Math.min(accountReads, positionReads))
        .toBeGreaterThanOrEqual(3);
      expect(keys).toHaveLength(2);
      expect(keys[0] === keys[1]).toBe(!buy);
      await capture(page, side.toLowerCase() + "-done", width);
    });
  }
}
