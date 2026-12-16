<script setup lang="ts">
import { useRoute, useRouter } from "vue-router";
import StState from "@/shared/ui/StState.vue";
import { ChevronRight } from "@lucide/vue";
const route = useRoute();
const router = useRouter();
function retry() {
  const target = route.query.redirect;
  router.replace(
    typeof target === "string" &&
      /^\/(portfolio|dividends(\/\d+)?|admin|plants\/\d+\/trade)([?#].*)?$/.test(
        target,
      )
      ? target
      : "/",
  );
}
</script>
<template>
  <section>
    <h1 v-if="route.name !== 'unavailable'">{{ route.meta.title }}</h1>
    <div class="panel">
      <StState
        v-if="route.name === 'unavailable'"
        status="error"
        :title="route.meta.title"
        description="회원 정보를 불러오지 못했어요."
        @retry="retry"
      />
      <RouterLink v-else to="/">상품으로 돌아가기<ChevronRight /></RouterLink>
    </div>
  </section>
</template>
<style scoped>
section {
  padding: var(--space-5) var(--gutter);
}
.panel {
  display: grid;
  gap: var(--space-2);
  margin-top: var(--space-4);
  background: white;
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
}
a {
  min-height: 48px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: var(--brand);
  font-weight: 700;
}
</style>
