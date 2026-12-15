import { api, ApiError } from "@/shared/api/client";

interface Summary {
  availableCashKrw: number;
  totalHoldingValueKrw: number | null;
  totalAssetsKrw: number | null;
  paidDividendsKrw: number;
  realizedPnlKrw: number;
  unrealizedPnlKrw: number | null;
  totalPnlKrw: number | null;
  totalReturnPct: number | null;
  valuedAt: string;
}
interface Holding {
  plantId: number;
  plantName: string;
  quantity: number;
  currentUnitPriceKrw: number | null;
  marketValueKrw: number | null;
  unrealizedPnlKrw: number | null;
  returnPct: number | null;
  priceExpired: boolean;
  priceVersion: string | null;
}
interface Trade {
  tradeId: number;
  plantName: string;
  side: "BUY" | "REDEEM";
  quantity: number;
  amountKrw: number;
  realizedPnlKrw: number | null;
  executedAt: string;
}

export async function portfolio(signal: AbortSignal) {
  const [summary, holdings] = await Promise.all([
    api("/portfolio", { signal }) as Promise<Summary>,
    api("/portfolio/holdings", { signal }) as Promise<{ items: Holding[] }>,
  ]);
  if (
    !Number.isSafeInteger(summary?.availableCashKrw) ||
    !Array.isArray(holdings?.items) ||
    !holdings.items.every(
      (h) => Number.isSafeInteger(h.plantId) && h.plantId > 0 && h.quantity > 0,
    )
  )
    throw new ApiError("invalid");
  return { summary, holdings: holdings.items };
}

export async function trades(page: number, signal: AbortSignal) {
  const result = (await api(`/trades?page=${page}&size=10`, { signal })) as {
    items: Trade[];
    hasNext: boolean;
  };
  if (
    !Array.isArray(result?.items) ||
    !result.items.every((t) => t.side === "BUY" || t.side === "REDEEM")
  )
    throw new ApiError("invalid");
  return result;
}
