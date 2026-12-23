<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { FingerprintPattern } from "@lucide/vue";
import { api, ApiError } from "@/shared/api/client";
import { kst } from "@/shared/format";
import StButton from "@/shared/ui/StButton.vue";
import StField from "@/shared/ui/StField.vue";
import StSheet from "@/shared/ui/StSheet.vue";
import {
  listPasskeys,
  passkeyError,
  supportsPasskeys,
  verifyPasskey,
  type Passkey,
} from "./passkeys";

const emit = defineEmits<{ expired: [] }>();
const supported = supportsPasskeys();
const controller = new AbortController();
const signal = controller.signal;
const items = ref<Passkey[]>();
const selected = ref<Passkey>();
const open = ref(false);
const loading = ref(false);
const name = ref("");
const password = ref("");
const loadError = ref("");
const passwordError = ref("");
const formError = ref("");
const notice = ref("");

function expired(error: unknown) {
  if (
    error instanceof ApiError &&
    error.kind === "unauthorized" &&
    error.code !== "INVALID_CREDENTIALS"
  ) {
    emit("expired");
    return true;
  }
  return false;
}
async function load() {
  loadError.value = "";
  items.value = undefined;
  try {
    items.value = await listPasskeys(signal);
  } catch (error) {
    if (!signal.aborted && !expired(error))
      loadError.value = passkeyError(error);
  }
}
onMounted(load);
onBeforeUnmount(() => controller.abort());

function edit(key?: Passkey) {
  selected.value = key;
  name.value = "";
  password.value = "";
  notice.value = "";
  passwordError.value = "";
  formError.value = "";
  open.value = true;
}

async function confirm() {
  if (
    loading.value ||
    !password.value ||
    (!selected.value && !name.value.trim())
  )
    return;
  loading.value = true;
  passwordError.value = formError.value = "";
  const key = selected.value;
  try {
    const request = key
      ? api(`/passkeys/${key.id}`, {
          method: "DELETE",
          body: { password: password.value },
          signal,
        })
      : verifyPasskey(signal, {
          name: name.value.trim(),
          password: password.value,
        });
    password.value = "";
    if ((await request) !== undefined) throw new ApiError("invalid");
    open.value = false;
    notice.value = key ? "패스키를 삭제했어요." : "패스키를 등록했어요.";
    await load();
  } catch (error) {
    if (signal.aborted || expired(error)) return;
    if (error instanceof ApiError && error.code === "INVALID_CREDENTIALS")
      passwordError.value = "현재 비밀번호를 확인해 주세요.";
    else formError.value = passkeyError(error);
  } finally {
    loading.value = false;
  }
}
</script>
<template>
  <section aria-label="패스키 관리">
    <h2><FingerprintPattern :size="21" aria-hidden="true" />패스키</h2>
    <p v-if="notice" role="status">{{ notice }}</p>
    <template v-if="loadError">
      <p role="alert">{{ loadError }}</p>
      <StButton variant="secondary" @click="load">다시 시도</StButton>
    </template>
    <p v-else-if="!items" role="status">패스키를 불러오고 있어요.</p>
    <template v-else>
      <p v-if="supported">
        지문, 얼굴 인식 또는 기기 잠금 해제로 로그인할 수 있어요.
      </p>
      <p v-else>이 브라우저에서는 새 패스키를 등록할 수 없어요.</p>
      <div v-for="item in items" :key="item.id" class="key">
        <div>
          <strong>{{ item.name }}</strong>
          <p>등록 {{ kst(item.createdAt) }}</p>
          <p>
            {{
              item.lastUsedAt
                ? "최근 사용 " + kst(item.lastUsedAt)
                : "아직 사용하지 않았어요"
            }}
          </p>
        </div>
        <button
          type="button"
          :aria-label="item.name + ' 삭제'"
          @click="edit(item)"
        >
          삭제
        </button>
      </div>
      <StButton v-if="supported" variant="secondary" @click="edit()"
        >패스키 등록</StButton
      >
    </template>
    <StSheet
      v-model="open"
      :title="selected ? '패스키 삭제' : '패스키 등록'"
      :confirm-label="selected ? '삭제하기' : '등록하기'"
      :disabled="!password || (!selected && !name.trim())"
      :loading="loading"
      @confirm="confirm"
      @cancel="password = ''"
    >
      <form v-if="open" @submit.prevent="confirm">
        <p v-if="selected">
          ‘{{ selected.name }}’ 패스키로는 더 이상 로그인할 수 없어요. 비밀번호
          로그인은 유지돼요.
        </p>
        <StField
          v-else
          v-model="name"
          label="패스키 이름"
          autocomplete="off"
          placeholder="예) 내 휴대폰"
          maxlength="50"
          required
          :disabled="loading"
        />
        <StField
          v-model="password"
          label="현재 비밀번호"
          type="password"
          autocomplete="current-password"
          required
          :disabled="loading"
          :error="passwordError"
          @input="passwordError = ''"
        />
        <p v-if="formError" role="alert">{{ formError }}</p>
      </form>
    </StSheet>
  </section>
</template>
<style scoped>
section,
form {
  display: grid;
  gap: var(--space-3);
  grid-template-columns: minmax(0, 1fr);
}
section {
  padding: var(--space-4);
  background: var(--surface);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
  overflow-wrap: anywhere;
}
h2,
.key {
  display: flex;
  align-items: center;
  gap: 8px;
}
h2 {
  font-size: 18px;
}
svg,
[role="status"] {
  color: var(--brand);
}
p {
  font-size: 14px;
  color: var(--muted);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.key {
  border-top: 1px solid var(--line);
  padding-top: 12px;
  justify-content: space-between;
}
.key p {
  font-size: 13px;
}
.key button {
  min-height: 44px;
  min-width: 44px;
  color: var(--danger);
  font-weight: 600;
}
[role="alert"] {
  color: var(--danger);
}
</style>
