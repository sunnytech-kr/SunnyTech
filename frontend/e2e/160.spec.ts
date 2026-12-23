import { test, expect } from "@playwright/test";
import { example } from "./contract";
for (const [width, height] of [
  [320, 568],
  [360, 800],
  [390, 844],
  [844, 390],
]) {
  test("mobile controls " + width, async ({ page }) => {
    await page.setViewportSize({ width, height });
    let orders = 0;
    const capture = async (name: string) => {
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth),
      ).toBe(width);
      await page.screenshot({
        path: "test-results/screens/160-" + name + "-" + width + ".png",
      });
    };
    await page.route("**/api/v1/**", (route) => {
      const request = route.request();
      const path = new URL(request.url()).pathname.slice("/api/v1".length);
      const send = (json: unknown) => route.fulfill({ json });
      switch (path) {
        case "/members/me":
          return send({ memberId: 1, role: "USER", email: "demo@example.com" });
        case "/csrf":
          return send({ headerName: "X-CSRF-TOKEN", token: "sample" });
        case "/accounts/me":
          return send({ availableCashKrw: 10000000 });
        case "/portfolio/holdings":
          return send({ items: [] });
        case "/plants":
          return send(example(path));
        case "/plants/1":
          return send({
            ...example("/plants/{plantId}"),
            plantId: 1,
            unitPriceKrw: 10000,
            availableUnits: 15000,
            priceVersion: "v12",
            status: "ACTIVE",
            buyable: true,
            redeemable: true,
            validUntilAt: null,
          });
        case "/plants/1/photo":
          return route.fulfill({ status: 204 });
        case "/plants/1/analysis":
          return route.fulfill({
            status: 503,
            json: { code: "FORECAST_UNAVAILABLE" },
          });
        case "/plants/1/prices":
        case "/plants/1/generation":
          return send(example(path.replace("/1", "/{plantId}")));
        case "/trades":
          if (request.method() === "POST") {
            orders++;
            expect(request.postDataJSON()).toEqual({
              plantId: 1,
              quantity: 995,
              side: "BUY",
              priceVersion: "v12",
            });
            return route.fulfill({
              status: 201,
              json: {
                ...request.postDataJSON(),
                tradeId: 1,
                status: "COMPLETED",
                unitPriceKrw: 10000,
                amountKrw: 9950000,
                remainingCashKrw: 50000,
                holdingQuantity: 995,
              },
            });
          }
          return send({ items: [] });
        default:
          return route.fulfill({ status: 404, json: { code: "NOT_FOUND" } });
      }
    });
    await page.goto("/");
    const search = page.getByRole("searchbox");
    const field = page.locator(".field");
    await field.scrollIntoViewIfNeeded();
    const h = await field.evaluate((el) => el.clientHeight);
    for (const y of [2, h - 2]) {
      await search.blur();
      await field.click({ position: { x: 10, y } });
      await expect(search).toBeFocused();
    }
    await capture("search");
    await page.goto("/plants/1");
    await expect(page.getByText("현재 예측할 수 없어요")).toBeVisible();
    const retry = page.getByRole("button", { name: "다시 시도" }).first();
    await retry.evaluate((e) => e.scrollIntoView({ block: "center" }));
    await retry.click({ trial: true });
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    const aside = page.locator("aside");
    await expect(aside).toBeInViewport({ ratio: 1 });
    if (height <= 600)
      expect(
        await aside.evaluate(
          (e) => innerHeight - e.getBoundingClientRect().top,
        ),
      ).toBeLessThan(160);
    await capture("detail");
    await page.getByRole("button", { name: "조각 매수하기" }).click();
    const input = page.getByLabel("주문 수량", { exact: true });
    for (const value of ["123456789", "1234567890123456", "995"]) {
      await input.fill(value);
      await expect(input).toHaveCSS("height", "48px");
      expect(
        await input.evaluate((el) => el.scrollWidth <= el.clientWidth),
      ).toBe(true);
    }
    const review = page.getByRole("button", { name: "매수 주문 확인" });
    await review.click();
    const sheet = page.getByRole("dialog");
    await expect(sheet).toContainText("995조각");
    const confirm = sheet.getByRole("button", { name: "모의 매수 확정" });
    await expect(confirm).toHaveCSS("height", "52px");
    expect(await sheet.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(
      true,
    );
    await capture("confirm");
    await sheet.getByRole("button", { name: "취소" }).click();
    expect(orders).toBe(0);
    await review.click();
    await confirm.click();
    await expect(page.getByText("매수가 완료됐어요")).toBeVisible();
    expect(orders).toBe(1);
  });
}
