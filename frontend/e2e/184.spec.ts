import { expect, test } from "@playwright/test";
import { example } from "./contract";
for (const width of [360, 390]) {
  test("목록과 상세의 지역명 및 자유입력 " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 812 });
    await page.route("**/api/v1/plants?*", (route) => {
      const region = new URL(route.request().url()).searchParams.get("region");
      const data = example("/plants");
      data.items = [
        { ...data.items[0], plantId: 1, name: "햇살 발전소", region },
      ];
      return route.fulfill({ json: data });
    });
    await page.route("**/api/v1/plants/1**", (route) => {
      const suffix = new URL(route.request().url()).pathname.slice(
        "/api/v1/plants/1".length,
      );
      if (suffix === "/photo") return route.fulfill({ status: 204 });
      const data = example("/plants/{plantId}" + suffix);
      if (!suffix)
        Object.assign(data, {
          plantId: 1,
          name: "햇살 발전소",
          region: "GYEONGGI",
          marketRegion: "MAINLAND",
        });
      return route.fulfill({ json: data });
    });
    for (const [label, code] of [
      ["서울", "SEOUL"],
      ["푸른 마을", "푸른 마을"],
      ["경기", "GYEONGGI"],
    ]) {
      await page.goto("/?region=" + encodeURIComponent(label));
      await expect(page.getByLabel("지역", { exact: true })).toHaveValue(code);
      await expect(page.getByText(label + " · 태양광")).toBeVisible();
    }
    await page.screenshot({
      path: "test-results/screens/region-list-" + width + ".png",
    });
    await page.getByText("햇살 발전소").click();
    await expect(page.locator(".intro p")).toContainText("경기 ·");
    await page.screenshot({
      path: "test-results/screens/region-detail-" + width + ".png",
    });
  });
}
