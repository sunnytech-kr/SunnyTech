import { reactive, ref, shallowRef, watchEffect } from "vue";
import { api, ApiError } from "@/shared/api/client";

export interface Plant {
  plantId: number;
  name: string;
  region: string | null;
  marketRegion: "JEJU" | "MAINLAND" | null;
  capacityKw: number;
  dataAsOf: string | null;
  status: string;
  unitPriceKrw: number | null;
  validUntilAt: string | null;
  buyable: boolean;
  redeemable: boolean;
}

export interface Forecast {
  analysisStatus: string;
  asOf: string;
  dataAsOf: string;
  horizonMonths: number;
  forecastGenerationKwh: number;
  expectedAnnualDividendYieldPct: number;
  estimatedDividendKrw: number;
  estimatedSmpRevenueKrw: number;
  estimatedRecRevenueKrw: number;
  estimatedOperatingCostKrw: number;
  estimatedDistributableIncomeKrw: number;
  estimatedUnitValueKrw: number;
  assumptions: { discountRatePct: number; recWeight: number };
  riskLevel: "HIGH" | "MEDIUM" | "LOW" | null;
  explanation: string;
  warnings: string[];
}

export interface Generation {
  totalGenerationKwh: number | null;
  dataStatus: string;
  items: { period: string; generationKwh: number | null; dataStatus: string }[];
}
export interface Price {
  effectiveAt: string;
  unitPriceKrw: number | null;
  tradingStatus: string;
}

export function tradingLabel(status: string) {
  return (
    (
      {
        ACTIVE: "거래 가능",
        SUSPENDED: "매수 중단",
        DRAFT: "발행 전",
        CLOSED: "거래 종료",
      } as Record<string, string>
    )[status] ?? "상태 미확인"
  );
}
export function todayKst() {
  return new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Seoul" }).format(
    new Date(),
  );
}
// Date-only KST boundaries. Never convert midnight through the browser timezone.
export function shift(date: string, days: number, months = 0) {
  const [y, m, d] = date.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1 + months, d + days))
    .toISOString()
    .slice(0, 10);
}

export function useDetail<T extends object>(
  url: () => `/${string}` | null,
  check: (value: T) => boolean,
) {
  const value = shallowRef<T>();
  const error = shallowRef<ApiError>();
  const revision = ref(0);
  watchEffect((cleanup) => {
    const path = url();
    void revision.value;
    const controller = new AbortController();
    cleanup(() => controller.abort());
    value.value = undefined;
    error.value = undefined;
    if (path === null) return;
    api(path, { signal: controller.signal })
      .then((data) => {
        if (controller.signal.aborted) return;
        if (!data || typeof data !== "object" || !check(data as T))
          throw new ApiError("invalid");
        value.value = data as T;
      })
      .catch((reason) => {
        if (!controller.signal.aborted)
          error.value =
            reason instanceof ApiError ? reason : new ApiError("invalid");
      });
  });
  return reactive({ value, error, retry: () => revision.value++ });
}

export function useForecast(id: string | null) {
  return useDetail<Forecast>(
    () => (id ? `/plants/${id}/analysis?horizonMonths=12&units=1` : null),
    (v) => typeof v.analysisStatus === "string",
  );
}

export function usePriceHistory(id: string | null) {
  return useSeries<Price>(() => {
    if (!id) return null;
    const today = todayKst();
    const from = shift(today.slice(0, 7) + "-01", 0, -11);
    return `/plants/${id}/prices?from=${from}&to=${shift(today, 1)}`;
  });
}

export function useSeries<T>(url: () => `/${string}` | null) {
  return useDetail<{ items: T[] }>(url, (data) => Array.isArray(data.items));
}
