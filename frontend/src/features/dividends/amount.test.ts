import { expect, test } from "vitest";
import { rawWon, pnlWon } from "./amount";

test("statement amounts use six decimal places with HALF_UP rounding", () => {
  expect(rawWon("2", "3")).toBe("0.666667원");
  expect(rawWon("-1", "2000000000000")).toBe("0원");
  expect(rawWon("-1", "2000000")).toBe("-0.000001원");
  expect(rawWon("1", "2000000")).toBe("0.000001원");
  expect(rawWon("9" + "0".repeat(510), "3" + "0".repeat(510))).toBe("3원");
  expect(pnlWon(-2e-12)).toBe("0원");
  expect(pnlWon(-0)).toBe("0원");
  expect(pnlWon(-0.0000005)).toBe("-0.000001원");
  expect(pnlWon(null)).toBe("—");
  expect(rawWon(null, null)).toBe("—");
  expect(rawWon("0", "0")).toBe("—");
});
