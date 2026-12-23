import { test, expect } from "@playwright/test";
import { example } from "./contract";
import { fullScreen } from "./screen";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);
for (const width of [320, 360, 390, 768, 1440]) {
  test("상품 목록과 보유 자산 화면 " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: width >= 768 ? 960 : 812 });
    for (const path of [
      "/members/me",
      "/portfolio",
      "/portfolio/holdings",
      "/trades",
    ]) {
      await page.route(
        "**/api/v1" + path + (path === "/trades" ? "?*" : ""),
        (r) => r.fulfill({ json: example(path) }),
      );
    }
    const list = example("/plants");
    const plant = list.items[0];
    await page.route("**/api/v1/plants?*", (r) => r.fulfill({ json: list }));
    const capture = async (name: string) => {
      const nav = page.getByRole("navigation", { name: "주요 메뉴" });
      await expect(nav.getByRole("link")).toHaveCount(4);
      await fullScreen(
        page,
        "test-results/screens/163-" + name + "-" + width + ".png",
      );
    };
    for (const count of [1, 6]) {
      list.items = Array.from({ length: count }, (_, i) => ({
        ...plant,
        plantId: i + 1,
        name: "써니솔라 " + (i + 1) + "호",
      }));
      list.totalElements = count;
      await page.goto("/");
      const last = page.getByText("써니솔라 " + count + "호", { exact: true });
      await expect(last).toBeVisible();
      await capture("products" + count);
      if (count === 6) {
        const columns = await page
          .locator(".cards > a")
          .evaluateAll(
            (cards) =>
              new Set(cards.map((card) => card.getBoundingClientRect().left))
                .size,
          );
        expect(columns).toBe(width >= 1024 ? 3 : width >= 768 ? 2 : 1);
      }
      await last.click({ trial: true });
    }
    await page
      .getByRole("navigation", { name: "주요 메뉴" })
      .getByText("내 조각")
      .click();
    const sell = page.getByRole("link", { name: "매도하기" });
    await expect(sell).toBeVisible();
    await expect(page.getByText("-400원 (-2.00%)")).toBeVisible();
    await capture("portfolio");
    const summary = await page.locator(".overview").boundingBox();
    const holdings = await page.locator(".positions").boundingBox();
    expect(holdings!.x >= summary!.x + summary!.width).toBe(width >= 768);
    await sell.click({ trial: true });
  });
}
