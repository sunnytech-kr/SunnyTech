import { expect, it } from "vitest";
import { won, shares, energy, percent, kst } from "./format";
it("keeps units, fractional data and zero distinct from missing values", () => {
  expect([won(10000), shares(0), energy(1.234567), percent(6.4)]).toEqual([
    "10,000원",
    "0조각",
    "1.234567 kWh",
    "6.4%",
  ]);
  for (const format of [won, shares, energy, percent])
    expect(format(null)).toBe("미산출");
});
it("renders instants in Korea regardless of local timezone", () => {
  expect(kst("2026-12-31T15:00:00Z")).toBe("2027-01-01 00:00 KST");
  expect(kst(null)).toBe("미산출");
});
it("removes the minus sign only when the displayed won amount rounds to zero", () => {
  for (const value of [0, -0, -2e-12, -0.00000049, 2e-12])
    expect(won(value)).toBe("0원");
  expect(won(-0.0000005)).toBe("-0.000001원");
  expect(won(-0.000001)).toBe("-0.000001원");
  expect(won(0.000001)).toBe("0.000001원");
  expect(won(-1200)).toBe("-1,200원");
  expect(won(NaN)).toBe("미산출");
});
