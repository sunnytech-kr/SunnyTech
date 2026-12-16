<script setup lang="ts">
import { computed } from "vue";
import { energy } from "@/shared/format";
import type { Generation } from "./data";
const props = defineProps<{ items: Generation["items"]; hourly?: boolean }>();
const max = computed(() =>
  Math.max(1, ...props.items.map((item) => item.generationKwh ?? 0)),
);
function label(period: string) {
  return props.hourly ? period.slice(11, 13) + "시" : period.slice(5, 7) + "월";
}
</script>
<template>
  <div class="chart" :class="{ hourly }">
    <div
      v-for="point in items"
      :key="point.period"
      :title="point.period + ' · ' + energy(point.generationKwh)"
      :aria-label="label(point.period) + ' ' + energy(point.generationKwh)"
      role="img"
    >
      <div class="track">
        <span
          :class="{ missing: point.generationKwh == null }"
          :style="{ height: ((point.generationKwh ?? 0) / max) * 100 + '%' }"
        ></span>
      </div>
      <small>{{ label(point.period) }}</small>
    </div>
  </div>
  <p v-if="items.some((i) => i.generationKwh == null)">
    회색 점선은 자료가 없는 구간이에요.
  </p>
  <p v-if="items.some((i) => i.dataStatus === 'PARTIAL')">
    일부 구간은 수집된 실적만 포함해요.
  </p>
  <details v-if="!hourly">
    <summary>월별 수치 확인</summary>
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
  justify-content: space-between;
  gap: 8px;
  margin: 16px 0 6px;
  color: var(--muted);
  text-align: center;
  font-size: 14px;
}
.chart > div {
  flex: 1;
  min-width: 0;
}
.track {
  height: 100px;
  display: flex;
  align-items: end;
  background: var(--canvas);
  border-radius: 5px;
  overflow: hidden;
}
.track span {
  width: 100%;
  background: var(--brand);
  border-radius: 5px;
  min-height: 2px;
}
.chart > div:last-child span {
  background: var(--sun);
}
.chart .track .missing {
  background: transparent;
  border-top: 2px dashed var(--muted);
}
.hourly {
  gap: 3px;
  padding-bottom: 18px;
}
.hourly > div {
  position: relative;
}
.hourly small {
  display: none;
  position: absolute;
  white-space: nowrap;
}
.hourly > div:nth-child(4n + 1) small {
  display: block;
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
