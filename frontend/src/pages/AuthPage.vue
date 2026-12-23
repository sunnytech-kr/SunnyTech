<script setup lang="ts">
import { onBeforeUnmount, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  passkeysEnabled,
  supportsPasskeys,
  passkeyError,
} from "@/features/auth/passkeys";
import { CircleCheck, FingerprintPattern } from "@lucide/vue";
import { api, ApiError } from "@/shared/api/client";
import { useSessionStore } from "@/features/auth/session";
import { describeError } from "@/features/auth/errors";
import { won } from "@/shared/format";
import StButton from "@/shared/ui/StButton.vue";
import StField from "@/shared/ui/StField.vue";

const route = useRoute();
const router = useRouter();
const session = useSessionStore();
const signup = route.name === "signup";
const email = ref("");
const password = ref("");
const confirmation = ref("");
const pending = ref(false);
const passkeyPending = ref(false);
const passkeySupported = passkeysEnabled && supportsPasskeys();
async function loginWithPasskey() {
  if (pending.value || passkeyPending.value) return;
  errors.value = {};
  passkeyPending.value = true;
  try {
    await session.loginWithPasskey(controller.signal);
    await router.replace(destination());
  } catch (error) {
    if (!controller.signal.aborted) errors.value.form = passkeyError(error);
  } finally {
    passkeyPending.value = false;
  }
}
const credit = ref<number>();
const errors = ref<{
  email?: string;
  password?: string;
  confirmation?: string;
  form?: string;
}>({});
const passwordHint =
  "영문, 숫자, 특수문자를 모두 포함해 8~20자로 입력해 주세요.";
const controller = new AbortController();
onBeforeUnmount(() => controller.abort());

function destination() {
  const target = route.query.redirect;
  if (typeof target === "string" && /^\/(?![\\/])/.test(target)) {
    const name = router.resolve(target).name;
    if (
      name &&
      !["login", "signup", "not-found", "unavailable", "forbidden"].includes(
        String(name),
      )
    )
      return target;
  }
  return session.member?.role === "ADMIN" ? "/admin" : "/";
}
function switchForm() {
  router.replace({
    name: signup ? "login" : "signup",
    query: { redirect: route.query.redirect },
  });
}
async function submit() {
  if (pending.value || passkeyPending.value) return;
  errors.value = {};
  const address = email.value.trim().toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(address) || address.length > 255)
    errors.value.email = "이메일 형식을 확인해 주세요.";
  if (!password.value) errors.value.password = "비밀번호를 입력해 주세요.";
  else if (
    signup &&
    !/^(?=.*[A-Za-z])(?=.*[0-9])(?=.*[^A-Za-z0-9])[!-~]{8,20}$/.test(
      password.value,
    )
  )
    errors.value.password = passwordHint;
  if (signup && password.value !== confirmation.value)
    errors.value.confirmation = "비밀번호가 일치하지 않아요.";
  if (Object.keys(errors.value).length) return;
  pending.value = true;
  try {
    if (signup) {
      const result = await api("/members", {
        method: "POST",
        body: { email: address, password: password.value },
        signal: controller.signal,
      });
      if (
        !result ||
        typeof result !== "object" ||
        !("initialCashKrw" in result) ||
        typeof result.initialCashKrw !== "number" ||
        !Number.isSafeInteger(result.initialCashKrw) ||
        result.initialCashKrw < 0
      )
        throw new ApiError("invalid");
      credit.value = result.initialCashKrw;
      password.value = confirmation.value = "";
    } else {
      await session.login(address, password.value, controller.signal);
      await router.replace(destination());
    }
  } catch (error) {
    switch (error instanceof ApiError && error.code) {
      case "EMAIL_ALREADY_EXISTS":
        errors.value.email = "이미 가입된 이메일이에요.";
        break;
      case "INVALID_EMAIL":
        errors.value.email = "이메일 형식을 확인해 주세요.";
        break;
      case "INVALID_PASSWORD":
        errors.value.password = passwordHint;
        break;
      case "INVALID_CREDENTIALS":
        errors.value.password = "이메일 또는 비밀번호를 확인해 주세요.";
        break;
      case "LOGIN_RATE_LIMITED":
        errors.value.form =
          "로그인 시도가 너무 많아요. 잠시 후 다시 시도해 주세요.";
        break;
      default:
        errors.value.form = describeError(error);
    }
  } finally {
    pending.value = false;
  }
}
</script>
<template>
  <section v-if="credit !== undefined" class="complete">
    <div role="status">
      <CircleCheck :size="40" aria-hidden="true" />
      <h1>회원가입을 완료했어요</h1>
      <p>
        모의투자 예수금 <strong>{{ won(credit) }}</strong
        >을 지급했어요.
      </p>
    </div>
    <StButton @click="switchForm">로그인하기</StButton>
  </section>
  <section v-else>
    <h1>{{ signup ? "회원가입" : "로그인" }}</h1>
    <p>
      {{
        signup
          ? "가상 자금으로 태양광 조각을 거래할 수 있어요."
          : "모의투자 계정으로 시작하세요."
      }}
    </p>
    <form :class="{ signup }" novalidate @submit.prevent="submit">
      <StField
        v-model="email"
        label="이메일"
        type="email"
        name="email"
        autocomplete="username"
        placeholder="sunny@example.com"
        required
        :disabled="pending || passkeyPending"
        :error="errors.email"
        @input="errors.email = undefined"
      />
      <StField
        v-model="password"
        label="비밀번호"
        type="password"
        name="password"
        :autocomplete="signup ? 'new-password' : 'current-password'"
        required
        :hint="signup ? passwordHint : undefined"
        :disabled="pending || passkeyPending"
        :error="errors.password"
        @input="errors.password = undefined"
      />
      <StField
        v-if="signup"
        v-model="confirmation"
        label="비밀번호 확인"
        type="password"
        autocomplete="new-password"
        required
        :disabled="pending || passkeyPending"
        :error="errors.confirmation"
        @input="errors.confirmation = undefined"
      />
      <p v-if="errors.form" role="alert">{{ errors.form }}</p>
      <div class="actions">
        <StButton type="submit" :loading="pending" :disabled="passkeyPending">{{
          signup ? "모의투자 계정 만들기" : "로그인"
        }}</StButton>
        <template v-if="!signup && passkeysEnabled">
          <StButton
            v-if="passkeySupported"
            variant="secondary"
            :disabled="pending"
            :loading="passkeyPending"
            @click="loginWithPasskey"
          >
            <FingerprintPattern
              v-if="!passkeyPending"
              :size="20"
              aria-hidden="true"
            />패스키로 로그인
          </StButton>
          <p v-else>
            이 브라우저에서는 패스키를 사용할 수 없어요. 비밀번호로 로그인해
            주세요.
          </p>
        </template>
        <StButton
          variant="secondary"
          :disabled="pending || passkeyPending"
          @click="switchForm"
          >{{ signup ? "로그인으로 돌아가기" : "이메일로 회원가입" }}</StButton
        >
        <StButton
          v-if="!signup"
          variant="secondary"
          :disabled="pending || passkeyPending"
          @click="router.push('/')"
          >상품 먼저 둘러보기</StButton
        >
      </div>
    </form>
  </section>
</template>
<style scoped>
section {
  padding: var(--space-5) var(--gutter);
  background: var(--canvas);
  min-height: calc(100dvh - 52px - var(--tab-height));
}
p {
  font-size: 13px;
  color: var(--muted);
  margin-top: var(--space-2);
}
form,
.actions,
.complete {
  display: grid;
  gap: var(--space-3);
}
form {
  margin-top: 24px;
}
.signup {
  margin-top: var(--space-5);
}
.actions {
  gap: var(--space-4);
}
.signup .actions {
  margin-top: 20px;
}
[role="alert"] {
  color: var(--danger);
}
.complete {
  color: var(--brand);
  text-align: center;
  align-content: center;
  gap: var(--space-6);
}
.complete h1 {
  margin-top: var(--space-4);
}
.complete p {
  font-size: 15px;
}
</style>
