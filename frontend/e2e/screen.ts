import { expect, type Page } from "@playwright/test";

// A full-page screenshot at the original height can place sticky controls over
// the middle of a tall document. Preserve the tested width and expand vertically.
export async function fullScreen(page: Page, path: string) {
  const viewport = page.viewportSize();
  if (!viewport) throw new Error("Missing viewport");
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  const height = await page.evaluate(
    () => document.documentElement.scrollHeight,
  );
  const expand =
    height > viewport.height && !(await page.getByRole("dialog").count());
  try {
    if (expand) await page.setViewportSize({ ...viewport, height });
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBe(viewport.width);
    await page.screenshot({ path, fullPage: expand, animations: "disabled" });
  } finally {
    if (expand) await page.setViewportSize(viewport);
  }
}
