<script setup lang="ts">
import { useRoute } from "vue-router";
import TradeOrder from "@/features/trade/TradeOrder.vue";
import { useSessionStore } from "@/features/auth/session";
const route = useRoute();
const session = useSessionStore();
</script>
<template>
  <TradeOrder
    v-if="
      session.member?.role === 'USER' &&
      (route.query.side === 'BUY' || route.query.side === 'REDEEM')
    "
    :key="route.fullPath + ':' + session.member.memberId"
    :member-id="session.member.memberId"
    :plant-id="Number(route.params.plantId)"
    :side="route.query.side"
    :initial="String(route.query.quantity ?? '1')"
  />
  <p v-else role="alert">일반 회원의 매수 또는 매도 주문만 가능해요.</p>
</template>
