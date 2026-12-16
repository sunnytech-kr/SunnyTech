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
