import { fullScreen } from "./screen";
import { test, expect } from "@playwright/test";
import { noPlantPhoto } from "./plantPhoto";
import { example } from "./contract";

test.beforeEach(noPlantPhoto);

for (const width of [360, 390]) {
  test("catalog search and pagination " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    const calls: Record<string, number> = {};
    for (const path of ["/members/me", "/portfolio", "/portfolio/holdings"]) {
      await page.route("**/api/v1" + path, (route) => {
        calls[path] = (calls[path] ?? 0) + 1;
        return route.fulfill({ json: example(path) });
      });
    }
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
    const balance = page.getByText("내 자산 · 모의투자");
    await expect(balance).toBeVisible();
    await expect(
      page.getByRole("heading", { name: "태양광 발전소 둘러보기" }),
    ).toBeVisible();
    await expect(page.locator(".plant")).toHaveCount(1);
    await page.setViewportSize({ width, height: 568 });
    await page.evaluate(() => window.scrollTo(0, 120));
    await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(120);
    await page.getByLabel("지역", { exact: true }).selectOption("JEONNAM");
    await expect(page).toHaveURL(/region=JEONNAM/);
    await expect(page.locator(".products")).toHaveAttribute(
      "aria-busy",
      "false",
    );
    await expect(balance).toBeVisible();
    await expect(page.getByText("0.00%", { exact: true })).toBeVisible();
    expect(await page.evaluate(() => window.scrollY)).toBe(120);
    await page.setViewportSize({ width, height: 812 });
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
    await expect(page.getByText("0.00%", { exact: true })).toBeVisible();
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
    await expect(balance).toBeVisible();
    expect(calls).toEqual({
      "/members/me": 1,
      "/portfolio": 1,
      "/portfolio/holdings": 1,
    });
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

test("closed products stay hidden while suspended products remain listed", async ({
  page,
}) => {
  const closed = {
    ...example("/plants").items[0],
    plantId: 1,
    name: "종료 발전소",
    status: "CLOSED",
  };
  await page.route("**/api/v1/plants?*", (r) => {
    const index = Number(new URL(r.request().url()).searchParams.get("page"));
    return r.fulfill({
      json: {
        page: index,
        totalPages: 2,
        totalElements: 22,
        hasNext: !index,
        items: index
          ? [
              closed,
              {
                ...closed,
                plantId: 2,
                name: "중단 발전소",
                status: "SUSPENDED",
              },
            ]
          : [closed],
      },
    });
  });
  await page.goto("/");
  await expect(
    page.getByText("이 페이지에는 표시할 상품이 없어요"),
  ).toBeVisible();
  await page.getByRole("button", { name: "다음", exact: true }).click();
  await expect(page.getByText("중단 발전소", { exact: true })).toBeVisible();
  await expect(page.getByText("종료 발전소")).toHaveCount(0);
});
