<script setup lang="ts">
import { computed, ref } from "vue";
import { Sun } from "@lucide/vue";
import { kst, won } from "@/shared/format";
import type { dividends } from "./api";
const props = defineProps<{ list: Awaited<ReturnType<typeof dividends>> }>();
const years = computed(() => {
  const byYear = new Map<
    string,
    { months: (number | null)[]; count: number; total: number }
  >();
  for (const entry of props.list.items) {
    if (entry.status !== "PAID" || entry.paidAmountKrw == null) continue;
    const date = kst(entry.paidAt);
    if (date === "미산출") continue;
    const year = date.slice(0, 4),
      index = Number(date.slice(5, 7)) - 1;
    const data = byYear.get(year) ?? {
      months: Array<number | null>(12).fill(null),
      count: 0,
      total: 0,
    };
    data.months[index] = (data.months[index] ?? 0) + entry.paidAmountKrw;
    data.count++;
    data.total += entry.paidAmountKrw;
    byYear.set(year, data);
  }
  return [...byYear.entries()].sort(([a], [b]) => b.localeCompare(a));
});
const selected = ref("");
const current = computed(
  () => years.value.find(([y]) => y === selected.value) ?? years.value[0],
);
const max = computed(() =>
  Math.max(1, ...(current.value?.[1].months ?? []).map((v) => v ?? 0)),
);
</script>
<template>
  <template v-if="current">
    <div class="paid">
      <Sun :size="34" aria-hidden="true" />
      {{ current[0] }}년 확인된 모의 배당
      <strong>{{ won(current[1].total) }}</strong>
      지급 완료 {{ current[1].count }}건 ·
      {{ list.totalPages > 1 ? "현재 페이지 기준" : "가상 계좌 기준" }}
    </div>
    <section aria-label="월별 지급 내역">
      <header>
        <h2>월별 지급 내역</h2>
        <select
          v-if="years.length > 1"
          :value="current[0]"
          @change="selected = ($event.target as HTMLSelectElement).value"
          aria-label="지급 연도"
        >
          <option disabled value="">연도 선택</option>
          <option v-for="[y] in years" :key="y" :value="y">{{ y }}년</option>
        </select>
        <b v-else>{{ current[0] }}년</b>
      </header>
      <p>지급일 기준 · 단위: 원</p>
      <ol>
        <li v-for="(v, i) in current[1].months" :key="i">
          <span class="plot">
            <span v-if="v == null" aria-hidden="true">—</span>
            <span v-else-if="v === 0">0</span>
            <span
              v-else
              class="bar"
              :style="{ height: (v / max) * 100 + '%' }"
            ></span>
          </span>
          <button
            v-if="v != null"
            :aria-label="i + 1 + '월 ' + won(v)"
            type="button"
          >
            {{ i + 1 }}<span class="tip">{{ i + 1 }}월 {{ won(v) }}</span>
          </button>
          <span v-else class="month" :aria-label="i + 1 + '월 미제공'">{{
            i + 1
          }}</span>
        </li>
      </ol>
      <p>— 는 지급 자료가 없는 달이에요.</p>
      <p v-if="list.totalPages > 1">
        다른 페이지의 지급액은 합계와 그래프에서 제외했어요.
      </p>
    </section>
  </template>
</template>
<style scoped>
.paid,
section {
  padding: 20px;
  border-radius: var(--radius-lg);
  font-size: 14px;
  background: white;
}
.paid {
  background: var(--brand);
  color: var(--tint);
}
.paid svg {
  float: right;
  color: var(--sun);
}
strong {
  display: block;
  color: white;
  font-size: 32px;
  margin: 8px 0 18px;
}
header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
b,
select {
  color: var(--brand);
  font: inherit;
  font-weight: 700;
}
p {
  font-size: 13px;
  color: var(--muted);
  margin-top: 8px;
}
ol {
  display: grid;
  grid-template-columns: repeat(12, 1fr);
  list-style: none;
  text-align: center;
  padding: 0;
  position: relative;
  margin: 42px 0 0;
  font-size: 13px;
  color: var(--muted);
}
.plot {
  height: 96px;
  display: flex;
  align-items: end;
  justify-content: center;
  background: repeating-linear-gradient(
    0deg,
    var(--line) 0 1px,
    transparent 1px 32px
  );
}
.bar {
  width: 64%;
  background: var(--brand);
  border-radius: 5px 5px 0 0;
  min-height: 2px;
}
button,
.month {
  display: grid;
  place-items: center;
  height: 44px;
  width: 100%;
}
button {
  color: var(--brand);
  font-weight: 700;
}
.tip {
  display: none;
  position: absolute;
  top: -30px;
  right: 0;
}
button:focus .tip,
button:hover .tip,
ol:not(:focus-within):not(:hover) li:has(button):not(:has(~ li button)) .tip {
  display: block;
}
</style>
