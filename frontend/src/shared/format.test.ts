import { expect, it } from "vitest";
import {
  won,
  shares,
  energy,
  percent,
  returnRate,
  formatReturnExplanation,
  kst,
} from "./format";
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

it("rounds only return rates to two decimals without negative zero", () => {
  expect(
    [
      0,
      -0,
      -0.0049,
      0.004,
      0.005,
      -0.005,
      9.8,
      1.005,
      undefined,
      null,
      NaN,
    ].map(returnRate),
  ).toEqual([
    "0.00%",
    "0.00%",
    "0.00%",
    "0.00%",
    "0.01%",
    "-0.01%",
    "9.80%",
    "1.01%",
    "미산출",
    "미산출",
    "미산출",
  ]);
});

it("rounds only the verified annual rate in explanations", () => {
  expect(
    formatReturnExplanation(
      "연간 모의 배당률은 36.96666667%입니다. 할인율 4.5%",
      36.96666667,
    ),
  ).toBe("연간 모의 배당률은 36.97%입니다. 할인율 4.5%");
  expect(formatReturnExplanation("+7% 수익률", 7)).toBe("+7.00% 수익률");
  expect(formatReturnExplanation("수익률은 약 -0.004%", -0.004)).toBe(
    "수익률은 약 0.00%",
  );
});
