<script setup lang="ts">
import { useRoute, useRouter } from "vue-router";
import { useSessionStore } from "@/features/auth/session";
import { ApiError } from "@/shared/api/client";
import { onMounted, ref } from "vue";
import StState from "@/shared/ui/StState.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";
import { ChevronRight } from "@lucide/vue";
const route = useRoute();
const router = useRouter();
const session = useSessionStore();
const checking = ref(route.name === "account");
const loadError = ref("");
const loggingOut = ref(false);
const logoutError = ref("");

function describeError(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.kind) {
      case "network":
        return "네트워크 연결을 확인해 주세요.";
      case "server":
        return "서버 오류가 발생했어요. 잠시 후 다시 시도해 주세요.";
      case "forbidden":
        return "접근 권한이 없어요.";
      case "csrf":
        return "보안 확인이 만료됐어요. 다시 시도해 주세요.";
    }
  }
  return "잠시 후 다시 시도해 주세요.";
}

async function logout() {
  if (loggingOut.value) return;
  loggingOut.value = true;
  logoutError.value = "";
  try {
    await session.logout();
  } catch (error) {
    logoutError.value = describeError(error);
  } finally {
    loggingOut.value = false;
  }
}

async function loadAccount() {
  checking.value = true;
  loadError.value = "";
  try {
    await session.refresh();
  } catch (error) {
    loadError.value = describeError(error);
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
        <StState
          v-else-if="loadError"
          status="error"
          :description="loadError"
          @retry="loadAccount"
        />
        <template v-else-if="session.member">
          <StRow label="이메일" :value="session.member.email" />
          <p v-if="logoutError" role="alert">
            로그아웃을 확인하지 못했어요. {{ logoutError }}
          </p>
          <StButton variant="secondary" :loading="loggingOut" @click="logout"
            >로그아웃</StButton
          >
        </template>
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
p[role="alert"] {
  color: var(--danger);
  font-size: 15px;
  word-break: keep-all;
}
a + a {
  border-top: 1px solid var(--line);
}
</style>
