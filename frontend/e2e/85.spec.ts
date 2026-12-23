import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

for (const width of [360, 390]) {
  test("catalog search and pagination " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    const item = {
      plantId: 1,
      name: "써니솔라 1호",
      region: "JEONNAM",
      unitPriceKrw: 10000,
      availableUnits: 15000,
      status: "ACTIVE",
      expectedAnnualDividendYieldPct: 0,
    };
    const data = {
      page: 0,
      size: 20,
      totalPages: 1,
      totalElements: 1,
      hasNext: false,
      items: [item],
    };
    await page.route("**/api/v1/plants?*", (r) => {
      const params = new URL(r.request().url()).searchParams;
      const index = Number(params.get("page"));
      const empty = params.get("keyword") === "없음";
      return r.fulfill({
        json: {
          ...data,
          page: index,
          totalPages: empty ? 0 : 2,
          totalElements: empty ? 0 : 21,
          hasNext: !index && !empty,
          items: empty
            ? []
            : [
                {
                  ...item,
                  riskLevel: null,
                  expectedAnnualDividendYieldPct: index ? null : 0,
                },
              ],
        },
      });
    });
    await page.route("**/api/v1/csrf", (r) =>
      r.fulfill({
        json: { headerName: "X-CSRF-TOKEN", token: "example-csrf-token" },
      }),
    );
    await page.route("**/api/v1/ai/search", (r) =>
      r.request().postDataJSON().query === "지원 불가"
        ? r.fulfill({
            status: 422,
            json: { code: "UNSUPPORTED_SEARCH_CONDITION" },
          })
        : r.fulfill({
            json: {
              ...data,
              conditions: { region: "JEONNAM" },
              sortBy: "NAME",
              sortDirection: "ASC",
            },
          }),
    );
    await page.goto("/");
    await expect(page.getByText("0%", { exact: true })).toBeVisible();
    const input = page.getByRole("searchbox");
    await input.fill("써니");
    await input.press("Enter");
    await expect(page).toHaveURL(/keyword=/);
    await page.getByLabel("정렬").selectOption("PRICE_DESC");
    await expect(page).toHaveURL(/PRICE_DESC/);
    await page.getByText("다음", { exact: true }).click();
    await expect(page.getByText("미산출", { exact: true })).toBeVisible();
    await page.goBack();
    await expect(input).toHaveValue("써니");
    await expect(page.getByText("0%", { exact: true })).toBeVisible();
    await input.fill("없음");
    await input.press("Enter");
    await expect(page.getByText("검색 결과가 없어요")).toBeVisible();
    await page.getByRole("button", { name: "AI 검색" }).click();
    await input.fill("지원 불가");
    await input.press("Enter");
    await expect(page.getByRole("alert")).toContainText("지원하지 않는 조건");
    await input.fill("전남 지역 발전소");
    await input.press("Enter");
    await expect(page.getByText("위험도 상세 확인")).toBeVisible();
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBe(width);
    await fullScreen(page, "test-results/screens/catalog-ai-" + width + ".png");
  });
}

test("only the first catalog photo has high priority after a 204", async ({
  page,
}) => {
  await page.route("**/api/v1/plants?*", (route) =>
    route.fulfill({
      json: {
        page: 0,
        size: 20,
        totalPages: 1,
        totalElements: 2,
        hasNext: false,
        items: [1, 2].map((plantId) => ({
          plantId,
          name: "솔라 " + plantId,
          region: "JEONNAM",
          status: "ACTIVE",
          unitPriceKrw: 10000,
          availableUnits: 15000,
          expectedAnnualDividendYieldPct: 0,
        })),
      },
    }),
  );
  await page.goto("/");
  const photos = page.locator(".plant .plant-photo img");
  await expect(photos).toHaveCount(2);
  await expect(photos.first()).toHaveAttribute(
    "src",
    /plant-placeholder.*\.webp/,
  );
  await expect(photos.first()).toHaveAttribute("loading", "eager");
  await expect(photos.first()).toHaveAttribute("fetchpriority", "high");
  await expect(photos.last()).toHaveAttribute("loading", "lazy");
  await expect(photos.last()).toHaveAttribute("fetchpriority", "auto");
});
