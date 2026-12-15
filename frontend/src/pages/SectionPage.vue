<script setup lang="ts">
import { useRoute, useRouter } from "vue-router";
import { useSessionStore } from "@/features/auth/session";
import { onMounted, ref } from "vue";
import StState from "@/shared/ui/StState.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";
import { ChevronRight } from "@lucide/vue";
const route = useRoute();
const router = useRouter();
const session = useSessionStore();
const checking = ref(route.name === "account");
const failed = ref(false);
async function loadAccount() {
  checking.value = true;
  failed.value = false;
  try {
    await session.refresh();
  } catch {
    failed.value = true;
  } finally {
    checking.value = false;
  }
}
onMounted(() => {
  if (checking.value) return loadAccount();
});
function retry() {
  const target = route.query.redirect;
  router.replace(
    typeof target === "string" &&
      /^\/(portfolio|dividends(\/\d+)?|admin)([?#].*)?$/.test(target)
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
      <RouterLink v-else-if="!route.meta.tab" to="/"
        >상품으로 돌아가기<ChevronRight
      /></RouterLink>
      <template v-else-if="route.name === 'account'">
        <StState v-if="checking" status="loading" />
        <StState v-else-if="failed" status="error" @retry="loadAccount" />
        <StRow
          v-else-if="session.member"
          label="이메일"
          :value="session.member.email"
        />
        <template v-else>
          <StButton @click="router.push('/login')">로그인</StButton>
          <StButton variant="secondary" @click="router.push('/signup')"
            >회원가입</StButton
          >
        </template>
      </template>
      <template v-else-if="route.name === 'plant'">
        <RouterLink
          v-for="name in ['analysis', 'generation', 'simulation']"
          :key="name"
          :to="{ name, params: route.params }"
          >{{ router.resolve({ name, params: route.params }).meta.title
          }}<ChevronRight :size="18"
        /></RouterLink>
      </template>
      <StState
        v-else
        status="empty"
        :title="route.meta.title + ' 화면을 준비하고 있어요.'"
      >
        <RouterLink v-if="route.name === 'login'" to="/signup"
          >회원가입</RouterLink
        >
        <RouterLink v-else-if="route.name === 'signup'" to="/login"
          >로그인</RouterLink
        >
        <RouterLink v-else to="/">상품 둘러보기</RouterLink>
      </StState>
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
a + a {
  border-top: 1px solid var(--line);
}
</style>
