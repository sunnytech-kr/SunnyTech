import { fullScreen } from "./screen";
import { test, expect, type Page } from "@playwright/test";
import { example } from "./contract";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

test.beforeEach(async ({ page }) => {
  await page.route("**/api/v1/accounts/me", (r) =>
    r.fulfill({ json: example("/accounts/me") }),
  );
  await page.route("**/api/v1/accounts/me/transactions**", (r) =>
    r.fulfill({ json: example("/accounts/me/transactions") }),
  );
});
async function capture(page: Page, screen: string, width: number) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBe(width);
  await fullScreen(
    page,
    "test-results/screens/" + screen + "-" + width + ".png",
  );
}

for (const width of [360, 390]) {
  test("mobile " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/members/me", (r) =>
      r.fulfill({
        json: { memberId: 1, email: "demo@example.com", role: "USER" },
      }),
    );
    for (const path of [
      "/portfolio",
      "/portfolio/holdings",
      "/dividends",
      "/trades",
      "/plants/1/analysis",
      "/plants/1/generation",
      "/plants/1/prices",
    ]) {
      await page.route("**/api/v1" + path + "**", async (r) => {
        if (new URL(r.request().url()).pathname !== "/api/v1" + path)
          return r.fallback();
        return r.fulfill({
          json: example(path.replace("/plants/1/", "/plants/{plantId}/")),
        });
      });
    }
    const listing = example("/plants");
    listing.items[0].name = "해남 햇살발전소";
    listing.page = 2;
    listing.totalPages = 3;
    listing.totalElements = 41;
    await page.route(/\/api\/v1\/plants(\?.*)?$/, (r) =>
      r.fulfill({ json: listing }),
    );
    await page.route("**/api/v1/plants/1", (r) =>
      r.fulfill({
        json: {
          ...example("/plants/{plantId}"),
          validUntilAt: null,
          name: "해남 햇살발전소",
        },
      }),
    );
    await page.goto("/?page=2");
    const selected = page.locator('nav [aria-current="page"]');
    await expect(selected).toHaveText("상품");
    await expect(page.locator("nav a")).toHaveText([
      "상품",
      "내 조각",
      "배당",
      "계정",
    ]);
    await page
      .locator("header img")
      .evaluate((img: HTMLImageElement) => img.decode());
    await expect(page.getByText("해남 햇살발전소").first()).toBeVisible();
    await capture(page, "home", width);
    for (const link of await page.locator("nav a").all()) {
      const rect = await link.boundingBox();
      expect(rect?.width).toBeGreaterThanOrEqual(44);
      expect(rect?.height).toBeGreaterThanOrEqual(44);
    }
    await page.getByText("해남 햇살발전소").first().click();
    await expect(page).toHaveURL(/plants\/1$/);
    await page.reload();
    await expect(selected).toHaveText("상품");
    await expect(page.locator("main")).toContainText("해남 햇살발전소");
    await page.getByRole("button", { name: "조각 매수하기" }).click();
    await expect(page.getByLabel("주문 수량", { exact: true })).toBeVisible();
    await page.goBack();
    await expect(page).toHaveURL(/plants\/1$/);
    await page.goBack();
    await expect(page).toHaveURL(/page=2$/);
    for (const label of ["내 조각", "배당", "계정"]) {
      await page.locator("nav").getByText(label, { exact: true }).click();
      await expect(selected).toHaveText(label);
    }
    await expect(page.getByText("demo@example.com")).toBeVisible();
    await expect(page.locator("main")).toContainText("9,981,200");
    await capture(page, "account", width);
    await page.goto("/missing");
    await expect(page.getByRole("heading")).toHaveText(
      "페이지를 찾을 수 없습니다",
    );
    await capture(page, "not-found", width);
  });

  test("account loading, error and guest retry " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    // Keep the first response pending until the loading frame has been saved.
    let release!: () => void;
    const pending = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route("**/api/v1/members/me", (route) =>
      route.fulfill({ status: 401, json: { code: "UNAUTHORIZED" } }),
    );
    await page.route(
      "**/api/v1/members/me",
      async (route) => {
        await pending;
        await route.fulfill({
          status: 503,
          json: { code: "SERVICE_UNAVAILABLE" },
        });
      },
      { times: 1 },
    );
    try {
      await page.goto("/account");
      await expect(page.getByRole("status")).toContainText("불러오는 중이에요");
      await capture(page, "account-loading", width);
    } finally {
      release();
    }
    await expect(page.getByRole("alert")).toContainText("서버 오류");
    await capture(page, "account-error", width);
    await page.getByRole("button", { name: "다시 시도" }).click();
    await expect(page.getByRole("button", { name: "로그인" })).toBeVisible();
    await expect(page.getByRole("button", { name: "회원가입" })).toBeVisible();
    await expect(page.getByRole("alert")).toHaveCount(0);
    await capture(page, "account-guest", width);
  });

  test("account permission and network errors " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/members/me", (route) =>
      route.abort("internetdisconnected"),
    );
    await page.route(
      "**/api/v1/members/me",
      (route) => route.fulfill({ status: 403, json: { code: "FORBIDDEN" } }),
      { times: 1 },
    );
    await page.goto("/account");
    const alert = page.getByRole("alert");
    await expect(alert).toContainText("접근 권한이 없어요");
    await capture(page, "account-forbidden", width);
    await page.getByRole("button", { name: "다시 시도" }).click();
    await expect(alert).toContainText("네트워크 연결");
    await capture(page, "account-offline", width);
  });

  test("logout only retries on user action " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/members/me", (route) =>
      route.fulfill({
        json: { memberId: 1, email: "demo@example.com", role: "USER" },
      }),
    );
    await page.route("**/api/v1/csrf", (route) =>
      route.fulfill({
        json: { headerName: "X-CSRF-TOKEN", token: "example-csrf-token" },
      }),
    );
    let attempts = 0;
    await page.route("**/api/v1/sessions/current", async (route) => {
      expect(route.request().method()).toBe("DELETE");
      expect(route.request().headers()["x-csrf-token"]).toBe(
        "example-csrf-token",
      );
      attempts++;
      if (attempts === 1)
        await route.fulfill({
          status: 503,
          json: { code: "SERVICE_UNAVAILABLE" },
        });
      else await route.fulfill({ status: 204 });
    });
    await page.goto("/account");
    const logout = page.getByRole("button", { name: "로그아웃" });
    await logout.click();
    await expect(page.getByRole("alert")).toContainText(
      "로그아웃을 확인하지 못했어요",
    );
    await capture(page, "account-logout-error", width);
    expect(attempts).toBe(1);
    await logout.click();
    await expect(page.getByRole("button", { name: "로그인" })).toBeVisible();
    await expect(page.getByText("demo@example.com")).toHaveCount(0);
    expect(attempts).toBe(2);
  });
}
test("admin session checks", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.route("**/api/v1/admin/plants**", (r) =>
    r.fulfill({ json: example("/admin/plants") }),
  );
  let role = "guest";
  await page.route("**/api/v1/members/me", (r) =>
    role === "guest"
      ? r.fulfill({ status: 401 })
      : r.fulfill({ json: { memberId: 1, email: "demo@example.com", role } }),
  );
  await page.goto("/admin");
  await expect(page).toHaveURL(/login\?redirect=/);
  role = "USER";
  await page.goto("/admin");
  await expect(page).toHaveURL(/forbidden$/);
  role = "ADMIN";
  await page.goto("/admin");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(
    "조각 발행 관리",
  );
  await page.reload();
  await expect(
    page.getByRole("navigation", { name: "관리자 메뉴" }),
  ).toBeVisible();
  await expect(page.getByRole("navigation", { name: "주요 메뉴" })).toHaveCount(
    0,
  );
  await expect(page.locator("main")).toContainText("제주 햇살발전소");
  await page.screenshot({ path: "test-results/screens/admin-1440.png" });
});
