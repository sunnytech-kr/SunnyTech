import { won } from "@/shared/format";

export function pnlWon(value: number | null) {
  if (value == null || !Number.isFinite(value)) return "—";
  const formatted = won(value);
  return formatted === "-0원" ? "0원" : formatted;
}

// Round directly to the six display places without converting
// potentially 512-digit numerator and denominator strings to Number.
export function rawWon(n: string | null, d: string | null) {
  if (!n || !d || !/^(0|-?[1-9]\d*)$/.test(n) || !/^[1-9]\d*$/.test(d))
    return "—";
  const scale = 10n ** 6n;
  const denominator = BigInt(d);
  const magnitude = BigInt(n.replace(/^-/, ""));
  const rounded = (magnitude * scale + denominator / 2n) / denominator;
  const fraction = String(rounded % scale)
    .padStart(6, "0")
    .replace(/0+$/, "");
  const sign = n.startsWith("-") && rounded !== 0n ? "-" : "";
  return (
    sign +
    (rounded / scale).toLocaleString("ko-KR") +
    (fraction ? "." + fraction : "") +
    "원"
  );
}
