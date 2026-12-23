<script setup lang="ts">
import DividendChart from "@/features/dividends/DividendChart.vue";
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { computed, ref, shallowRef, onUnmounted, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { ChevronRight } from "@lucide/vue";
import { labels, dividends, statement } from "@/features/dividends/api";
import { pnlWon, rawWon } from "@/features/dividends/amount";
import { ApiError } from "@/shared/api/client";
import { won, shares, kst, energy } from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import StBadge from "@/shared/ui/StBadge.vue";
import StButton from "@/shared/ui/StButton.vue";
import StRow from "@/shared/ui/StRow.vue";

const route = useRoute();
const router = useRouter();
const detail = route.name === "dividend";
const id = String(route.params.dividendId);
const page = computed(() => {
  const value = route.query.page;
  return typeof value === "string" && /^\d+$/.test(value)
    ? Math.min(Number(value), 2147483647)
    : 0;
});
const year = ref("");
const list = shallowRef<Awaited<ReturnType<typeof dividends>>>();
const item = shallowRef<Awaited<ReturnType<typeof statement>>>();
const error = ref("");
let active: AbortController | undefined;
onUnmounted(() => active?.abort());
async function load() {
  active?.abort();
  const request = new AbortController();
  active = request;
  error.value = "";
  list.value = undefined;
  item.value = undefined;
  try {
    if (detail) {
      const result = await statement(id, request.signal);
      if (!request.signal.aborted) item.value = result;
    } else {
      const result = await dividends(page.value, request.signal);
      if (request.signal.aborted) return;
      const last = Math.max(0, result.totalPages - 1);
      const target = Math.min(page.value, last);
      if (
        route.query.page !== undefined &&
        route.query.page !== String(target)
      ) {
        await router.replace({
          query: { ...route.query, page: target || undefined },
        });
        return;
      }
      list.value = result;
    }
  } catch (e) {
    if (request.signal.aborted) return;
    error.value =
      e instanceof ApiError && (e.status === 403 || e.status === 404)
        ? "접근할 수 없는 배당 내역이에요."
        : "배당 정보를 불러오지 못했어요.";
  }
}
watch(() => route.query.page, load, { immediate: true });
function toList() {
  if (/^\/dividends(\?|$)/.test(window.history.state?.back ?? ""))
    router.back();
  else
    router.replace({
      name: "dividends",
      query: page.value ? { page: page.value } : {},
    });
}
function month(value: string) {
  return value.replace(/^(\d{4})-(\d\d)$/, "$1년 $2월");
}
</script>
<template>
  <section class="dividends">
    <h1>{{ detail ? "개인별 배당 명세" : "월별 배당 내역" }}</h1>
    <StState v-if="error" status="error" :title="error" @retry="load" />
    <template v-else-if="list">
      <p>정산이 확정된 모의 배당만 표시해요.</p>
      <DividendChart v-if="list.items.length" v-model="year" :list="list" />
      <h2 v-if="list.items.length">상품별 배당 정보</h2>
      <StState
        v-if="!list.items.length"
        status="empty"
        title="확정된 배당 내역이 없어요"
      />
      <RouterLink
        class="card"
        v-for="entry in list.items"
        :key="entry.dividendId"
        :to="{
          name: 'dividend',
          params: { dividendId: entry.dividendId },
          query: page ? { page } : {},
        }"
      >
        <div class="line">
          <p>{{ month(entry.settlementMonth) }} 정산</p>
          <StBadge
            :tone="
              entry.status === 'PAID'
                ? 'positive'
                : entry.status === 'PENDING'
                  ? 'neutral'
                  : 'warning'
            "
            >{{ labels[entry.status] }}</StBadge
          >
        </div>
        <div class="plant-label">
          <PlantPhoto thumbnail :plant-id="entry.plantId" />
          <h3>{{ entry.plantName }}</h3>
        </div>
        <div class="line amount">
          <span>{{ entry.status === "PAID" ? "실지급액" : "예정액" }}</span>
          <b>{{
            won(
              entry.status === "PAID"
                ? entry.paidAmountKrw
                : entry.scheduledAmountKrw,
            )
          }}</b>
          <ChevronRight :size="18" aria-hidden="true" />
        </div>
        <p v-if="entry.paidAt">{{ kst(entry.paidAt) }} 지급</p>
      </RouterLink>
      <div v-if="list.totalPages > 1" class="line">
        <StButton
          variant="secondary"
          :disabled="!page"
          @click="router.push({ query: { page: page - 1 } })"
          >이전</StButton
        >
        <span>{{ page + 1 }} / {{ list.totalPages }}</span>
        <StButton
          variant="secondary"
          :disabled="!list.hasNext"
          @click="router.push({ query: { page: page + 1 } })"
          >다음</StButton
        >
      </div>
    </template>
    <template v-else-if="item">
      <p>{{ month(item.settlementMonth) }} · 발전소 #{{ item.plantId }}</p>
      <div class="card">
        <div class="line">
          <p>내 모의 배당금</p>
          <StBadge :tone="item.status === 'PAID' ? 'positive' : 'warning'">{{
            labels[item.status]
          }}</StBadge>
        </div>
        <StRow
          label="실지급액 (계좌 입금)"
          :value="item.paidAmountKrw === null ? '—' : won(item.paidAmountKrw)"
        />
        <p v-if="item.paidAt">{{ kst(item.paidAt) }} 지급</p>
        <p v-if="item.status === 'SKIPPED'">
          지급 대상이 아니어서 계좌에 입금되거나 차감된 금액이 없어요.
        </p>
        <StRow label="지급 예정액" :value="won(item.scheduledAmountKrw)" />
      </div>
      <div class="card">
        <h2>발전소 월 정산</h2>
        <StRow label="발전량" :value="energy(item.generationKwh)" />
        <StRow label="전력 판매" :value="won(item.smpRevenueKrw)" />
        <StRow label="REC 판매" :value="won(item.recRevenueKrw)" />
        <StRow label="운영비" :value="won(item.operatingCostKrw)" />
        <StRow
          class="sum"
          label="배분 가능액"
          :value="won(item.distributableIncomeKrw)"
        />
      </div>
      <div class="card">
        <h2>내 배당 산출 근거</h2>
        <p>
          {{ kst(item.periodStartAt) }}부터<br />{{ kst(item.periodEndAt) }}
          전까지
        </p>
        <StRow label="발행 수량" :value="shares(item.totalIssuedUnits)" />
        <StRow
          label="정산 기간"
          :value="item.settlementDurationSeconds.toLocaleString('ko-KR') + '초'"
        />
        <StRow
          label="내 보유량 × 시간"
          :value="item.holdingUnitSeconds.toLocaleString('ko-KR') + ' 조각·초'"
        />
        <template
          v-if="
            item.accountingAdjustmentKrw != null &&
            item.rawPnlNumerator &&
            item.rawPnlDenominator
          "
        >
          <StRow
            label="조정 전 손익"
            :value="rawWon(item.rawPnlNumerator, item.rawPnlDenominator)"
          />
          <StRow
            label="회계 조정액"
            :value="pnlWon(item.accountingAdjustmentKrw)"
          />
          <StRow
            label="조정 후 배분 손익"
            :value="pnlWon(item.allocatedPnlKrw)"
          />
          <p v-if="pnlWon(item.accountingAdjustmentKrw) !== '0원'">
            월 매출을 원 단위로 반올림하면서 생긴 차이를 반영해요.
            <template v-if="item.accountingAdjustmentKrw < 0"
              >음수 조정액은 배분 손익만 줄이고 계좌에서 차감하지
              않아요.</template
            >
          </p>
        </template>
        <template v-else>
          <StRow label="배분 손익" :value="pnlWon(item.allocatedPnlKrw)" />
          <p>이 명세에는 조정 전 손익과 회계 조정액에 대한 기록이 부족해요.</p>
        </template>
        <p class="note">
          매시간 보유한 조각 수와 보유 시간에 따라 손익을 배분해요. 월 배당 재원
          한도를 적용한 뒤 개인별 원 미만 금액은 버려요.
        </p>
      </div>
    </template>
    <StState v-else status="loading" />
    <StButton v-if="detail" @click="toList">배당 목록으로</StButton>
  </section>
</template>
<style scoped>
.dividends {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  padding: 24px var(--gutter) 32px;
  gap: 16px;
}
.card {
  overflow-wrap: anywhere;
  background: white;
  box-shadow: var(--shadow);
  padding: 18px;
  border-radius: var(--radius-lg);
}
p,
span {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.6;
}
h1 + p {
  margin-top: -8px;
}
h3 {
  margin-block: 10px;
}
h2 {
  margin-bottom: 12px;
  font-size: 18px;
}
.line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.amount,
.sum {
  margin-top: 10px;
  border-top: 1px solid var(--line);
  padding-top: 10px;
  color: var(--brand);
}
.amount b {
  margin-left: auto;
  font-size: 20px;
}
.amount svg {
  flex: none;
}
.note {
  padding: 14px;
  background: var(--tint);
  border-radius: var(--radius-md);
  margin-top: 12px;
  color: var(--deep);
}
</style>
