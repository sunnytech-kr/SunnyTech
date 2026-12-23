<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { energy } from "@/shared/format";
import type { Generation } from "./data";
const props = defineProps<{
  items: Generation["items"];
  hourly?: boolean;
  daily?: boolean;
  forecast?: number;
}>();
const gradient = useId();
const selected = ref<number>();
watch(
  () => props.items,
  () => (selected.value = undefined),
);
const values = computed(() => [
  ...props.items.map((i) => i.generationKwh),
  ...(props.forecast == null ? [] : [props.forecast]),
]);
const step = computed(() => {
  const raw = Math.max(0, ...values.value.map((v) => v ?? 0)) / 4 || 1;
  const scale = 10 ** Math.floor(Math.log10(raw));
  return Math.ceil(raw / scale) * scale;
});
function x(i: number) {
  return values.value.length === 1 ? 50 : (i * 100) / (values.value.length - 1);
}
function y(v: number) {
  return 100 - (25 * v) / step.value;
}
const segments = computed(() => {
  const lines: { start: number; end: number; path: string }[] = [];
  values.value.forEach((v, i) => {
    if (v == null || i >= props.items.length) return;
    const prev = lines.at(-1);
    if (!prev || prev.end !== i - 1)
      lines.push({ start: i, end: i, path: `M${x(i)},${y(v)}` });
    else {
      prev.path += ` L${x(i)},${y(v)}`;
      prev.end = i;
    }
  });
  return lines;
});
const last = computed(() => props.items.length - 1);
const ticks = computed(() => {
  const n = values.value.length;
  return Array.from({ length: Math.min(n, 4) }, (_, i) =>
    Math.round((i * (n - 1)) / Math.max(1, Math.min(n, 4) - 1)),
  );
});
function label(i: number) {
  const period = props.items[i]?.period;
  if (!period) return "예측";
  return props.hourly
    ? period.slice(11, 13) + "시"
    : props.daily
      ? period.slice(5, 10).replace("-", ".")
      : period.slice(5, 7) + "월";
}
function describe(i: number) {
  const v = values.value[i];
  return (
    (i > last.value ? "1개월 AI 예측" : label(i)) +
    " · " +
    (v == null ? "결측" : energy(v))
  );
}
function pick(e: PointerEvent) {
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect();
  selected.value = Math.round(
    Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width)) *
      (values.value.length - 1),
  );
}
</script>
<template>
  <div class="chart">
    <div class="axis">
      <span v-for="i in [4, 3, 2, 1, 0]" :key="i">{{
        (step * i).toLocaleString("ko-KR", { maximumSignificantDigits: 4 })
      }}</span>
    </div>
    <div
      class="plot"
      role="slider"
      tabindex="0"
      aria-label="발전량"
      aria-valuemin="0"
      :aria-valuemax="values.length - 1"
      :aria-valuenow="selected ?? 0"
      :aria-valuetext="describe(selected ?? 0)"
      @pointerdown="pick"
      @pointermove="pick"
      @pointerleave="$event.pointerType === 'mouse' && (selected = undefined)"
      @blur="selected = undefined"
      @keydown.right.prevent="
        selected = Math.min(values.length - 1, (selected ?? 0) + 1)
      "
      @keydown.left.prevent="selected = Math.max(0, (selected ?? 0) - 1)"
      @keydown.esc="selected = undefined"
    >
      <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
        <defs>
          <linearGradient :id="gradient" x2="0" y2="1">
            <stop stop-color="currentColor" stop-opacity=".2" />
            <stop offset="1" stop-color="currentColor" stop-opacity=".04" />
          </linearGradient>
        </defs>
        <path
          v-for="i in [0, 25, 50, 75, 100]"
          :key="i"
          :d="'M0,' + i + 'H100'"
          stroke="var(--line)"
        />
        <g v-for="line in segments" :key="line.start">
          <path
            :d="line.path + ' V100 H' + x(line.start) + ' Z'"
            :fill="'url(#' + gradient + ')'"
          />
          <path
            :d="line.path"
            stroke="currentColor"
            stroke-width="2.6"
            fill="none"
            stroke-linejoin="round"
          />
        </g>
        <template v-if="forecast != null">
          <path
            :d="'M' + x(last) + ',0 V100'"
            stroke="var(--muted)"
            stroke-dasharray="3 4"
          />
          <path
            v-if="values[last] != null"
            :d="'M' + x(last) + ',' + y(values[last]!) + ' L100,' + y(forecast)"
            stroke="#38ae91"
            stroke-width="2.2"
            stroke-dasharray="5 3"
          />
        </template>
      </svg>
      <template v-for="(v, i) in values" :key="i">
        <i
          v-if="
            v == null ||
            i >= last ||
            i === selected ||
            segments.some((s) => s.start === i && s.end === i)
          "
          :class="{ missing: v == null, predicted: i > last }"
          :style="{ left: x(i) + '%', top: (v == null ? 100 : y(v)) + '%' }"
        />
      </template>
      <small
        v-for="i in ticks"
        :key="i"
        :style="{ left: x(i) + '%', transform: 'translateX(-' + x(i) + '%)' }"
        >{{ label(i) }}</small
      >
      <output v-if="selected != null">{{ describe(selected) }}</output>
    </div>
  </div>
  <div class="legend">
    실제 발전량 <span v-if="forecast != null">1개월 AI 예측</span>
  </div>
  <p v-if="items.some((i) => i.generationKwh == null)">
    회색 점은 자료가 없는 구간이에요.
  </p>
  <p v-if="items.some((i) => i.dataStatus === 'PARTIAL')">
    일부 구간은 수집된 실적만 포함해요.
  </p>
  <details v-if="!hourly">
    <summary>{{ daily ? "일별" : "월별" }} 수치 확인</summary>
    <div v-for="item in items" :key="item.period">
      <span
        >{{ item.period
        }}{{ item.dataStatus === "PARTIAL" ? " · 일부 수집" : "" }}</span
      >
      <b>{{
        item.generationKwh == null ? "결측" : energy(item.generationKwh)
      }}</b>
    </div>
  </details>
</template>
<style scoped>
.chart {
  display: flex;
  gap: 10px;
  margin: 28px 4px 34px 0;
  color: var(--muted);
  font-size: 11px;
}
.axis {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  text-align: right;
  line-height: 0;
}
.plot {
  position: relative;
  flex: 1;
  height: 130px;
  color: var(--brand);
  touch-action: pan-y;
  cursor: crosshair;
}
svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}
path {
  vector-effect: non-scaling-stroke;
}
i {
  position: absolute;
  width: 8px;
  height: 8px;
  background: currentColor;
  border-radius: 50%;
  transform: translate(-50%, -50%);
}
.predicted {
  background: #38ae91;
}
.missing {
  background: white;
  border: 1px solid var(--muted);
}
small {
  position: absolute;
  top: calc(100% + 7px);
  font-size: 11px;
  white-space: nowrap;
  color: var(--muted);
}
output {
  position: absolute;
  top: -21px;
  right: 0;
  background: var(--brand);
  color: white;
  padding: 3px 7px;
  border-radius: 6px;
  font-size: 12px;
  pointer-events: none;
}
.legend,
.legend span {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--muted);
  font-size: 12px;
}
.legend span {
  margin-left: 10px;
}
.legend::before,
.legend span::before {
  content: "";
  width: 16px;
  border-top: 3px solid var(--brand);
}
.legend span::before {
  border-top: 2px dashed #38ae91;
}
p {
  color: var(--muted);
  font-size: 12px;
}
details {
  font-size: 13px;
  color: var(--muted);
}
summary {
  cursor: pointer;
  line-height: 44px;
}
details div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 0;
}
</style>
