import { test, expect } from "@playwright/test";
for (const width of [360, 390]) {
  test("mobile " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/members/me", (r) =>
      r.fulfill({
        json: { memberId: 1, email: "demo@example.com", role: "USER" },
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
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBe(width);
    await page
      .locator("header img")
      .evaluate((img: HTMLImageElement) => img.decode());
    await page.screenshot({
      path: "test-results/screens/home-" + width + ".png",
      fullPage: true,
    });
    for (const link of await page.locator("nav a").all()) {
      const rect = await link.boundingBox();
      expect(rect?.width).toBeGreaterThanOrEqual(44);
      expect(rect?.height).toBeGreaterThanOrEqual(44);
    }
    await page.getByText("해남 햇살발전소").click();
    await expect(page).toHaveURL(/plants\/1$/);
    await page.reload();
    await expect(selected).toHaveText("상품");
    await page.goBack();
    await expect(page).toHaveURL(/page=2$/);
    for (const label of ["내 조각", "배당", "계정"]) {
      await page.locator("nav").getByText(label, { exact: true }).click();
      await expect(selected).toHaveText(label);
    }
    await page.goto("/missing");
    await expect(page.getByRole("heading")).toHaveText(
      "페이지를 찾을 수 없습니다",
    );
  });
}
test("admin session checks", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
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
  await expect(page.getByRole("heading")).toHaveText("조각 발행 관리");
  await page.reload();
  await expect(
    page.getByRole("navigation", { name: "관리자 메뉴" }),
  ).toBeVisible();
  await expect(page.getByRole("navigation", { name: "주요 메뉴" })).toHaveCount(
    0,
  );
  await page.screenshot({ path: "test-results/screens/admin-1440.png" });
});
