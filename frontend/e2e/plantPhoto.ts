import type { Page } from "@playwright/test";

export async function noPlantPhoto({ page }: { page: Page }) {
  await page.route("**/api/v1/plants/*/photo", (route) =>
    route.fulfill({ status: 204 }),
  );
}
