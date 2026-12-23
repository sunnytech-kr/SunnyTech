<script setup lang="ts">
import { computed } from "vue";
import { Sun } from "@lucide/vue";
import { kst, won } from "@/shared/format";
import type { dividends } from "./api";
const props = defineProps<{ list: Awaited<ReturnType<typeof dividends>> }>();
const selected = defineModel<string>({ required: true });
const years = computed(() => {
  const byYear = new Map<
    string,
    { months: (number | null)[]; count: number; total: number }
  >();
  // 구버전 응답은 목록 전체가 한 페이지에 있을 때만 합산한다.
  const rows =
    props.list.monthlyTotals ??
    (props.list.totalPages <= 1
      ? props.list.items.flatMap((entry) => {
          if (
            entry.status !== "PAID" ||
            entry.paidAmountKrw == null ||
            !entry.paidAt
          )
            return [];
          const date = kst(entry.paidAt);
          return date === "미산출"
            ? []
            : [
                {
                  month: date.slice(0, 7),
                  paidAmountKrw: entry.paidAmountKrw,
                  count: 1,
                },
              ];
        })
      : []);
  for (const entry of rows) {
    const date = entry.month;
    const year = date.slice(0, 4),
      index = Number(date.slice(5, 7)) - 1;
    const data = byYear.get(year) ?? {
      months: Array<number | null>(12).fill(null),
      count: 0,
      total: 0,
    };
    data.months[index] = (data.months[index] ?? 0) + entry.paidAmountKrw;
    data.count += entry.count;
    data.total += entry.paidAmountKrw;
    byYear.set(year, data);
  }
  return [...byYear.entries()].sort(([a], [b]) => b.localeCompare(a));
});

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
      지급 완료 {{ current[1].count }}건 · 가상 계좌 기준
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
    </section>
  </template>
  <p v-else-if="!list.monthlyTotals && list.totalPages > 1">
    전체 지급 내역의 연도별 합계를 불러올 수 없어요.
  </p>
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
