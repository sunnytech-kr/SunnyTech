type Value = number | null | undefined;
const number = new Intl.NumberFormat("ko-KR", { maximumFractionDigits: 6 });
function unit(value: Value, suffix: string) {
  return value == null || !Number.isFinite(value)
    ? "미산출"
    : number.format(value) + suffix;
}
export function won(value: Value) {
  const formatted = unit(value, "원");
  return formatted === "-0원" ? "0원" : formatted;
}
export const shares = (value: Value) => unit(value, "조각");
export const energy = (value: Value) => unit(value, " kWh");
export const percent = (value: Value) => unit(value, "%");

const rateNumber = new Intl.NumberFormat("ko-KR", {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});
export function returnRate(value: Value) {
  if (value == null || !Number.isFinite(value)) return "미산출";
  const formatted = rateNumber.format(value);
  return (formatted === "-0.00" ? "0.00" : formatted) + "%";
}

// AnalysisService가 검증한 연간 배당수익률과 일치하는 숫자만 표시 형식을 맞춘다.
export function formatReturnExplanation(text: string, expectedRate: Value) {
  return text.replace(
    /([+-]?\d+(?:\.\d+)?)%/g,
    (match: string, raw: string) => {
      const value = Number(raw);
      if (!Number.isFinite(value) || value !== expectedRate) return match;
      const rate = returnRate(value);
      return (raw.startsWith("+") && rate !== "0.00%" ? "+" : "") + rate;
    },
  );
}

const korea = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Seoul",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});
export function kst(value: string | null | undefined) {
  if (!value || !/(Z|[+-]\d\d:\d\d)$/.test(value)) return "미산출";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "미산출" : korea.format(date) + " KST";
}
