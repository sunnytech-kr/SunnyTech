import { expect, test } from "vitest";
import { rawWon, pnlWon } from "./amount";

test("statement amounts retain 12 decimal places with HALF_UP rounding", () => {
  expect(rawWon("2", "3")).toBe("0.666666666667원");
  expect(rawWon("-1", "2000000000000")).toBe("-0.000000000001원");
  expect(rawWon("9" + "0".repeat(510), "3" + "0".repeat(510))).toBe("3원");
  expect(pnlWon(-1e-12)).toBe("-0.000000000001원");
  expect(rawWon(null, null)).toBe("—");
  expect(rawWon("0", "0")).toBe("—");
});
