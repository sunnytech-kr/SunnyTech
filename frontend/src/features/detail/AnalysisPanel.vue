<script setup lang="ts">
import { computed } from "vue";
import {
  energy,
  kst,
  percent,
  formatReturnExplanation,
  returnRate,
  won,
} from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import StBadge from "@/shared/ui/StBadge.vue";
import StRow from "@/shared/ui/StRow.vue";
import type { Plant, useForecast } from "./data";
const props = defineProps<{
  plant: Plant;
  expanded: boolean;
  analysis: ReturnType<typeof useForecast>;
}>();
const explanation = computed(() => {
  const value = props.analysis.value;
  if (
    !value ||
    !["COMPLETED", "FALLBACK"].includes(value.analysisStatus) ||
    typeof value.explanation !== "string" ||
    !value.explanation.trim() ||
    value.explanation.length > 500
  )
    return null;
  return formatReturnExplanation(
    value.explanation,
    value.expectedAnnualDividendYieldPct,
  );
});
const risk = { LOW: "낮음", MEDIUM: "보통", HIGH: "높음" };
</script>
<template>
  <section>
    <StState
      v-if="analysis.error"
      status="error"
      :title="
        analysis.error.code === 'FORECAST_UNAVAILABLE'
          ? '현재 예측할 수 없어요'
          : 'AI 분석을 불러오지 못했어요'
      "
      @retry="analysis.retry"
    />
    <StState
      v-else-if="!analysis.value || analysis.value.analysisStatus === 'PENDING'"
      status="loading"
      title="분석 준비 중"
    />
    <template v-else>
      <div class="top">
        <h2>모의 배당 분석</h2>
        <StBadge
          :tone="analysis.value.riskLevel === 'LOW' ? 'positive' : 'neutral'"
          >{{
            analysis.value.riskLevel
              ? "변동성 " + risk[analysis.value.riskLevel]
              : "위험도 미산출"
          }}</StBadge
        >
      </div>
      <p>산출 {{ kst(analysis.value.asOf) }}</p>
      <h3>향후 {{ analysis.value.horizonMonths }}개월 예상 배당수익률</h3>
      <strong>{{
        returnRate(analysis.value.expectedAnnualDividendYieldPct)
      }}</strong>
      <p>
        조각당 예상 배당 {{ won(analysis.value.estimatedDividendKrw) }} · 기준가
        {{ won(plant.unitPriceKrw) }}
      </p>
      <div v-if="explanation" class="note">
        <h3>
          {{
            analysis.value.analysisStatus === "COMPLETED"
              ? "AI 발전소 분석 리포트"
              : "기본 설명"
          }}
        </h3>
        <p>{{ explanation }}</p>
      </div>
      <p v-else>분석 설명을 불러오지 못했어요.</p>
      <p>
        모의 배당은 예상치이며 기준가 변동에 따른 매매 손익은 포함하지 않아요.
      </p>
      <template v-if="expanded">
        <h3>배당과 기준가 산출 근거</h3>
        <p>실적 기준일 {{ analysis.value.dataAsOf }}</p>
        <StRow
          label="예측 발전량"
          :value="energy(analysis.value.forecastGenerationKwh)"
        />
        <StRow
          label="전력 판매 수익"
          :value="won(analysis.value.estimatedSmpRevenueKrw)"
        />
        <StRow
          label="REC 수익"
          :value="won(analysis.value.estimatedRecRevenueKrw)"
        />
        <StRow
          label="운영비"
          :value="won(analysis.value.estimatedOperatingCostKrw)"
        />
        <StRow
          label="예상 배분 가능액"
          :value="won(analysis.value.estimatedDistributableIncomeKrw)"
        />
        <StRow
          label="할인율"
          :value="percent(analysis.value.assumptions?.discountRatePct)"
        />
        <StRow
          label="조각당 추정 가치"
          :value="won(analysis.value.estimatedUnitValueKrw)"
        />
        <p v-for="warning in analysis.value.warnings" :key="warning">
          {{ warning }}
        </p>
      </template>
      <RouterLink
        v-else
        :to="{ name: 'analysis', params: { plantId: plant.plantId } }"
        >배당 산출 근거 보기 →</RouterLink
      >
    </template>
  </section>
</template>
<style scoped>
.top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
strong {
  font-size: 36px;
  color: var(--brand);
  letter-spacing: -0.04em;
}
h3 {
  font-size: 15px;
  margin: 20px 0 4px;
}
p {
  font-size: 13px;
  color: var(--muted);
  margin-top: 4px;
}
.note {
  background: var(--tint);
  border-radius: var(--radius-md);
  padding: 12px;
  margin-top: 12px;
  font-size: 13px;
  color: var(--brand);
}
.note h3 {
  margin: 0;
}
.note p {
  white-space: pre-line;
  overflow-wrap: anywhere;
  font-size: 14px;
  line-height: 1.65;
  color: var(--deep);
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
