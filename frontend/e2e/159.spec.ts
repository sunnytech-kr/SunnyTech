import { expect, test } from "@playwright/test";
import { fullScreen } from "./screen";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

for (const width of [320, 360, 390]) {
  test(`지역 조건과 페이지를 URL 및 뒤로 가기에 반영한다 ${width}px`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 812 });
    const requests: URLSearchParams[] = [];
    await page.route("**/api/v1/plants?*", (route) => {
      const query = new URL(route.request().url()).searchParams;
      requests.push(query);
      const index = Number(query.get("page"));
      const region = query.get("region") || "JEONNAM";
      const pages = region === "GANGWON" ? 0 : 2;
      const items =
        index >= pages
          ? []
          : [
              {
                plantId: 1,
                name: region + "-" + index,
                region,
                unitPriceKrw: 1000,
                expectedAnnualDividendYieldPct: null,
                availableUnits: 5,
                status: "ACTIVE",
              },
            ];
      return route.fulfill({
        json: {
          items,
          page: index,
          totalPages: pages,
          totalElements: pages ? 21 : 0,
          hasNext: index + 1 < pages,
        },
      });
    });
    await page.goto("/?region=JEJU&page=2");
    const region = page.getByLabel("지역", { exact: true });
    await expect(page.getByText("JEJU-1")).toBeVisible();
    expect(requests.map((q) => [q.get("region"), q.get("page")])).toEqual([
      ["JEJU", "2"],
      ["JEJU", "1"],
    ]);
    await expect(page).toHaveURL(/page=1/);
    await expect(region).toBeVisible();
    await expect(region).toHaveValue("JEJU");
    await expect(region.locator("option:checked")).toHaveText("제주");
    await fullScreen(page, `test-results/screens/catalog-region-${width}.png`);
    await region.selectOption("JEONNAM");
    await expect(page.getByText("JEONNAM-0")).toBeVisible();
    await expect(page).toHaveURL(/region=JEONNAM/);
    await page.goBack();
    await expect(region).toHaveValue("JEJU");
    await expect(page.getByText("JEJU-1")).toBeVisible();
    await region.selectOption("");
    await expect(page.getByText("JEONNAM-0")).toBeVisible();
    expect(new URL(page.url()).searchParams.has("region")).toBe(false);
    expect(requests.at(-1)?.has("region")).toBe(false);
    await page.goto("/?region=GANGWON&page=2");
    await expect(page.getByText("검색 결과가 없어요")).toBeVisible();
    await expect(
      page.getByRole("button", { name: "이전", exact: true }),
    ).toHaveCount(0);
    await expect(page.getByText("3 / 0")).toHaveCount(0);
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBe(width);
  });
}
test("같은 검색은 응답을 기다리는 동안에만 중복 제출을 막는다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 812 });
  let count = 0;
  let release!: () => void;
  const pending = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route("**/api/v1/plants?*", async (route) => {
    const params = new URL(route.request().url()).searchParams;
    if (params.get("keyword") === "sun") {
      expect(params.get("region")).toBe("JEJU");
      if (++count === 1) await pending;
    }
    await route.fulfill({
      json: {
        items: [],
        totalPages: 0,
        totalElements: 0,
        page: 0,
        hasNext: false,
      },
    });
  });
  await page.goto("/?region=JEJU");
  const empty = page.getByText("검색 결과가 없어요");
  await expect(empty).toBeVisible();
  const input = page.getByRole("searchbox");
  await input.fill("sun");
  await input.press("Enter");
  await expect.poll(() => count).toBe(1);
  await input.press("Enter");
  release();
  await expect(empty).toBeVisible();
  expect(count).toBe(1);
  await input.press("Enter");
  await expect.poll(() => count).toBe(2);
  await expect(empty).toBeVisible();
});
