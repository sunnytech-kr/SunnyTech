import { fullScreen } from "./screen";
import { test, expect, type Page } from "@playwright/test";
import { noPlantPhoto } from "./plantPhoto";

test.beforeEach(noPlantPhoto);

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
  await page.route(/\/api\/v1\/admin\/plants\?/, (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const params = new URL(route.request().url()).searchParams;
    const rows = [
      {
        plantId: 41,
        name: "해남 햇살발전소",
        issued: true,
        totalUnits: 10000,
        availableUnits: 0,
        unitPriceKrw: 10000,
        status: "ACTIVE",
      },
      {
        plantId: 42,
        name: "영암 햇살발전소",
        issued: false,
        totalUnits: null,
        availableUnits: null,
        unitPriceKrw: null,
        status: "DRAFT",
        capacityKw: 250.75,
        recWeight: 1,
        discountRatePct: 8,
        monthlyOperatingCostKrw: 50000,
        targetInitialPriceKrw: 10000,
        operationStartDate: "2020-05-01",
        operationEndDate: "2040-05-01",
      },
      {
        plantId: 43,
        name: "제주 햇살발전소",
        issued: true,
        totalUnits: 8500,
        availableUnits: 2300,
        unitPriceKrw: 10500,
        status: "SUSPENDED",
      },
    ];
    const items = rows.filter(
      (r) =>
        r.name.includes(params.get("keyword") || "") &&
        (!params.has("issuance") ||
          params.get("issuance") === (r.issued ? "ISSUED" : "DRAFT")),
    );
    const issuedCount = items.filter((r) => r.issued).length;
    return route.fulfill({
      json: {
        items,
        page: 0,
        size: 20,
        totalElements: items.length,
        totalPages: items.length ? 1 : 0,
        hasNext: false,
        issuedCount,
        draftCount: items.length - issuedCount,
      },
    });
  });
  await page.goto("/admin");
  await expect(page.locator("tbody tr")).toHaveCount(3);
});
const capture = async (page: Page, screen: string) => {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBe(1440);
  await expect(page.getByRole("region", { name: "발행 목록" })).toHaveAttribute(
    "aria-busy",
    "false",
  );
  await fullScreen(page, "test-results/screens/admin-" + screen + "-1440.png");
};
test("admin previews and saves a photo for an issued plant", async ({
  page,
}) => {
  const photo = "src/shared/assets/plant-placeholder.jpg";
  let attempts = 0;
  await page.route("**/api/v1/plants/41/photo", (r) =>
    r.fulfill(attempts > 2 ? { path: photo } : { status: 204 }),
  );
  await page.route("**/api/v1/admin/plants/41/photo", (r) => {
    if (++attempts === 1) {
      return r.fulfill({ status: 500 });
    }
    if (attempts === 2) {
      return r.fulfill({
        status: 503,
        json: { code: "PHOTO_STORAGE_UNAVAILABLE" },
      });
    }
    return r.fulfill({ status: 204 });
  });
  await page.getByRole("button", { name: "해남 햇살발전소 관리" }).click();
  const panel = page.getByRole("region", { name: "대표 사진" });
  const input = panel.locator("input");
  await input.setInputFiles({
    name: "test.txt",
    mimeType: "text/plain",
    buffer: Buffer.from("invalid"),
  });
  await expect(panel.getByRole("alert")).toContainText("JPG");
  await input.setInputFiles(photo);
  await expect(panel.getByAltText("새 대표 사진 미리보기")).toBeVisible();
  await capture(page, "photo-preview");
  const save = panel.getByRole("button", { name: "사진 저장" });
  await save.click();
  await expect(panel.getByRole("alert")).toContainText("다시 시도");
  await save.click();
  await expect(panel.getByRole("alert")).toContainText(
    "지금은 사진을 저장할 수 없습니다. 잠시 후 다시 시도해 주세요.",
  );
  await expect(panel.getByAltText("새 대표 사진 미리보기")).toBeVisible();
  await expect(save).toBeEnabled();
  const request = page.waitForRequest("**/api/v1/admin/plants/41/photo");
  await save.click();
  const upload = await request;
  expect(upload.method()).toBe("POST");
  expect(upload.headers()["content-type"]).toBe("image/jpeg");
  expect(upload.headers()["x-csrf-token"]).toBe("example-csrf-token");
  expect(upload.postDataBuffer()?.[0]).toBe(255);
  await expect(panel.getByRole("status")).toContainText("저장했습니다");
  await expect(panel.locator("img")).toHaveAttribute(
    "src",
    /\/plants\/41\/photo/,
  );
  await page.getByRole("button", { name: "영암 햇살발전소 관리" }).click();
  await expect(panel.getByRole("status")).toHaveCount(0);
  await expect(panel.getByRole("button", { name: "사진 선택" })).toBeEnabled();
});
test("registration result leads to valuation, confirmed issue and trading status", async ({
  page,
}) => {
  const calls: string[] = [];
  await page.route(/\/api\/v1\/admin\/plants(?:\/|$)/, async (route) => {
    const request = route.request();
    if (request.method() === "GET") return route.fallback();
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
            issued: false,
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
  const form = page.getByRole("form", { name: "발전소 작업" });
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
    if (request.method() === "GET") return route.fallback();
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
  const form = page.getByRole("form", { name: "발전소 작업" });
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

test("search and select a draft from the administrator list", async ({
  page,
}) => {
  const list = page.getByRole("region", { name: "발행 목록" });
  await expect(list.getByText("0조각", { exact: true })).toBeVisible();
  await expect(list.getByText("—", { exact: true })).toHaveCount(3);
  await capture(page, "list");
  await list.getByRole("button", { name: "미발행", exact: true }).click();
  await expect(list.locator("tbody tr")).toHaveCount(1);
  await list.getByRole("searchbox").fill("해남");
  await list.getByRole("button", { name: "검색", exact: true }).click();
  await expect(list.getByText("조건에 맞는 발전소가 없습니다.")).toBeVisible();
  await list.getByRole("searchbox").fill("영암");
  await list.getByRole("button", { name: "검색", exact: true }).click();
  await list.getByRole("button", { name: "영암 햇살발전소 관리" }).click();
  const form = page.getByRole("form", { name: "발전소 작업" });
  await expect(form.getByLabel("발전소 ID")).toHaveValue("42");
  await expect(form.getByLabel("월 운영비")).toBeEnabled();
  await form.getByLabel("지역").fill("전남 영암");
  await page.route("**/api/v1/admin/plants/42", (r) =>
    r.fulfill({
      json: {
        plantId: 42,
        description: null,
        monthlyOperatingCostKrw: 0,
        updatedAt: time,
      },
    }),
  );
  const refresh = page.waitForRequest(
    (r) =>
      r.method() === "GET" &&
      new URL(r.url()).pathname === "/api/v1/admin/plants",
  );
  await form.locator('button[type="submit"]').click();
  const params = new URL((await refresh).url()).searchParams;
  expect(params.get("issuance")).toBe("DRAFT");
  expect(params.get("keyword")).toBe("영암");
});

test("draft conditions are prefilled and changes require a new valuation", async ({
  page,
}) => {
  const form = page.getByRole("form", { name: "발전소 작업" });
  const submit = form.locator('button[type="submit"]');
  const requests: unknown[] = [];
  await page.route("**/api/v1/admin/plants/42", (route) => {
    requests.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        plantId: 42,
        description: null,
        monthlyOperatingCostKrw: 50000,
        updatedAt: time,
      },
    });
  });
  await page.getByRole("button", { name: "영암 햇살발전소 관리" }).click();
  await expect(form.getByLabel("설비 용량")).toHaveValue("250.75");
  await expect(form.getByLabel("월 운영비")).toHaveValue("50000");
  await form.getByLabel("운영 종료일").fill("2020-05-01");
  await submit.click();
  await expect(form.getByRole("alert")).toContainText("운영 종료일");
  expect(requests).toHaveLength(0);
  await form.getByLabel("운영 종료일").fill("2041-04-30");
  await form.getByLabel("REC 가중치").fill("1.25");
  await form.getByLabel("할인율").fill("0");
  await submit.click();
  await expect(form.getByRole("status")).toContainText("새 조건으로 DCF 평가");
  expect(requests).toEqual([
    { operationEndDate: "2041-04-30", recWeight: 1.25, discountRatePct: 0 },
  ]);
  await capture(page, "draft-conditions");
  await page
    .locator(".tabs")
    .getByRole("button", { name: "조각 발행" })
    .click();
  await submit.click();
  await expect(form.getByRole("alert")).toContainText("DCF 평가");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.getByRole("button", { name: "해남 햇살발전소 관리" }).click();
  await expect(form.getByLabel("월 운영비")).toHaveCount(0);
  await expect(form.getByLabel("설비 용량")).toHaveCount(0);
  await expect(form.getByLabel("발전소명")).toBeEnabled();
});

test("issued plant stays issued on same-day valuation reuse and later price refresh", async ({
  page,
}) => {
  let refresh = false;
  await page.route("**/api/v1/admin/plants/41/valuations", (route) =>
    route.fulfill({
      json: {
        plantId: 41,
        issued: true,
        valuationStatus: "SUCCESS",
        estimatedPlantValueKrw: refresh ? 110000000 : 100000000,
        discountRatePct: 8,
        valuedAt: refresh ? "2026-12-03T10:00:00+09:00" : time,
        priceChanged: refresh,
        priceVersion: refresh ? "v2" : null,
        newUnitPriceKrw: refresh ? 11000 : null,
        previousUnitPriceKrw: refresh ? 10000 : null,
      },
    }),
  );
  await page.getByRole("button", { name: "해남 햇살발전소 관리" }).click();
  const form = page.getByRole("form", { name: "발전소 작업" });
  const tabs = page.locator(".tabs");
  for (const update of [false, true]) {
    refresh = update;
    await tabs.getByText("DCF 평가").click();
    await form.getByRole("button", { name: "DCF 평가" }).click();
    await expect(page.locator(".result")).toContainText(
      update ? "기준가 11,000원" : "발행 완료 · 기준가 변경 없음",
    );
    await expect(form.getByRole("button", { name: "발행 검토" })).toHaveCount(
      0,
    );
    if (!update) await capture(page, "valuation-reused");
    await tabs.getByText("정보 수정").click();
    await expect(form.getByLabel("발전소명")).toBeVisible();
    await expect(
      form.locator('input[type="number"], input[type="date"]'),
    ).toHaveCount(0);
  }
});
