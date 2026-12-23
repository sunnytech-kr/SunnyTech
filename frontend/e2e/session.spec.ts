import { test, expect } from "@playwright/test";
import { example } from "./contract";

for (const change of ["login", "logout"]) {
  test(
    "initial protected navigation during cross-tab " + change,
    async ({ page, context }) => {
      const target = "/dividends?from=account#summary";
      const other = await context.newPage();
      await other.route("**/sender", (r) =>
        r.fulfill({ contentType: "text/html", body: "<title>sender</title>" }),
      );
      await other.goto("/sender");
      let calls = 0;
      let release!: () => void;
      const held = new Promise<void>((resolve) => {
        release = resolve;
      });
      await page.route("**/api/v1/members/me", async (route) => {
        const first = ++calls === 1;
        if (first) await held;
        const guest = first ? change === "login" : change === "logout";
        return guest
          ? route.fulfill({ status: 401 })
          : route.fulfill({ json: example("/members/me") });
      });
      await page.route("**/api/v1/dividends?*", (r) =>
        r.fulfill({ json: { items: [], totalPages: 0, hasNext: false } }),
      );
      try {
        await page.goto(target, { waitUntil: "domcontentloaded" });
        await expect.poll(() => calls).toBe(1);
        await other.evaluate(() => {
          const channel = new BroadcastChannel("sunnytech-session");
          channel.postMessage("changed");
          channel.close();
        });
        await expect.poll(() => calls).toBeGreaterThan(1);
      } finally {
        release();
      }
      if (change === "logout") {
        await expect(page).toHaveURL(
          (url) =>
            url.pathname === "/login" &&
            url.searchParams.get("redirect") === target,
        );
        await expect(page.locator("input[type=email]")).toBeVisible();
      } else {
        await expect(page.getByText("확정된 배당 내역이 없어요")).toBeVisible();
        await expect(page).toHaveURL(target);
      }
    },
  );
}

for (const width of [360, 390]) {
  test(
    "session updates across tabs and after filtered home reload " + width,
    async ({ page, context }) => {
      await page.setViewportSize({ width, height: 812 });
      const first = example("/members/me");
      const second = { ...first, memberId: 2, email: "next@example.com" };
      let active = first;
      let orders = 0;
      await context.route("**/api/v1/**", async (route) => {
        const path = new URL(route.request().url()).pathname.slice(
          "/api/v1".length,
        );
        switch (path) {
          case "/sessions/current":
            active = null;
            return route.fulfill({ status: 204 });
          case "/sessions":
            active =
              route.request().postDataJSON().email === first.email
                ? first
                : second;
            return route.fulfill({ json: active });
          case "/members/me":
            return active
              ? route.fulfill({ json: active })
              : route.fulfill({ status: 401 });
          case "/accounts/me":
            return route.fulfill({
              json: {
                ...example(path),
                availableCashKrw: active === first ? 9981200 : 200,
              },
            });
          case "/accounts/me/transactions":
            return route.fulfill({
              json:
                active === first
                  ? example(path)
                  : { items: [], hasNext: false },
            });
          case "/csrf":
            return route.fulfill({ json: example(path) });
          case "/trades":
            orders++;
            return route.abort();
          case "/plants/1":
            return route.fulfill({
              json: {
                plantId: 1,
                name: "QA",
                priceVersion: "v1",
                unitPriceKrw: 100,
                buyable: true,
                redeemable: true,
                availableUnits: 10,
                validUntilAt: null,
              },
            });
          case "/portfolio/holdings":
            return route.fulfill({ json: { items: [] } });
          case "/plants":
            return route.fulfill({
              json: { items: [], totalElements: 0, totalPages: 0, page: 0 },
            });
          case "/dividends":
            return route.fulfill({
              json: { items: [], totalPages: 0, hasNext: false },
            });
          default:
            return route.fulfill({ status: 404 });
        }
      });
      const other = await context.newPage();
      const protectedTab = await context.newPage();
      await protectedTab.goto("/dividends");
      await expect(
        protectedTab.getByText("확정된 배당 내역이 없어요"),
      ).toBeVisible();
      await page.goto("/account");
      await expect(page.getByText(first.email)).toBeVisible();
      await expect(page.getByText("+1,200원")).toBeVisible();
      await other.goto("/account");
      await other.getByRole("button", { name: "로그아웃" }).click();
      await expect(
        page.getByRole("button", { name: "로그인", exact: true }),
      ).toBeVisible();
      await expect(page.locator("main")).not.toContainText(first.email);
      await expect(page.locator("main")).not.toContainText("9,981,200원");
      await expect(page.locator("main")).not.toContainText("+1,200원");
      await expect(protectedTab).toHaveURL(/login\?redirect=.*dividends/);
      await other.goto("/login?redirect=/account");
      await other.locator("input[type=email]").fill(second.email);
      await other.locator("input[type=password]").fill("example");
      await other.locator("button[type=submit]").click();
      await expect(page.getByText(second.email)).toBeVisible();
      await expect(page.getByText("200원", { exact: true })).toBeVisible();
      await expect(page.locator("main")).not.toContainText("+1,200원");
      await protectedTab.goto("/plants/1/trade?side=BUY");
      await protectedTab
        .getByRole("button", { name: "매수 주문 확인" })
        .click();
      await expect(protectedTab.getByRole("dialog")).toBeVisible();
      await other.goto("/login?redirect=/account");
      await other.locator("input[type=email]").fill(first.email);
      await other.locator("input[type=password]").fill("example");
      await other.locator("button[type=submit]").click();
      await expect(page.getByText(first.email)).toBeVisible();
      await expect(protectedTab.getByRole("dialog")).toBeHidden();
      await expect(protectedTab.getByText(/예수금 9,981,200원/)).toBeVisible();
      expect(orders).toBe(0);
      for (const reload of [false, true]) {
        const member = page.waitForResponse("**/api/v1/members/me");
        if (reload) await page.reload();
        else await page.goto("/?keyword=Perf&sort=PRICE_ASC&region=JEJU");
        expect((await member).status()).toBe(200);
        const header = page.getByRole("banner");
        await expect(header.getByText("모의투자")).toBeVisible();
        await expect(header.getByRole("link")).toHaveCount(1);
      }
      await page.screenshot({
        path: "test-results/screens/session-" + width + ".png",
      });
    },
  );
}
