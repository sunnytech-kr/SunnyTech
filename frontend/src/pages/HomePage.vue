<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
const examples = [
  {
    id: 1,
    region: "전남 해남",
    name: "해남 햇살발전소",
    risk: "낮음",
    yield: "6.4%",
    dividend: "640원",
  },
  {
    id: 2,
    region: "제주 서부",
    name: "제주 햇살발전소",
    risk: "보통",
    yield: "7.2%",
    dividend: "720원",
  },
];
</script>
<template>
  <section class="intro">
    <h1>태양광에 투자하기</h1>
    <div class="summary">
      <p>가상 태양광 · 모의투자로 시작하기</p>
      <strong>1조각 10,000원</strong>
      <small>예상 수익과 변동 위험을 함께 비교하세요.</small>
    </div>
  </section>
  <section class="products">
    <div class="row">
      <h2>투자상품 &nbsp;{{ examples.length }}</h2>
      <small>모의투자 예시</small>
    </div>
    <RouterLink
      v-for="item in examples"
      :key="item.id"
      :to="'/plants/' + item.id"
      class="card"
    >
      <div class="row">
        <small>{{ item.region }} · 가상 태양광</small
        ><small>예상 연 배당수익률</small>
      </div>
      <div class="row">
        <h3>{{ item.name }}</h3>
        <strong>{{ item.yield }}</strong>
      </div>
      <span class="risk" :class="{ medium: item.risk === '보통' }"
        >변동성 {{ item.risk }}</span
      >
      <div class="row split">
        <small>조각당 연 예상 배당</small><b>{{ item.dividend }}</b>
      </div>
      <div class="row">
        <small>기준가 10,000원</small
        ><span class="more">상세 보기 <ChevronRight :size="15" /></span>
      </div>
    </RouterLink>
    <p class="note">
      예상 배당수익률은 확정 수익이 아닙니다.<br />가상 태양광의 모의투자
      예시입니다.
    </p>
  </section>
</template>
