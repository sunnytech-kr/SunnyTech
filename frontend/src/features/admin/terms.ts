const numbers = [
  "capacityKw",
  "recWeight",
  "monthlyOperatingCostKrw",
  "discountRatePct",
  "targetInitialPriceKrw",
] as const;
const dates = ["operationStartDate", "operationEndDate"] as const;
export const termKeys = [...numbers, ...dates] as const;
type Numeric = (typeof numbers)[number];
type DateKey = (typeof dates)[number];
export type Terms = Record<Numeric, number | null> &
  Record<DateKey, string | null>;
type Inputs = Record<keyof Terms, string>;

export function termFields(item?: Partial<Terms> | Inputs): Inputs {
  const result = {} as Inputs;
  for (const key of termKeys) result[key] = String(item?.[key] ?? "");
  return result;
}

export function changedTerms(current: Inputs, saved: Inputs): Partial<Terms> {
  const patch: Partial<Terms> = {};
  for (const key of numbers) {
    if (current[key] === "") continue;
    const value = Number(current[key]);
    if (saved[key] !== "" && value === Number(saved[key])) continue;
    if (key === "monthlyOperatingCostKrw" && !Number.isSafeInteger(value))
      throw new RangeError("운영비 범위를 확인하세요.");
    if (key === "targetInitialPriceKrw" && !Number.isSafeInteger(value))
      throw new RangeError("목표 단가 범위를 확인하세요.");
    patch[key] = value;
  }
  for (const key of dates) {
    if (current[key] && current[key] !== saved[key]) patch[key] = current[key];
  }
  const start = patch.operationStartDate ?? saved.operationStartDate;
  const end = patch.operationEndDate ?? saved.operationEndDate;
  if (start && end && end <= start)
    throw new RangeError("운영 종료일은 시작일 이후여야 합니다.");
  return patch;
}
