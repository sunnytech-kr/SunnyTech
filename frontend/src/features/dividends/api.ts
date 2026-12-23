import { api, ApiError } from "@/shared/api/client";

export const labels = {
  PENDING: "지급 예정",
  PAID: "지급 완료",
  FAILED: "지급 실패",
  SKIPPED: "지급 제외",
} as const;
interface Dividend {
  dividendId: number;
  plantId: number;
  settlementMonth: string;
  status: keyof typeof labels;
  scheduledAmountKrw: number;
  paidAmountKrw: number | null;
  paidAt: string | null;
  holdingUnitSeconds: number;
  periodStartAt: string;
  periodEndAt: string;
}
interface Statement extends Dividend {
  generationKwh: number;
  smpRevenueKrw: number;
  recRevenueKrw: number;
  operatingCostKrw: number;
  distributableIncomeKrw: number;
  totalIssuedUnits: number;
  settlementDurationSeconds: number;
  allocatedPnlKrw: number;
  rawPnlNumerator: string | null;
  rawPnlDenominator: string | null;
  accountingAdjustmentKrw: number | null;
}

function valid(item: Dividend) {
  return (
    Number.isSafeInteger(item?.dividendId) &&
    item.dividendId > 0 &&
    Object.hasOwn(labels, item.status) &&
    Number.isSafeInteger(item.scheduledAmountKrw) &&
    (item.paidAmountKrw === null || Number.isSafeInteger(item.paidAmountKrw))
  );
}
export async function dividends(page: number, signal: AbortSignal) {
  const result = (await api(`/dividends?page=${page}&size=10`, { signal })) as {
    items: (Dividend & { plantName: string })[];
    monthlyTotals?: { month: string; paidAmountKrw: number; count: number }[];
    totalPages: number;
    hasNext: boolean;
  };
  if (
    !Array.isArray(result?.items) ||
    !result.items.every(valid) ||
    !Number.isSafeInteger(result.totalPages) ||
    result.totalPages < 0
  )
    throw new ApiError("invalid");
  if (
    result.monthlyTotals !== undefined &&
    (!Array.isArray(result.monthlyTotals) ||
      !result.monthlyTotals.every(
        (row) =>
          /^\d{4}-(0[1-9]|1[0-2])$/.test(row?.month) &&
          Number.isSafeInteger(row.paidAmountKrw) &&
          Number.isSafeInteger(row.count) &&
          row.count > 0,
      ))
  )
    throw new ApiError("invalid");
  return result;
}
export async function statement(id: string, signal: AbortSignal) {
  const result = (await api(`/dividends/${id}`, { signal })) as Statement;
  if (!valid(result) || String(result.dividendId) !== id)
    throw new ApiError("invalid");
  return result;
}
