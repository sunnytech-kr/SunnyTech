<script setup lang="ts">
import InstallApp from "@/shared/ui/InstallApp.vue";
import symbol from "@/shared/assets/sunnytech-symbol.png";
import { useRouter } from "vue-router";
import { useSessionStore } from "@/features/auth/session";
import { describeError } from "@/features/auth/errors";
import { onMounted, ref } from "vue";
import PasskeySettings from "@/features/auth/PasskeySettings.vue";
import { passkeysEnabled } from "@/features/auth/passkeys";
import AccountLedger from "@/features/auth/AccountLedger.vue";
import StState from "@/shared/ui/StState.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";
const router = useRouter();
const session = useSessionStore();
const checking = ref(true);
const loadError = ref("");
const loggingOut = ref(false);
const logoutError = ref("");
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
onMounted(loadAccount);
</script>
<template>
  <section>
    <h1>계정</h1>
    <div class="panel">
      <StState v-if="checking" status="loading" />
      <StState
        v-else-if="loadError"
        status="error"
        :description="loadError"
        @retry="loadAccount"
      />
      <template v-else-if="session.member">
        <img
          class="symbol"
          :src="symbol"
          width="52"
          height="55"
          alt="SunnyTech"
        /><StRow label="이메일" :value="session.member.email" />
        <p v-if="logoutError" role="alert">
          로그아웃을 확인하지 못했어요. {{ logoutError }}
        </p>
        <StButton
          v-if="session.member.role === 'ADMIN'"
          @click="router.push('/admin')"
          >관리자 화면</StButton
        >
        <StButton variant="secondary" :loading="loggingOut" @click="logout"
          >로그아웃</StButton
        >
      </template>
      <template v-else>
        <img
          class="symbol"
          :src="symbol"
          width="56"
          height="60"
          alt="SunnyTech"
        />
        <h2>로그인하고 내 자산을 확인해요</h2>
        <p class="hint">보유 조각과 배당 내역을 한눈에 볼 수 있어요.</p>
        <StButton
          @click="
            router.push({ name: 'login', query: { redirect: '/account' } })
          "
          >로그인</StButton
        >
        <StButton
          variant="secondary"
          @click="
            router.push({ name: 'signup', query: { redirect: '/account' } })
          "
          >회원가입</StButton
        >
      </template>
    </div>
    <PasskeySettings
      v-if="passkeysEnabled && !checking && session.member"
      :key="'passkeys-' + session.member.memberId"
      @expired="session.clear()"
    />
    <InstallApp />
    <AccountLedger
      v-if="!checking && session.member?.role === 'USER'"
      :key="session.member.memberId"
      @expired="session.clear()"
    />
  </section>
</template>
<style scoped>
section {
  padding: var(--space-5) var(--gutter);
  display: grid;
  gap: var(--space-4);
  grid-template-columns: minmax(0, 1fr);
}
.panel {
  display: grid;
  gap: var(--space-2);
  background: var(--surface);
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
}
.symbol {
  margin: 12px auto;
}
h2,
.hint {
  text-align: center;
}
.hint {
  font-size: 14px;
  color: var(--muted);
  margin-bottom: 16px;
}
p[role="alert"] {
  color: var(--danger);
  font-size: 15px;
}
</style>
