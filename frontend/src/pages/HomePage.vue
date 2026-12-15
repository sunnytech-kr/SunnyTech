<script setup lang="ts">
import { won, shares, percent } from "@/shared/format";
import PlantCard from "@/features/plants/PlantCard.vue";
const examples = [
  {
    id: 1,
    region: "전남 해남",
    name: "해남 햇살발전소",
    risk: "낮음",
    annualYield: percent(6.4),
    dividend: won(640),
    price: won(10000),
  },
  {
    id: 2,
    region: "제주 서부",
    name: "제주 햇살발전소",
    risk: "보통",
    annualYield: percent(7.2),
    dividend: won(720),
    price: won(10000),
  },
] as const;
</script>
<template>
  <section class="intro">
    <h1>태양광에 투자하기</h1>
    <div class="summary">
      <p>가상 태양광 · 모의투자로 시작하기</p>
      <strong>{{ shares(1) }} {{ won(10000) }}</strong>
      <small>예상 수익과 변동 위험을 함께 비교하세요.</small>
    </div>
  </section>
  <section class="products" aria-label="투자상품 목록">
    <div class="heading">
      <h2>
        투자상품 <span>{{ examples.length }}</span>
      </h2>
      <small>모의투자 예시</small>
    </div>
    <PlantCard v-for="item in examples" :key="item.id" v-bind="item" />
    <p class="note">
      예상 배당수익률은 확정 수익이 아닙니다.<br />가상 태양광의 모의투자
      예시입니다.
    </p>
  </section>
</template>
<style scoped>
.intro {
  padding: 20px var(--gutter) var(--space-4);
  background: var(--sun-soft);
}
.summary {
  margin-top: var(--space-5);
  background: var(--deep);
  color: white;
  border-radius: var(--radius-md);
  padding: var(--space-4);
  font-size: 13px;
}
.summary strong {
  display: block;
  font-size: 26px;
  line-height: 1.25;
  margin: 6px 0;
  color: var(--sun);
  letter-spacing: -0.025em;
}
.summary small {
  font-size: 12px;
}
.products {
  padding: var(--space-4) var(--gutter);
  display: grid;
  gap: var(--space-3);
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.heading span {
  margin-left: var(--space-1);
}
.heading small,
.note {
  font-size: 13px;
  color: var(--muted);
}
.note {
  line-height: 1.55;
  margin: var(--space-1) var(--space-3) 0;
}
</style>
