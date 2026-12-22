const decimal = new Intl.NumberFormat("ko-KR", { maximumFractionDigits: 12 });

export function pnlWon(value: number | null) {
  return value != null && Number.isFinite(value)
    ? decimal.format(value) + "원"
    : "—";
}

// Match the statement's 12-place accounting precision without converting
// potentially 512-digit numerator and denominator strings to Number.
export function rawWon(n: string | null, d: string | null) {
  if (!n || !d || !/^(0|-?[1-9]\d*)$/.test(n) || !/^[1-9]\d*$/.test(d))
    return "—";
  const scale = 10n ** 12n;
  const denominator = BigInt(d);
  const magnitude = BigInt(n.replace(/^-/, ""));
  const rounded = (magnitude * scale + denominator / 2n) / denominator;
  const fraction = String(rounded % scale)
    .padStart(12, "0")
    .replace(/0+$/, "");
  const sign = n.startsWith("-") && rounded !== 0n ? "-" : "";
  return (
    sign +
    (rounded / scale).toLocaleString("ko-KR") +
    (fraction ? "." + fraction : "") +
    "원"
  );
}
