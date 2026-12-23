import { api } from "@/shared/api/client";
export interface Product {
  plantId: number;
  name: string;
  region: string;
  unitPriceKrw: number;
  expectedAnnualDividendYieldPct: number | null;
  riskLevel?: string | null;
  availableUnits: number | null;
  status: string;
}
export interface Catalog {
  items: Product[];
  page: number;
  totalElements: number | null;
  totalPages: number;
  hasNext: boolean;
}
export const sorts = {
  NAME_ASC: "이름순",
  PRICE_ASC: "낮은 가격순",
  PRICE_DESC: "높은 가격순",
  DIVIDEND_YIELD_DESC: "배당률 높은순",
  DIVIDEND_YIELD_ASC: "배당률 낮은순",
};
export async function search(
  keyword: string,
  ai: boolean,
  sort: string,
  page: number,
  signal: AbortSignal,
  region = "",
) {
  const params = new URLSearchParams({ page: String(page), size: "20" });
  if (keyword) params.set("keyword", keyword);
  if (!ai && region) params.set("region", region);
  if (Object.hasOwn(sorts, sort)) {
    const split = sort.lastIndexOf("_");
    params.set("sortBy", sort.slice(0, split));
    params.set("sortDirection", sort.slice(split + 1));
  }
  const data = ai
    ? await api("/ai/search", {
        method: "POST",
        body: { query: keyword, page, size: 20 },
        signal,
      })
    : await api(`/plants?${params}`, { signal });
  if (
    !data ||
    typeof data !== "object" ||
    !("items" in data) ||
    !Array.isArray(data.items)
  )
    throw new Error("상품 정보를 확인할 수 없어요.");
  const catalog = data as Catalog;
  const items = catalog.items.filter((item) => item.status !== "CLOSED");
  if (items.length === catalog.items.length) return catalog;
  // 구버전 API의 다른 페이지에 포함된 거래 종료 상품 수는 알 수 없다.
  return {
    ...catalog,
    items,
    totalElements: catalog.totalPages > 1 ? null : items.length,
  };
}
export const regions: Record<string, string> = {
  JEONNAM: "전남",
  JEJU: "제주",
  SEOUL: "서울",
  BUSAN: "부산",
  DAEGU: "대구",
  INCHEON: "인천",
  GWANGJU: "광주",
  DAEJEON: "대전",
  ULSAN: "울산",
  SEJONG: "세종",
  JEONBUK: "전북",
  GYEONGBUK: "경북",
  GYEONGNAM: "경남",
  CHUNGNAM: "충남",
  CHUNGBUK: "충북",
  GYEONGGI: "경기",
  GANGWON: "강원",
};
const codes = new Map(
  Object.entries(regions).map(([code, label]) => [label, code]),
);
export function regionCode(region: string) {
  const code = region.toUpperCase();
  return Object.hasOwn(regions, code) ? code : (codes.get(region) ?? region);
}
export function regionLabel(region: string) {
  if (region === "LAND" || region === "MAINLAND") return "육지";
  return Object.hasOwn(regions, region) ? regions[region] : region;
}
