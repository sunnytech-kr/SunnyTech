import { it, expect } from "vitest";
import { h } from "vue";
import { renderToString } from "vue/server-renderer";
import DividendChart from "./DividendChart.vue";
const paid = {
  dividendId: 1,
  plantId: 1,
  plantName: "해남",
  settlementMonth: "2026-11",
  status: "PAID" as const,
  scheduledAmountKrw: 1296,
  paidAmountKrw: 1296,
  paidAt: "2026-11-30T15:00:00Z",
  holdingUnitSeconds: 10,
  periodStartAt: "2026-11-01T00:00:00+09:00",
  periodEndAt: "2026-12-01T00:00:00+09:00",
};
it("uses Korean payout months, counts confirmed payments only and distinguishes zero from absent data", async () => {
  const html = await renderToString(
    h(DividendChart, {
      modelValue: "",
      list: {
        items: [
          paid,
          {
            ...paid,
            dividendId: 2,
            paidAt: "2026-07-15T09:00:00Z",
            paidAmountKrw: 0,
          },
          { ...paid, dividendId: 3, status: "PENDING" },
        ],
        totalPages: 1,
        hasNext: false,
      },
    }),
  );
  expect(html).toContain("12월 1,296원");
  expect(html).toContain("7월 0원");
  expect(html).toContain("11월 미제공");
  expect(html).toContain("지급 완료 2건");
  expect(html).toContain("가상 계좌 기준");
});

it("does not treat a legacy partial page as an annual total", async () => {
  const html = await renderToString(
    h(DividendChart, {
      modelValue: "",
      list: { items: [paid], totalPages: 2, hasNext: true },
    }),
  );
  expect(html).toContain("연도별 합계를 불러올 수 없어요");
  expect(html).not.toContain("1,296원");
});
