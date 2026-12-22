import { env } from "node:process";
import { test, expect } from "@playwright/test";
import { example } from "./contract";
import { noPlantPhoto } from "./plantPhoto";
import { fullScreen } from "./screen";

const before = env.CAPTURE_163_BEFORE === "1";
test.beforeEach(noPlantPhoto);

for (const width of [320, 360, 390, 768, 1440]) {
  test("catalog and portfolio width " + width, async ({ page }) => {
    const wide = width >= 768 && !before;
    await page.setViewportSize({ width, height: width === 320 ? 568 : 900 });
    for (const path of [
      "/members/me",
      "/portfolio",
      "/portfolio/holdings",
      "/trades",
    ])
      await page.route(
        "**/api/v1" + path + (path === "/trades" ? "?*" : ""),
        (r) => r.fulfill({ json: example(path) }),
      );
    let count = 1;
    await page.route("**/api/v1/plants?*", (r) => {
      const data = example("/plants");
      data.totalElements = count;
      data.items = Array.from({ length: count }, (_, i) => ({
        ...data.items[0],
        plantId: i + 1,
        name: "써니솔라 " + (i + 1) + "호",
      }));
      return r.fulfill({ json: data });
    });
    async function capture(name: string) {
      await page.waitForLoadState("networkidle");
      const shell = await page.locator(".mobile").boundingBox();
      const nav = await page.locator("nav").boundingBox();
      expect(shell?.width).toBe(
        wide ? Math.min(width, 1040) : Math.min(width, 480),
      );
      expect(nav?.width).toBe(shell?.width);
      expect(nav?.x).toBe(shell?.x);
      await fullScreen(
        page,
        "test-results/screens/163/" +
          (before ? "before" : "after") +
          "-" +
          name +
          "-" +
          width +
          ".png",
      );
    }
    const cards = page.locator(".plant");
    for (count of [1, 4]) {
      await page.goto("/");
      await expect(cards).toHaveCount(count);
      await capture("catalog-" + count);
      if (count === 4) {
        const first = await cards.first().boundingBox();
        const second = await cards.nth(1).boundingBox();
        expect(first?.y === second?.y).toBe(wide);
      }
    }
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await cards.last().click({ trial: true });
    const tabs = page.locator("nav");
    await tabs.getByText("내 조각").click();
    const sell = page.getByRole("link", { name: "매도하기" });
    await expect(sell).toBeVisible();
    await capture("portfolio");
    await sell.click({ trial: true });
    await tabs.getByText("상품").click();
    await expect(cards).toHaveCount(4);
  });
}
