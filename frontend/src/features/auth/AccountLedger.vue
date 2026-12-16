<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, ApiError } from "@/shared/api/client";
import { kst, won } from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import StButton from "@/shared/ui/StButton.vue";
import { describeError } from "./errors";

const labels = {
  INITIAL_CREDIT: "가입 예수금",
  BUY: "매수",
  REDEEM: "환매",
  DIVIDEND: "배당",
};
interface Transaction {
  transactionId: number;
  type: keyof typeof labels;
  direction: "CREDIT" | "DEBIT";
  amountKrw: number;
  balanceAfterKrw: number;
  createdAt: string;
}
function money(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}
function validEntry(entry: unknown): entry is Transaction {
  return (
    !!entry &&
    typeof entry === "object" &&
    "transactionId" in entry &&
    Number.isSafeInteger(entry.transactionId) &&
    "type" in entry &&
    typeof entry.type === "string" &&
    Object.hasOwn(labels, entry.type) &&
    "direction" in entry &&
    (entry.direction === "CREDIT" || entry.direction === "DEBIT") &&
    "amountKrw" in entry &&
    money(entry.amountKrw) &&
    "balanceAfterKrw" in entry &&
    money(entry.balanceAfterKrw) &&
    "createdAt" in entry &&
    typeof entry.createdAt === "string"
  );
}
const emit = defineEmits<{ expired: [] }>();
const controller = new AbortController();
const balance = ref<number>();
const entries = ref<Transaction[]>([]);
const loading = ref(false);
const errorText = ref("");
const hasNext = ref(false);
let page = 0;
async function load() {
  if (loading.value) return;
  loading.value = true;
  errorText.value = "";
  try {
    const { signal } = controller;
    if (balance.value === undefined) {
      const account = await api("/accounts/me", { signal });
      if (
        !account ||
        typeof account !== "object" ||
        !("availableCashKrw" in account) ||
        !money(account.availableCashKrw) ||
        !("currency" in account) ||
        account.currency !== "KRW"
      )
        throw new ApiError("invalid");
      balance.value = account.availableCashKrw;
    }
    const result = await api(`/accounts/me/transactions?page=${page}`, {
      signal,
    });
    if (
      !result ||
      typeof result !== "object" ||
      !("items" in result) ||
      !Array.isArray(result.items) ||
      !result.items.every(validEntry) ||
      !("hasNext" in result) ||
      typeof result.hasNext !== "boolean"
    )
      throw new ApiError("invalid");
    entries.value.push(...result.items);
    hasNext.value = result.hasNext;
    page++;
  } catch (error) {
    if (controller.signal.aborted) return;
    if (error instanceof ApiError && error.kind === "unauthorized")
      emit("expired");
    else errorText.value = describeError(error);
  } finally {
    loading.value = false;
  }
}
onMounted(load);
onBeforeUnmount(() => controller.abort());
</script>
<template>
  <div v-if="balance !== undefined" class="balance">
    <h2>주문 가능 예수금</h2>
    <strong>{{ won(balance) }}</strong>
  </div>
  <section>
    <h2>거래 내역</h2>
    <ul v-if="entries.length">
      <li v-for="entry in entries" :key="entry.transactionId">
        <div>
          {{ labels[entry.type] }}<small>{{ kst(entry.createdAt) }}</small>
        </div>
        <div class="amount">
          <strong :class="{ credit: entry.direction === 'CREDIT' }"
            >{{ entry.direction === "CREDIT" ? "+" : "−"
            }}{{ won(entry.amountKrw) }}</strong
          ><small>잔액 {{ won(entry.balanceAfterKrw) }}</small>
        </div>
      </li>
    </ul>
    <StState v-if="loading" status="loading" />
    <StState
      v-else-if="errorText"
      status="error"
      :description="errorText"
      @retry="load"
    />
    <StButton v-else-if="hasNext" variant="secondary" @click="load"
      >거래 내역 더 보기</StButton
    >
    <StState
      v-else-if="!entries.length"
      status="empty"
      title="아직 거래 내역이 없어요"
    />
  </section>
</template>
<style scoped>
.balance,
section {
  padding: 20px;
  background: var(--surface);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
}
.balance {
  background: var(--brand);
  color: white;
}
.balance h2 {
  font-weight: 500;
  font-size: 14px;
}
.balance strong {
  display: block;
  font-size: 26px;
  margin-top: var(--space-2);
}
section {
  display: grid;
  gap: var(--space-3);
}
ul {
  margin: 0;
  padding: 0;
}
li {
  display: flex;
  justify-content: space-between;
  gap: var(--space-2);
  font-size: 15px;
  font-weight: 600;
  padding: var(--space-3) 0;
}
li + li {
  border-top: 1px solid var(--line);
}
small {
  display: block;
  margin-top: var(--space-1);
  font-size: 12px;
  font-weight: 400;
  color: var(--muted);
}
.amount {
  text-align: right;
}
.credit {
  color: var(--positive);
}
</style>
