import { test, expect, type Page } from "@playwright/test";
test.use({ viewport: { width: 1440, height: 1100 } });
const time = "2026-12-02T10:00:00+09:00";
test.beforeEach(async ({ page }) => {
  await page.route("**/api/v1/members/me", (r) =>
    r.fulfill({
      json: { memberId: 1, email: "demo@example.com", role: "ADMIN" },
    }),
  );
  await page.route("**/api/v1/csrf", (r) =>
    r.fulfill({
      json: { headerName: "X-CSRF-TOKEN", token: "example-csrf-token" },
    }),
  );
  await page.goto("/admin");
});
const capture = async (page: Page, screen: string) => {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBe(1440);
  await page.screenshot({
    path: "test-results/screens/admin-" + screen + "-1440.png",
    animations: "disabled",
    fullPage: true,
  });
};
test("registration result leads to valuation, confirmed issue and trading status", async ({
  page,
}) => {
  const calls: string[] = [];
  await page.route(/\/api\/v1\/admin\/plants(?:\/|$)/, async (route) => {
    const request = route.request();
    expect(request.headers()["x-csrf-token"]).toBe("example-csrf-token");
    const path =
      request.method() +
      " " +
      new URL(request.url()).pathname.split("/admin/")[1];
    calls.push(path);
    switch (path) {
      case "POST plants":
        expect(request.postDataJSON()).toMatchObject({
          capacityKw: 100.375,
          recWeight: 1.25,
          monthlyOperatingCostKrw: 300000,
        });
        return route.fulfill({
          status: 201,
          json: { plantId: 17, status: "DRAFT", createdAt: time },
        });
      case "POST plants/17/valuations":
        return route.fulfill({
          json: {
            plantId: 17,
            valuationStatus: "SUCCESS",
            analysisStatus: "NOT_REQUESTED",
            valuationId: 1,
            estimatedPlantValueKrw: 200000000,
            discountRatePct: 8,
            remainingOperationYears: 19.8,
            priceChanged: false,
            previousUnitPriceKrw: null,
            newUnitPriceKrw: null,
            priceVersion: null,
            dataAsOf: "2026-08-31",
            valuedAt: time,
          },
        });
      case "POST plants/17/issuance":
        return route.fulfill({
          status: 201,
          json: {
            plantId: 17,
            status: "ACTIVE",
            totalIssuedUnits: 20000,
            availableUnits: 20000,
            priceVersion: "v1",
            estimatedPlantValueKrw: 200000000,
            initialUnitPriceKrw: 10000,
            initialRedemptionReserveKrw: 20000000,
            tradingAccountId: 2,
            businessAccountId: 3,
            issuedAt: time,
          },
        });
      case "PATCH plants/17/trading-status": {
        const status = request.postDataJSON().status;
        return route.fulfill({
          json: {
            plantId: 17,
            priceVersion: "v1",
            status,
            previousStatus: status === "ACTIVE" ? "SUSPENDED" : "ACTIVE",
            buyable: status === "ACTIVE",
            redeemable: true,
            updatedAt: time,
          },
        });
      }
      default:
        throw new Error(path);
    }
  });
  const form = page.locator("form");
  for (const [label, value] of Object.entries({
    발전소명: "영암 햇살발전소",
    지역: "전남 영암",
    "월 운영비": "300000",
    "원천 코드": "PUBLIC_GENERATION",
    "설비 ID": "source-plant-01",
    "설비 용량": "100.375",
    "운영 시작일": "2026-11-01",
    "운영 종료일": "2046-11-01",
    "REC 가중치": "1.25",
  })) {
    await form.getByLabel(label).fill(value);
  }
  const submit = form.locator('button[type="submit"]');
  await submit.click();
  await expect(form.getByLabel("발전소 ID")).toHaveValue("17");
  await submit.click();
  await expect(
    page.getByText("평가액 200,000,000원", { exact: true }),
  ).toBeVisible();
  await capture(page, "valuation");
  await form.getByRole("button", { name: "발행 검토" }).click();
  await submit.click();
  const dialog = page.getByRole("dialog");
  const issue = dialog.getByRole("button", { name: "조각 발행" });
  await expect(issue).toBeDisabled();
  await dialog.getByLabel("발전소 ID 재입력").fill("17");
  await capture(page, "issue");
  await issue.click();
  await expect(page.getByText("20,000조각", { exact: true })).toBeVisible();
  await form.getByLabel("변경 사유").fill("신규 투자 일시 중단");
  await capture(page, "trading");
  await submit.click();
  await expect(page.getByText("매수 불가")).toBeVisible();
  await form.getByRole("combobox").selectOption("ACTIVE");
  await form.getByLabel("변경 사유").fill("점검 완료");
  await submit.click();
  await expect(page.getByText("매수 가능")).toBeVisible();
  expect(calls).toEqual([
    "POST plants",
    "POST plants/17/valuations",
    "POST plants/17/issuance",
    "PATCH plants/17/trading-status",
    "PATCH plants/17/trading-status",
  ]);
});
test("edit only changed fields and preserve deletion target on failure", async ({
  page,
}) => {
  let attempts = 0;
  await page.route("**/api/v1/admin/plants/42", (route) => {
    const request = route.request();
    expect(request.headers()["x-csrf-token"]).toBe("example-csrf-token");
    if (request.method() === "PATCH") {
      expect(request.postDataJSON()).toEqual({
        description: null,
        monthlyOperatingCostKrw: 0,
      });
      return route.fulfill({
        json: {
          plantId: 42,
          description: null,
          monthlyOperatingCostKrw: 0,
          updatedAt: time,
        },
      });
    }
    expect(request.method()).toBe("DELETE");
    attempts++;
    return attempts === 1
      ? route.fulfill({ status: 403, json: { code: "INVALID_CSRF_TOKEN" } })
      : route.fulfill({ status: 204 });
  });
  await page.getByRole("button", { name: "정보 수정" }).click();
  const form = page.locator("form");
  await form.getByLabel("발전소 ID").fill("42");
  await form.getByLabel("기존 설명 지우기").check();
  await form.getByLabel("월 운영비").fill("0");
  await capture(page, "edit");
  const submit = form.locator('button[type="submit"]');
  await submit.click();
  await expect(page.getByText("#42 · 수정 완료")).toBeVisible();
  await page.getByRole("button", { name: "발전소 삭제" }).click();
  const dialog = page.getByRole("dialog");
  const confirm = dialog.getByRole("button", { name: "발전소 삭제" });
  await submit.click();
  await dialog.getByLabel("발전소 ID 재입력").fill("41");
  await expect(confirm).toBeDisabled();
  await capture(page, "delete");
  await dialog.getByLabel("발전소 ID 재입력").fill("42");
  await confirm.click();
  await expect(page.getByRole("alert")).toContainText("보안 확인이 만료");
  await expect(form.getByLabel("발전소 ID")).toHaveValue("42");
  expect(attempts).toBe(1);
  await submit.click();
  await dialog.getByLabel("발전소 ID 재입력").fill("42");
  await confirm.click();
  await expect(page.getByText("#42 · 삭제 완료")).toBeVisible();
});
