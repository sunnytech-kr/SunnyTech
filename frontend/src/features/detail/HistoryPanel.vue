<script setup lang="ts">
import { computed, ref } from "vue";
import { kst, won } from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import OutputChart from "./OutputChart.vue";
import {
  type Forecast,
  type Plant,
  type Generation,
  type usePriceHistory,
  shift,
  todayKst,
  tradingLabel,
  useDetail,
} from "./data";
const { plant } = defineProps<{
  plant: Plant;
  prices: ReturnType<typeof usePriceHistory>;
}>();
const last = plant.dataAsOf ?? todayKst();
const daily = ref(false);
const first = computed(() =>
  daily.value ? shift(last, -13) : shift(last.slice(0, 7) + "-01", 0, -5),
);
const forecast = useDetail<Forecast>(
  () => `/plants/${plant.plantId}/analysis?horizonMonths=1&units=1`,
  (v) =>
    v.horizonMonths === 1 &&
    v.dataAsOf === last &&
    Number.isFinite(v.forecastGenerationKwh),
);

const past = useDetail<Generation>(
  () =>
    `/plants/${plant.plantId}/generation?from=${first.value}&to=${shift(last, 1)}&granularity=${daily.value ? "DAILY" : "MONTHLY"}`,
  (v) => Array.isArray(v.items),
);
</script>
<template>
  <section>
    <header>
      <h2>발전량 · kWh</h2>
      <div>
        <button :aria-pressed="!daily" @click="daily = false">월별</button
        ><button :aria-pressed="daily" @click="daily = true">일별</button>
      </div>
    </header>
    <p>{{ first }} ~ {{ last }}</p>
    <StState v-if="past.error" status="error" @retry="past.retry" />
    <StState v-else-if="!past.value" status="loading" />
    <StState
      v-else-if="
        !past.value.items.length || past.value.dataStatus === 'UNAVAILABLE'
      "
      status="empty"
      title="수집된 실적이 없어요"
    />
    <OutputChart
      v-else
      :daily="daily"
      :forecast="daily ? undefined : forecast.value?.forecastGenerationKwh"
      :items="past.value.items"
    />
    <RouterLink :to="{ name: 'generation', params: { plantId: plant.plantId } }"
      >시간별 실적 보기 →</RouterLink
    >
  </section>
  <section>
    <h2>기준가와 거래 상태</h2>
    <p>이번 달 포함 최근 12개월 · 최신순</p>
    <StState v-if="prices.error" status="error" @retry="prices.retry" />
    <StState v-else-if="!prices.value" status="loading" />
    <StState
      v-else-if="!prices.value.items.length"
      status="empty"
      title="기간 내 변경 이력이 없어요"
    />
    <ol v-else tabindex="0" aria-label="기준가 이력">
      <li v-for="(price, i) of prices.value.items.slice().reverse()" :key="i">
        <span
          >{{ kst(price.effectiveAt) }}<br />{{
            tradingLabel(price.tradingStatus)
          }}</span
        >
        <b>{{ won(price.unitPriceKrw) }}</b>
      </li>
    </ol>
  </section>
</template>
<style scoped>
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
}
button {
  min-width: 44px;
  min-height: 44px;
  background: transparent;
  color: var(--muted);
  font-size: 14px;
  border-radius: 12px;
  border: 0;
}
button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--brand);
  font-weight: 700;
}
p,
span {
  font-size: 13px;
  color: var(--muted);
  margin-top: 4px;
}
ol {
  list-style: none;
  margin: 10px 0 0;
  padding: 0;
  max-height: 250px;
  overflow-y: auto;
}
li {
  padding: 8px 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
li + li {
  border-top: 1px solid var(--line);
}
a {
  display: flex;
  align-items: center;
  min-height: 44px;
  color: var(--brand);
  font-size: 14px;
  font-weight: 700;
  margin-bottom: -8px;
}
</style>
