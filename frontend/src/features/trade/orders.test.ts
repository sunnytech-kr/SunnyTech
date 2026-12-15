import { afterEach, expect, it, vi } from "vitest";
import { execute, recover, type Order } from "./orders";

const order: Order = {
  key: crypto.randomUUID(),
  unitPriceKrw: 10000,
  body: { plantId: 1, side: "BUY", quantity: 2, priceVersion: "v12" },
};
const success = {
  ...order.body,
  tradeId: 1,
  status: "COMPLETED",
  unitPriceKrw: 10000,
  amountKrw: 20000,
  remainingCashKrw: 9980000,
  holdingQuantity: 2,
};
afterEach(() => {
  vi.unstubAllGlobals();
});

it.each([
  { status: "PENDING" },
  { amountKrw: 10000 },
  { priceVersion: "v13" },
  { plantId: 2 },
  { remainingCashKrw: -1 },
])("does not accept unrelated or incomplete receipts %o", async (mismatch) => {
  const request = vi
    .fn()
    .mockResolvedValueOnce(
      Response.json({
        headerName: "X-CSRF-TOKEN",
        token: "example-csrf-token",
      }),
    )
    .mockResolvedValueOnce(Response.json({ ...success, ...mismatch }));
  vi.stubGlobal("fetch", request);
  await expect(execute(order)).rejects.toMatchObject({ kind: "invalid" });
  expect(request).toHaveBeenCalledTimes(2);
});

it("only recovers an order for its original plant and side", () => {
  vi.stubGlobal("sessionStorage", { getItem: () => JSON.stringify(order) });
  expect(recover("test", 1, "BUY")).toEqual(order);
  expect(() => recover("test", 1, "REDEEM")).toThrow();
  expect(() => recover("test", 2, "BUY")).toThrow();
});
