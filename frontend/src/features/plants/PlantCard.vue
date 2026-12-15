<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
import StBadge from "@/shared/ui/StBadge.vue";
defineProps<{
  id: number;
  region: string;
  name: string;
  risk: "낮음" | "보통" | "높음" | null;
  annualYield: string | null;
  dividend: string | null;
  price: string;
}>();
</script>
<template>
  <RouterLink :to="'/plants/' + id" class="plant">
    <div class="head">
      <div>
        <small>{{ region }} · 가상 태양광</small>
        <h3>{{ name }}</h3>
        <StBadge
          :tone="risk === '낮음' ? 'positive' : risk ? 'warning' : 'neutral'"
          >{{ risk ? "변동성 " + risk : "위험도 미산출" }}</StBadge
        >
      </div>
      <div class="rate">
        <small>예상 연 배당수익률</small>
        <strong v-if="annualYield">{{ annualYield }}</strong>
        <b v-else>미산출</b>
      </div>
    </div>
    <div class="row split">
      <small>조각당 연 예상 배당</small><b>{{ dividend ?? "미산출" }}</b>
    </div>
    <div class="row">
      <small>기준가 {{ price }}</small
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
  flex: none;
}
.rate strong {
  font-size: 32px;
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
</style>
