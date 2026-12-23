<script setup lang="ts">
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { ChevronRight } from "@lucide/vue";
import StBadge from "@/shared/ui/StBadge.vue";
import { computed } from "vue";
import { type Product, regionLabel } from "./catalog";
import { returnRate, won, shares } from "@/shared/format";
const props = defineProps<{ item: Product; priority?: boolean }>();
const risk = computed(() => {
  const labels: Record<string, string> = {
    LOW: "낮음",
    MEDIUM: "보통",
    MODERATE: "보통",
    HIGH: "높음",
  };
  return props.item.riskLevel
    ? (labels[props.item.riskLevel] ?? props.item.riskLevel)
    : null;
});
</script>
<template>
  <RouterLink :to="'/plants/' + item.plantId" class="plant">
    <PlantPhoto :priority="priority" :plant-id="item.plantId" />
    <div class="head">
      <div>
        <small>{{ regionLabel(item.region) }} · 태양광</small>
        <h3>{{ item.name }}</h3>
        <StBadge
          :tone="risk === '낮음' ? 'positive' : risk ? 'warning' : 'neutral'"
          >{{
            risk
              ? "변동성 " + risk
              : item.riskLevel === undefined
                ? "위험도 상세 확인"
                : "위험도 미산출"
          }}</StBadge
        >
      </div>
      <div class="rate">
        <small>예상 연 배당수익률</small>
        <strong v-if="item.expectedAnnualDividendYieldPct != null">{{
          returnRate(item.expectedAnnualDividendYieldPct)
        }}</strong>
        <b v-else>미산출</b>
      </div>
    </div>
    <div class="row split">
      <small>매수 가능 수량</small
      ><b>{{
        item.status === "ACTIVE" ? shares(item.availableUnits) : "거래 불가"
      }}</b>
    </div>
    <div class="row">
      <small>조각 기준가 {{ won(item.unitPriceKrw) }}</small
      ><span>상세 보기<ChevronRight :size="15" aria-hidden="true" /></span>
    </div>
  </RouterLink>
</template>
<style scoped>
.plant {
  display: block;
  padding: var(--space-4) 20px var(--space-3);
  border-radius: var(--radius-lg);
  background: white;
  box-shadow: var(--shadow);
  transition: box-shadow 0.15s;
}
.plant:hover {
  box-shadow: 0 5px 20px #00534f24;
}
.plant:active {
  background: var(--tint);
}
.head,
.row {
  display: flex;
  justify-content: space-between;
  gap: var(--space-2);
}
small {
  display: block;
  font-size: 13px;
  color: var(--muted);
}
h3 {
  margin: var(--space-1) 0 var(--space-2);
}
.rate {
  text-align: right;
  max-width: 51%;
  flex-shrink: 0;
}
.rate strong {
  color: var(--brand);
  font-size: clamp(24px, 7vw, 32px);
  line-height: 1.25;
  letter-spacing: -0.04em;
}
.rate b {
  display: block;
  margin-top: var(--space-2);
}
.row {
  align-items: center;
  font-size: 15px;
}
.row span {
  display: inline-flex;
  align-items: center;
  color: var(--brand);
  font-size: 13px;
  font-weight: 700;
}
.split {
  margin: var(--space-2) 0 6px;
  border-top: 1px solid var(--line);
  padding-top: var(--space-2);
}
@media (max-width: 375px) {
  .plant {
    padding-inline: var(--space-4);
  }
  small {
    font-size: 12px;
  }
}
@media (min-width: 768px) {
  .plant {
    display: flex;
    flex-direction: column;
  }
  .head {
    flex: 1;
  }
}
</style>
