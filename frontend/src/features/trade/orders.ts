import { api, ApiError } from "@/shared/api/client";

export type Side = "BUY" | "REDEEM";
export interface Order {
  key: string;
  unitPriceKrw: number;
  body: { plantId: number; quantity: number; side: Side; priceVersion: string };
}
interface Plant {
  plantId: number;
  name: string;
  unitPriceKrw: number | null;
  priceVersion: string | null;
  buyable: boolean;
  redeemable: boolean;
  availableUnits: number | null;
  validUntilAt: string | null;
}
export type Receipt = Order["body"] & {
  tradeId: number;
  status: string;
  unitPriceKrw: number;
  amountKrw: number;
  remainingCashKrw: number;
  holdingQuantity: number;
};
interface Position {
  plantId: number;
  quantity: number;
}
export const natural = (n: unknown): n is number =>
  Number.isSafeInteger(n) && Number(n) > 0;
const unsigned = (n: unknown) => n === 0 || natural(n);

export async function getQuote(id: number) {
  if (!natural(id)) throw new ApiError("invalid");
  const [plant, account, holdings] = await Promise.all([
    api(`/plants/${id}`) as Promise<Plant>,
    api("/accounts/me") as Promise<{ availableCashKrw: number }>,
    api("/portfolio/holdings") as Promise<{ items: Position[] }>,
  ]);
  if (
    plant?.plantId !== id ||
    !plant.name ||
    !unsigned(account?.availableCashKrw) ||
    !Array.isArray(holdings?.items) ||
    !holdings.items.every(
      (item) => natural(item.plantId) && natural(item.quantity),
    )
  )
    throw new ApiError("invalid");
  return {
    plant,
    cash: account.availableCashKrw,
    owned: holdings.items.find((h) => h.plantId === id)?.quantity ?? 0,
  };
}

export async function execute(order: Order) {
  const { body, key, unitPriceKrw } = order;
  const receipt = (await api("/trades", {
    method: "POST",
    body,
    headers: { "Idempotency-Key": key },
  })) as Receipt;
  if (
    receipt?.status !== "COMPLETED" ||
    !natural(receipt.tradeId) ||
    receipt.plantId !== body.plantId ||
    receipt.side !== body.side ||
    receipt.quantity !== body.quantity ||
    receipt.priceVersion !== body.priceVersion ||
    receipt.unitPriceKrw !== unitPriceKrw ||
    receipt.amountKrw !== unitPriceKrw * body.quantity ||
    !unsigned(receipt.remainingCashKrw) ||
    !unsigned(receipt.holdingQuantity)
  )
    throw new ApiError("invalid");
  return receipt;
}

// A receipt can only be recovered by replaying the exact order. Similar history entries are not proof.
export function recover(
  storageKey: string,
  plantId: number,
  side: Side,
): Order | null {
  const saved = sessionStorage.getItem(storageKey);
  if (!saved) return null;
  const order = JSON.parse(saved) as Order;
  if (
    order?.body?.plantId !== plantId ||
    order.body.side !== side ||
    !natural(order.body.quantity) ||
    !natural(order.unitPriceKrw) ||
    !natural(order.body.quantity * order.unitPriceKrw) ||
    typeof order.body.priceVersion !== "string" ||
    !order.body.priceVersion ||
    !/^[a-f0-9-]{36}$/.test(order.key)
  )
    throw new ApiError("invalid");
  return order;
}

export const rejections: Record<string, string> = {
  PLANT_NOT_FOUND: "거래할 수 있는 상품을 찾지 못했어요.",
  INVALID_QUANTITY: "주문 수량을 확인해 주세요.",
  INVALID_TRADE_SIDE: "주문 유형을 확인해 주세요.",
  INVALID_REQUEST: "주문 정보를 다시 확인해 주세요.",
  IDEMPOTENCY_KEY_REQUIRED: "주문 식별 정보를 확인하지 못했어요.",
  PRICE_VERSION_MISMATCH:
    "기준가가 변경됐어요. 새 금액을 확인하고 다시 주문해 주세요.",
  PRICE_EXPIRED: "기준가가 만료됐어요. 갱신된 가격을 확인해 주세요.",
  TRADING_SUSPENDED: "현재 이 거래가 중단됐어요.",
  INSUFFICIENT_BALANCE: "예수금이 부족해요.",
  INSUFFICIENT_INVENTORY: "매수 가능한 조각이 부족해요.",
  INSUFFICIENT_UNITS: "보유한 조각이 부족해요.",
  INSUFFICIENT_REDEMPTION_FUNDS: "플랫폼의 환매 준비금이 부족해요.",
  IDEMPOTENCY_KEY_CONFLICT:
    "기존 주문과 정보가 달라요. 거래 내역을 확인해 주세요.",
};
