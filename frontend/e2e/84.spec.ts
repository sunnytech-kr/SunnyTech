import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { example } from "./contract";

for (const width of [360, 390]) {
  test(
    "signup, explicit login, return to account and logout " + width,
    async ({ page }) => {
      await page.setViewportSize({ width, height: 812 });
      async function capture(screen: string) {
        expect(
          await page.evaluate(() => document.documentElement.scrollWidth),
        ).toBe(width);
        await fullScreen(
          page,
          "test-results/screens/" + screen + "-" + width + ".png",
        );
      }
      await page.route("**/api/v1/csrf", (r) =>
        r.fulfill({ json: example("/csrf") }),
      );
      let registered = false;
      let signedIn = false;
      await page.route("**/api/v1/members", (r) => {
        expect(r.request().method()).toBe("POST");
        expect(r.request().headers()["x-csrf-token"]).toBe(
          example("/csrf").token,
        );
        const { email } = r.request().postDataJSON();
        if (email === "existing@example.com")
          return r.fulfill({
            status: 409,
            json: example("/members", "post", 409),
          });
        registered = true;
        return r.fulfill({
          status: 201,
          json: example("/members", "post", 201),
        });
      });
      await page.route("**/api/v1/sessions", (r) => {
        expect(registered).toBe(true);
        expect(r.request().headers()["x-csrf-token"]).toBe(
          example("/csrf").token,
        );
        signedIn = true;
        return r.fulfill({ json: example("/sessions", "post") });
      });
      await page.route("**/api/v1/members/me", (r) =>
        signedIn
          ? r.fulfill({ json: example("/members/me") })
          : r.fulfill({ status: 401 }),
      );
      await page.route("**/api/v1/accounts/me", (r) =>
        r.fulfill({ json: example("/accounts/me") }),
      );
      await page.route("**/api/v1/accounts/me/transactions**", (r) =>
        r.fulfill({ json: example("/accounts/me/transactions") }),
      );
      await page.route("**/api/v1/sessions/current", (r) => {
        signedIn = false;
        return r.fulfill({ status: 204 });
      });
      await page.goto("/login?redirect=%2Faccount");
      const button = (name: string) =>
        page.getByRole("button", { name, exact: true });
      const email = page.getByLabel("이메일", { exact: true });
      const password = page.getByLabel("비밀번호", { exact: true });
      await expect(button("로그인")).toBeVisible();
      await capture("login");
      await button("이메일로 회원가입").click();
      await expect(
        page.getByRole("heading", { name: "회원가입", exact: true }),
      ).toBeVisible();
      await email.fill("existing@example.com");
      await password.fill("Example123!");
      await button("모의투자 계정 만들기").click();
      await expect(page.getByRole("alert")).toContainText("일치하지");
      await page
        .getByLabel("비밀번호 확인", { exact: true })
        .fill("Example123!");
      await button("모의투자 계정 만들기").click();
      await expect(page.getByRole("alert")).toContainText("이미 가입");
      await capture("signup");
      await email.fill("demo@example.com");
      await button("모의투자 계정 만들기").click();
      await expect(page.getByRole("status")).toContainText("10,000,000원");
      await capture("signup-complete");
      await button("로그인하기").click();
      await expect(
        page.getByRole("heading", { name: "로그인", exact: true }),
      ).toBeVisible();
      await email.fill("demo@example.com");
      await password.fill("Example123!");
      await button("로그인").click();
      await expect(page).toHaveURL(/\/account$/);
      await expect(page.getByText("+1,200원")).toBeVisible();
      await button("로그아웃").click();
      await expect(button("로그인")).toBeVisible();
      await expect(page.getByText("+1,200원")).toHaveCount(0);
      await expect(page.getByText("demo@example.com")).toHaveCount(0);
    },
  );
}
