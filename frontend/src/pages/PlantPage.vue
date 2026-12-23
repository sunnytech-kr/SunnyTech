<script setup lang="ts">
import { regionLabel } from "@/features/plants/catalog";
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { computed, onUnmounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { kst, won } from "@/shared/format";
import StButton from "@/shared/ui/StButton.vue";
import StBadge from "@/shared/ui/StBadge.vue";
import StState from "@/shared/ui/StState.vue";
import AnalysisPanel from "@/features/detail/AnalysisPanel.vue";
import GenerationPanel from "@/features/detail/GenerationPanel.vue";
import HistoryPanel from "@/features/detail/HistoryPanel.vue";
import {
  type Plant,
  tradingLabel,
  useDetail,
  useForecast,
  usePriceHistory,
} from "@/features/detail/data";

const route = useRoute();
const router = useRouter();
const id = String(route.params.plantId);
const detail = useDetail<Plant>(
  () => `/plants/${id}`,
  (p) => String(p.plantId) === id && typeof p.name === "string",
);
const plant = computed(() => detail.value);
const panelId = route.name === "generation" ? null : id;
const analysis = useForecast(panelId);
const prices = usePriceHistory(panelId);
function refresh() {
  detail.retry();
  analysis.retry();
  prices.retry();
}
const expired = ref(false);
let timer: ReturnType<typeof setTimeout>;
function updateExpiry() {
  clearTimeout(timer);
  const end = plant.value?.validUntilAt;
  const remaining = end == null ? Infinity : Date.parse(end) - Date.now();
  expired.value = !(remaining > 0);
  if (remaining > 0 && Number.isFinite(remaining))
    timer = setTimeout(updateExpiry, Math.min(remaining, 2147483647));
}
watch(plant, updateExpiry);
onUnmounted(() => clearTimeout(timer));
function allowed(side: "BUY" | "REDEEM") {
  const p = plant.value;
  return (
    !!p &&
    !expired.value &&
    p.unitPriceKrw != null &&
    (side === "BUY"
      ? p.status === "ACTIVE" && p.buyable
      : ["ACTIVE", "SUSPENDED"].includes(p.status) && p.redeemable)
  );
}
function trade(side: "BUY" | "REDEEM") {
  updateExpiry();
  if (allowed(side))
    router.push({ name: "trade", params: { plantId: id }, query: { side } });
}
</script>
<template>
  <div class="page">
    <StState
      v-if="detail.error"
      status="error"
      :title="
        detail.error.status === 404
          ? '발전소를 찾을 수 없어요'
          : '발전소를 불러오지 못했어요'
      "
      @retry="refresh"
    />
    <StState v-else-if="!plant" status="loading" />
    <template v-else>
      <div class="intro">
        <PlantPhoto v-if="route.name === 'plant'" :plant-id="plant.plantId" />
        <h1>{{ plant.name }}</h1>
        <p>
          {{ plant.region ? regionLabel(plant.region) : "지역 미등록" }}
          · {{ plant.capacityKw }} kW · 기준가
          {{ won(plant.unitPriceKrw) }}
        </p>
      </div>
      <template v-if="route.name === 'generation'">
        <GenerationPanel :plant="plant" />
        <RouterLink
          class="link detail-link"
          :to="{ name: 'plant', params: { plantId: id } }"
          >발전소 상세로</RouterLink
        >
      </template>
      <template v-else>
        <AnalysisPanel
          :analysis="analysis"
          :plant="plant"
          :expanded="route.name === 'analysis'"
        />
        <RouterLink
          class="link"
          :to="{ name: 'simulation', params: { plantId: id } }"
          >투자 수익 시뮬레이션 →</RouterLink
        >
        <HistoryPanel :prices="prices" :plant="plant" />
        <aside>
          <div class="state">
            <StBadge :tone="allowed('BUY') ? 'positive' : 'warning'">{{
              expired
                ? "가격 만료"
                : allowed("BUY")
                  ? "거래 가능"
                  : plant.status === "ACTIVE"
                    ? "매수 불가"
                    : tradingLabel(plant.status)
            }}</StBadge>
            <button
              v-if="!allowed('BUY') || !allowed('REDEEM')"
              @click="refresh"
            >
              가격 새로고침
            </button>
            <span v-else-if="plant.validUntilAt"
              >{{ kst(plant.validUntilAt) }}까지</span
            >
          </div>
          <div class="actions">
            <StButton
              variant="secondary"
              :disabled="!allowed('REDEEM')"
              @click="trade('REDEEM')"
              >매도하기</StButton
            >
            <StButton :disabled="!allowed('BUY')" @click="trade('BUY')"
              >조각 매수하기</StButton
            >
          </div>
        </aside>
      </template>
    </template>
  </div>
</template>
<style scoped>
.page {
  padding: 20px var(--gutter) 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
}
.intro p {
  color: var(--muted);
  font-size: 14px;
  margin-top: 6px;
}
.page :deep(section) {
  background: white;
  padding: 18px;
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
  min-width: 0;
}
.link {
  background: var(--tint);
  color: var(--brand);
  font-weight: 700;
  padding: 14px;
  text-align: center;
  border-radius: var(--radius-md);
  margin-bottom: 4px;
}
.detail-link {
  display: grid;
  place-items: center;
  min-height: 52px;
  padding-block: 10px;
  margin-bottom: 14px;
}
aside {
  position: sticky;
  bottom: var(--tab-height);
  padding: 4px var(--gutter) 10px;
  margin-inline: calc(-1 * var(--gutter));
  background: white;
  border-top: 1px solid var(--line);
  z-index: 1;
}
.state {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  min-height: 44px;
  color: var(--muted);
}
.state button {
  min-height: 44px;
  color: var(--brand);
  font-weight: 700;
}
.actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.actions button {
  padding-inline: 8px;
  white-space: nowrap;
}
@media (max-height: 600px) {
  aside {
    padding-block: 0 4px;
  }
  .state {
    min-height: 28px;
  }
  .actions button {
    min-height: 44px;
    padding-block: 8px;
  }
  .page :deep(section button) {
    scroll-margin-bottom: calc(var(--tab-height) + 100px);
  }
}
</style>
