<script setup lang="ts">
import { computed, ref } from "vue";
import { energy, won } from "@/shared/format";
import StRow from "@/shared/ui/StRow.vue";
import StState from "@/shared/ui/StState.vue";
import OutputChart from "./OutputChart.vue";
import {
  type Plant,
  type Generation,
  shift,
  todayKst,
  useDetail,
  useSeries,
} from "./data";

const { plant } = defineProps<{ plant: Plant }>();
const day = ref(plant.dataAsOf ?? todayKst());
const month = computed(() => day.value.slice(0, 7));
const period = computed(() => `from=${day.value}&to=${shift(day.value, 1)}`);
const next = computed(() => shift(month.value + "-01", 0, 1).slice(0, 7));
const market = computed(() =>
  plant.marketRegion === "MAINLAND" || plant.marketRegion === "JEJU"
    ? plant.marketRegion
    : null,
);
const output = useDetail<Generation>(
  () =>
    `/plants/${plant.plantId}/generation?${period.value}&granularity=HOURLY`,
  (v) => Array.isArray(v.items),
);
const smp = useSeries<{ period: string; priceKrwPerKwh: number | null }>(() =>
  market.value
    ? `/market/smp?${period.value}&granularity=HOURLY&region=${market.value}`
    : null,
);
const rec = useSeries<{ priceKrwPerRec: number | null; dataStatus: string }>(
  () => `/market/rec?${period.value}&granularity=DAILY&region=NATIONAL`,
);
const revenue = useSeries<{
  totalRevenueKrw: number | null;
  dataStatus: string;
}>(
  () =>
    `/plants/${plant.plantId}/revenue?fromMonth=${month.value}&toMonth=${next.value}`,
);
const sales = computed(() => revenue.value?.items[0]);
const certificate = computed(() => rec.value?.items[0]);
function choose(e: Event) {
  const input = e.target as HTMLInputElement;
  if (input.validity.valid && /^\d{4}-\d{2}-\d{2}$/.test(input.value))
    day.value = input.value;
  else input.value = day.value;
}
</script>
<template>
  <section>
    <h2>시간별 발전 실적</h2>
    <label
      >조회일 · KST<input
        type="date"
        min="1000-01-01"
        :max="todayKst()"
        :value="day"
        @change="choose"
    /></label>
    <StState v-if="output.error" status="error" @retry="output.retry" />
    <StState v-else-if="!output.value" status="loading" />
    <template v-else>
      <p>
        하루 발전량
        {{ output.value.dataStatus === "PARTIAL" ? " · 일부 수집" : "" }}
      </p>
      <strong>{{ energy(output.value.totalGenerationKwh) }}</strong>
      <OutputChart
        v-if="output.value.items.length"
        hourly
        :items="output.value.items"
      />
      <StState v-else status="empty" />
    </template>
    <StState
      v-if="rec.error"
      status="error"
      title="REC 조회 실패"
      @retry="rec.retry"
    />
    <StRow
      v-else
      label="전국 REC 단가"
      :value="
        !rec.value
          ? '조회 중'
          : certificate?.dataStatus === 'NON_TRADING'
            ? '비거래일'
            : won(certificate?.priceKrwPerRec)
      "
    />
    <StState
      v-if="revenue.error"
      status="error"
      title="발전 수익 조회 실패"
      @retry="revenue.retry"
    />
    <template v-else>
      <StRow
        :label="month + ' 추정 수익'"
        :value="!revenue.value ? '조회 중' : won(sales?.totalRevenueKrw)"
      />
      <p v-if="sales?.dataStatus === 'PARTIAL'">
        일부 수집된 자료를 기준으로 해요.
      </p>
    </template>
  </section>
  <section v-if="output.value?.items.length">
    <h2 v-if="market">
      시간별 발전량과 {{ market === "JEJU" ? "제주" : "육지" }} 전력 가격
    </h2>
    <template v-else
      ><h2>시간별 발전량</h2>
      <p>전력 시장이 등록되지 않아 SMP를 표시할 수 없어요.</p></template
    >
    <StState
      v-if="smp.error"
      status="error"
      title="SMP 조회 실패"
      @retry="smp.retry"
    />
    <table>
      <thead>
        <tr>
          <th>시작 시각</th>
          <th>발전량 (kWh)</th>
          <th v-if="market">SMP (원/kWh)</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in output.value.items" :key="row.period">
          <th scope="row">{{ row.period.slice(11, 16) }}</th>
          <td>
            {{
              row.generationKwh?.toLocaleString("ko-KR", {
                maximumFractionDigits: 6,
              }) ?? "결측"
            }}
          </td>
          <td v-if="market">
            {{
              smp.error
                ? "조회 실패"
                : !smp.value
                  ? "조회 중"
                  : (smp.value.items.find((i) => i.period === row.period)
                      ?.priceKrwPerKwh ?? "결측")
            }}
          </td>
        </tr>
      </tbody>
    </table>
  </section>
</template>
<style scoped>
label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 12px 0 20px;
  font-size: 14px;
}
input {
  padding: 8px;
  min-height: 44px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: white;
}
strong {
  font-size: 28px;
  color: var(--brand);
}
p {
  font-size: 13px;
  color: var(--muted);
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  text-align: right;
  margin-top: 12px;
  table-layout: fixed;
}
th,
td {
  padding: 10px 2px;
  border-bottom: 1px solid var(--line);
}
thead {
  color: var(--muted);
}
th:first-child {
  text-align: left;
  width: 24%;
}
</style>
