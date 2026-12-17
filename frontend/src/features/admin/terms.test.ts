import { describe, it, expect } from "vitest";
import { changedTerms, termFields } from "./terms";

describe("admin draft conditions", () => {
  const saved = termFields({
    capacityKw: 120.375,
    recWeight: 1.1,
    discountRatePct: 8,
    monthlyOperatingCostKrw: 0,
    operationStartDate: "2022-05-01",
    operationEndDate: "2042-05-01",
    targetInitialPriceKrw: null,
  });
  it("distinguishes absent prices from zero costs and sends only changed values", () => {
    expect(saved.targetInitialPriceKrw).toBe("");
    expect(saved.monthlyOperatingCostKrw).toBe("0");
    expect(
      changedTerms(
        {
          ...saved,
          capacityKw: "120.375000",
          recWeight: "",
          discountRatePct: "0",
          targetInitialPriceKrw: "10000",
        },
        saved,
      ),
    ).toEqual({ discountRatePct: 0, targetInitialPriceKrw: 10000 });
  });
  it("compares a date change to the retained opposite date", () => {
    expect(() =>
      changedTerms(
        { ...saved, operationStartDate: "", operationEndDate: "2022-05-01" },
        saved,
      ),
    ).toThrow("운영 종료일");
    expect(
      changedTerms({ ...saved, operationStartDate: "2022-06-01" }, saved),
    ).toEqual({ operationStartDate: "2022-06-01" });
  });
  it("rejects unsafe integer amounts", () => {
    expect(() =>
      changedTerms(
        { ...saved, targetInitialPriceKrw: "9007199254740993" },
        saved,
      ),
    ).toThrow("목표 단가");
    expect(() =>
      changedTerms({ ...saved, monthlyOperatingCostKrw: "0.5" }, saved),
    ).toThrow("운영비");
  });
});
