import type { Terms } from "./terms";
import { api, ApiError } from "@/shared/api/client";
import { kst, won, shares, percent } from "@/shared/format";

export const actions = {
  register: "발전소 등록",
  edit: "정보 수정",
  value: "DCF 평가",
  issue: "조각 발행",
  status: "거래 설정",
  remove: "발전소 삭제",
};
export type Action = keyof typeof actions;
export type Result = {
  id: number;
  summary: string;
  facts: string[];
  issued?: boolean;
  valuation?: number;
};
const endpoints = {
  register: ["POST", ""],
  edit: ["PATCH", ""],
  value: ["POST", "/valuations"],
  issue: ["POST", "/issuance"],
  status: ["PATCH", "/trading-status"],
  remove: ["DELETE", ""],
} as const;
function invalid(): never {
  throw new ApiError("invalid");
}
function integer(value: unknown) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0)
    invalid();
  return value;
}
function timestamp(value: unknown) {
  if (typeof value !== "string" || kst(value) === "미산출") invalid();
  return kst(value);
}
export async function operate(
  action: Action,
  id: number,
  body?: unknown,
): Promise<Result> {
  const [method, suffix] = endpoints[action];
  const data = await api(
    `/admin/plants${action === "register" ? "" : "/" + id}${suffix}`,
    { method, body },
  );
  if (action === "remove") {
    if (data !== undefined) invalid();
    return { id, summary: "삭제 완료", facts: [] };
  }
  if (!data || typeof data !== "object" || !("plantId" in data)) invalid();
  const plantId = integer(data.plantId);
  if (!plantId || (action !== "register" && id !== plantId)) invalid();
  const result = data as Record<string, unknown>;
  switch (action) {
    case "register":
      if (result.status !== "DRAFT") invalid();
      return {
        id: plantId,
        summary: "등록 완료",
        issued: false,
        facts: ["미발행", timestamp(result.createdAt)],
      };
    case "edit":
      return { id, summary: "수정 완료", facts: [timestamp(result.updatedAt)] };
    case "value": {
      if (
        result.valuationStatus !== "SUCCESS" ||
        typeof result.issued !== "boolean" ||
        typeof result.discountRatePct !== "number"
      )
        invalid();
      const valuation = integer(result.estimatedPlantValueKrw);
      const issued = result.issued;
      return {
        id,
        summary: "DCF 평가 완료",
        issued,
        valuation,
        facts: [
          "평가액 " + won(valuation),
          "할인율 " + percent(result.discountRatePct),
          !issued
            ? "미발행"
            : result.newUnitPriceKrw === null
              ? "발행 완료 · 기준가 변경 없음"
              : "기준가 " + won(integer(result.newUnitPriceKrw)),
          timestamp(result.valuedAt),
        ],
      };
    }
    case "issue":
      if (result.status !== "ACTIVE") invalid();
      return {
        id,
        summary: "발행 완료",
        issued: true,
        facts: [
          shares(integer(result.totalIssuedUnits)),
          "최초 단가 " + won(integer(result.initialUnitPriceKrw)),
          "환매 준비금 " + won(integer(result.initialRedemptionReserveKrw)),
          timestamp(result.issuedAt),
        ],
      };
    case "status":
      if (
        !["ACTIVE", "SUSPENDED"].includes(String(result.status)) ||
        typeof result.buyable !== "boolean" ||
        typeof result.redeemable !== "boolean"
      )
        invalid();
      return {
        id,
        summary:
          result.status === "ACTIVE" ? "거래 활성 상태" : "거래 중단 상태",
        issued: true,
        facts: [
          result.buyable ? "매수 가능" : "매수 불가",
          result.redeemable ? "환매 허용" : "환매 불가",
          timestamp(result.updatedAt),
        ],
      };
  }
}
const messages: Record<string, string> = {
  DUPLICATE_PLANT: "같은 원천 코드와 설비 ID가 이미 등록되어 있습니다.",
  ALREADY_ISSUED:
    "이미 발행된 발전소입니다. 발행 조건 수정, 삭제 및 재발행이 제한됩니다.",
  PLANT_HAS_DEPENDENCIES: "관련 기록이 남아 있어 삭제할 수 없습니다.",
  PLANT_NOT_FOUND: "발전소 ID를 확인하세요.",
  INVALID_CSRF_TOKEN:
    "보안 확인이 만료됐습니다. 입력 내용을 확인 후 다시 요청하세요.",
  INVALID_PLANT_VALUE: "발행 수량 또는 단가가 유효하지 않습니다.",
  VALUATION_IN_PROGRESS: "평가가 진행 중입니다.",
  VALUATION_DATA_INCOMPLETE: "평가에 필요한 실적과 가격 자료가 부족합니다.",
  VALUATION_UNAVAILABLE:
    "현재 조건으로 DCF 평가를 다시 실행하고 12개월 예측 자료를 확인하세요.",
  FORECAST_UNAVAILABLE: "발전량 예측을 불러올 수 없습니다.",
  VALUATION_FAILED: "평가에 실패했습니다.",
  TRADING_SUSPENDED: "발행 여부와 현재 거래 상태를 확인하세요.",
};
export function explain(error: unknown) {
  if (error instanceof ApiError) {
    if (error.code && Object.hasOwn(messages, error.code))
      return messages[error.code];
    if (error.status === 401) return "세션이 만료됐습니다. 다시 로그인하세요.";
    if (error.status === 403) return "관리자 권한을 확인하세요.";
    if (error.status === 400) return "입력값과 발전소 ID를 확인하세요.";
  }
  return "처리 결과를 확인할 수 없습니다. 다시 요청하기 전에 처리 여부를 확인하세요.";
}

export const statusLabels = {
  DRAFT: "미발행",
  ACTIVE: "거래 활성",
  SUSPENDED: "거래 중단",
  CLOSED: "운영 종료",
};
export type AdminPlant = Terms & {
  plantId: number;
  name: string;
  issued: boolean;
  totalUnits: number | null;
  availableUnits: number | null;
  unitPriceKrw: number | null;
  status: keyof typeof statusLabels;
};
export type ListFilter = {
  keyword: string;
  issuance: "" | "DRAFT" | "ISSUED";
  page: number;
};
function parsePlant(row: unknown): AdminPlant {
  if (!row || typeof row !== "object") invalid();
  const item = row as Record<string, unknown>;
  if (
    !integer(item.plantId) ||
    typeof item.name !== "string" ||
    typeof item.issued !== "boolean" ||
    typeof item.status !== "string" ||
    !Object.hasOwn(statusLabels, item.status)
  )
    invalid();
  for (const key of ["totalUnits", "availableUnits", "unitPriceKrw"])
    if (item[key] !== null) integer(item[key]);
  return row as AdminPlant;
}
export async function listPlants(filter: ListFilter, signal: AbortSignal) {
  const params = new URLSearchParams({ page: String(filter.page), size: "20" });
  if (filter.keyword) params.set("keyword", filter.keyword);
  if (filter.issuance) params.set("issuance", filter.issuance);
  const data = await api(`/admin/plants?${params}`, { signal });
  if (!data || typeof data !== "object") invalid();
  const result = data as Record<string, unknown>;
  if (!Array.isArray(result.items) || typeof result.hasNext !== "boolean")
    invalid();
  return {
    items: result.items.map(parsePlant),
    page: integer(result.page),
    totalPages: integer(result.totalPages),
    hasNext: result.hasNext,
    totalElements: integer(result.totalElements),
    issuedCount: integer(result.issuedCount),
    draftCount: integer(result.draftCount),
  };
}
