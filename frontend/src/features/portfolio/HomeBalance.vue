<script setup lang="ts">
import { onUnmounted, ref, shallowRef } from "vue";
import { Sun } from "@lucide/vue";
import { useSessionStore } from "@/features/auth/session";
import { portfolio } from "./api";
import { won, shares } from "@/shared/format";

const session = useSessionStore();
const controller = new AbortController();
onUnmounted(() => controller.abort());
const balance = shallowRef<Awaited<ReturnType<typeof portfolio>>>();
const state = ref<"loading" | "guest" | "member" | "error">("loading");
async function load() {
  try {
    const member = await session.refresh();
    if (controller.signal.aborted) return;
    if (!member) {
      state.value = "guest";
      return;
    }
    const data = await portfolio(controller.signal);
    if (
      !controller.signal.aborted &&
      session.member?.memberId === member.memberId
    ) {
      balance.value = data;
      state.value = "member";
    }
  } catch {
    state.value = "error";
  }
}
void load();
</script>
<template>
  <div class="balance">
    <Sun class="sun" :size="32" aria-hidden="true" />
    <template v-if="state === 'member' && balance">
      <span>내 자산 · 모의투자</span>
      <RouterLink to="/portfolio" class="total">{{
        won(balance.summary.totalAssetsKrw)
      }}</RouterLink>
      <span>가상 예수금　{{ won(balance.summary.availableCashKrw) }}</span>
      <div class="stats">
        <div>
          보유 조각<strong>{{
            shares(balance.holdings.reduce((sum, h) => sum + h.quantity, 0))
          }}</strong>
        </div>
        <div>
          누적 배당<strong>{{ won(balance.summary.paidDividendsKrw) }}</strong>
        </div>
      </div>
    </template>
    <template v-else>
      <span>모의투자</span>
      <strong class="welcome"
        >가상 예수금으로<br />태양광 투자를 시작해 보세요</strong
      >
      <RouterLink
        class="start"
        :to="state === 'guest' ? '/login' : '/portfolio'"
        >{{
          state === "guest" ? "로그인하고 시작하기" : "내 자산 확인하기"
        }}</RouterLink
      >
    </template>
  </div>
</template>
<style scoped>
.balance {
  position: relative;
  border-radius: 22px;
  background: var(--brand);
  padding: 20px;
  color: var(--tint);
  font-size: 14px;
  margin-bottom: 24px;
}
.sun {
  position: absolute;
  right: 20px;
  top: 18px;
  color: var(--sun);
}
.total,
.welcome {
  display: block;
  color: white;
  font-weight: 700;
  margin: 10px 0 14px;
  letter-spacing: -0.03em;
}
.total {
  font-size: clamp(24px, 8vw, 32px);
}
.welcome {
  font-size: clamp(18px, 5.4vw, 22px);
  margin-block: 19px;
}
.stats {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  border-top: 1px solid #ffffff40;
  margin-top: 16px;
  padding-top: 14px;
  font-size: 13px;
}
.stats strong {
  display: block;
  color: white;
  font-size: 18px;
  margin-top: 4px;
}
.start {
  display: grid;
  place-items: center;
  min-height: 52px;
  background: var(--tint);
  color: var(--brand);
  border-radius: 12px;
  font-size: 16px;
  font-weight: 700;
}
</style>
