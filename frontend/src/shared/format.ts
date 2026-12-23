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
