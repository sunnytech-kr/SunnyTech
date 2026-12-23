<script setup lang="ts">
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { computed, ref, onMounted, onBeforeUnmount } from "vue";
import { useRouter } from "vue-router";
import { Minus, Plus, CircleCheck } from "@lucide/vue";
import { api, ApiError } from "@/shared/api/client";
import { won, shares, kst } from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import StBadge from "@/shared/ui/StBadge.vue";
import StSheet from "@/shared/ui/StSheet.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";
import {
  execute,
  getQuote,
  natural,
  recover,
  rejections,
  type Order,
  type Receipt,
  type Side,
} from "./orders";

const props = defineProps<{
  memberId: number;
  plantId: number;
  side: Side;
  initial: string;
}>();
const router = useRouter();
const buying = props.side === "BUY";
const label = buying ? "매수" : "매도";
const slot = `trade:${props.memberId}:${props.plantId}:${props.side}`;
const input = ref(props.initial);
const quote = ref<Awaited<ReturnType<typeof getQuote>>>();
const pending = ref<Order | null>(null);
const receipt = ref<Receipt>();
const open = ref(false);
const loading = ref(true);
const sending = ref(false);
const error = ref("");
const message = ref("");
const recent = ref("");
const now = ref(Date.now());
let active = true;
let ticker: number;
onMounted(() => {
  ticker = window.setInterval(() => {
    now.value = Date.now();
  }, 1000);
});
onBeforeUnmount(() => {
  active = false;
  window.clearInterval(ticker);
});
const quantity = computed(
  () =>
    pending.value?.body.quantity ??
    (/^\d+$/.test(input.value) ? Number(input.value) : 0),
);
const price = computed(
  () => pending.value?.unitPriceKrw ?? quote.value?.plant.unitPriceKrw,
);
const amount = computed(() => quantity.value * (price.value ?? 0));
const balance = computed(
  () => (quote.value?.cash ?? 0) + (buying ? -amount.value : amount.value),
);
const maximum = computed(() => {
  const q = quote.value;
  if (!q) return 0;
  if (!buying) return q.owned;
  if (!natural(price.value) || !natural(q.plant.availableUnits)) return 0;
  return Math.min(q.plant.availableUnits, Math.floor(q.cash / price.value));
});
const unavailable = computed(() => {
  const p = quote.value?.plant;
  if (!p || pending.value) return "";
  if (p.validUntilAt && Date.parse(p.validUntilAt) <= now.value)
    return "기준가가 만료됐어요.";
  if (
    (buying ? p.buyable : p.redeemable) !== true ||
    !natural(price.value) ||
    !p.priceVersion
  )
    return "현재 " + label + "가 중단됐어요.";
  if (
    !natural(quantity.value) ||
    !natural(amount.value) ||
    !Number.isSafeInteger(balance.value)
  )
    return "주문 수량을 양의 정수로 입력해 주세요.";
  if (buying && balance.value < 0) return "예수금이 부족해요.";
  if (quantity.value > maximum.value)
    return buying ? "매수 가능한 조각이 부족해요." : "보유한 조각이 부족해요.";
  return "";
});
async function history() {
  try {
    const data = (await api(
      `/trades?plantId=${props.plantId}&side=${props.side}&size=1`,
    )) as { items: { executedAt: string; quantity: number }[] };
    const last = data.items[0];
    recent.value = last
      ? "최근 " +
        label +
        " · " +
        shares(last.quantity) +
        " · " +
        kst(last.executedAt)
      : "최근 체결 내역이 없어요.";
  } catch {
    recent.value = "최근 체결을 조회하지 못했어요.";
  }
}
async function load() {
  loading.value = true;
  error.value = "";
  try {
    if (!receipt.value)
      pending.value = recover(slot, props.plantId, props.side);
    if (pending.value) void history();
    quote.value = await getQuote(props.plantId);
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 401
        ? "세션이 만료됐어요. 다시 로그인해 주세요."
        : "거래 정보를 불러오지 못했어요.";
  } finally {
    loading.value = false;
  }
}
onMounted(load);
async function submit() {
  if (
    sending.value ||
    loading.value ||
    !quote.value ||
    unavailable.value ||
    receipt.value ||
    !open.value
  )
    return;
  sending.value = true;
  message.value = "";
  const retry = !!pending.value;
  try {
    const member = (await api("/members/me")) as { memberId: number };
    if (!active) return;
    if (member.memberId !== props.memberId) {
      error.value = "계정이 변경됐어요. 내 조각에서 다시 시작해 주세요.";
      return;
    }
    now.value = Date.now();
    if (unavailable.value) return;
    const order = pending.value ?? {
      body: {
        plantId: props.plantId,
        side: props.side,
        quantity: quantity.value,
        priceVersion: quote.value.plant.priceVersion!,
      },
      unitPriceKrw: price.value!,
      key: crypto.randomUUID(),
    };
    // Persist before sending. A reload during the request must not create a second order.
    sessionStorage.setItem(slot, JSON.stringify(order));
    pending.value = order;
    const result = await execute(order);
    if (!active) return;
    receipt.value = result;
    sessionStorage.removeItem(slot);
    pending.value = null;
    await load();
  } catch (e) {
    if (!active) return;
    const code = e instanceof ApiError ? e.code : undefined;
    if (code && Object.hasOwn(rejections, code)) {
      message.value = rejections[code];
      sessionStorage.removeItem(slot);
      pending.value = null;
      await load();
    } else if (
      e instanceof ApiError &&
      (e.status === 401 || e.status === 403)
    ) {
      if (!retry) {
        sessionStorage.removeItem(slot);
        pending.value = null;
      }
      if (e.status === 401)
        error.value = "세션이 만료됐어요. 다시 로그인해 주세요.";
      else
        message.value =
          e.kind === "csrf"
            ? "보안 확인이 만료됐어요. 다시 시도해 주세요."
            : "주문 권한이 없어요.";
    } else if (pending.value) {
      void history();
    } else
      message.value =
        "주문을 준비하지 못했어요. 연결과 브라우저 설정을 확인해 주세요.";
  } finally {
    sending.value = false;
    open.value = false;
  }
}
</script>
<template>
  <section>
    <template v-if="receipt">
      <StBadge tone="positive"
        ><CircleCheck :size="15" />모의 거래 완료</StBadge
      >
      <h1>{{ label }}가 완료됐어요</h1>
      <p>{{ quote?.plant.name }} · 모의 거래 결과</p>
      <div class="total">
        거래금액<strong>{{ won(receipt.amountKrw) }}</strong>
      </div>
      <div class="card">
        <h2>거래 내역</h2>
        <StRow label="수량" :value="shares(receipt.quantity)" />
        <StRow label="조각당 기준가" :value="won(receipt.unitPriceKrw)" />
        <StRow label="남은 예수금" :value="won(receipt.remainingCashKrw)" />
        <StRow label="거래 후 보유" :value="shares(receipt.holdingQuantity)" />
      </div>
      <p>모의 거래가 완료되었습니다. 실제 자금이나 자산은 이동하지 않습니다.</p>
      <StButton
        v-if="error"
        variant="secondary"
        :loading="loading"
        @click="load"
        >최신 계좌 다시 조회</StButton
      >
      <StButton @click="router.replace('/portfolio')">내 조각 보기</StButton>
      <StButton variant="secondary" @click="router.replace('/')"
        >상품 둘러보기</StButton
      >
    </template>
    <StState v-else-if="loading" status="loading" />
    <StState
      v-else-if="error"
      status="error"
      :description="error"
      @retry="router.go(0)"
    />
    <template v-else-if="quote">
      <StBadge tone="positive">모의투자</StBadge>
      <h1>
        {{
          pending
            ? "주문 결과를 확인해 주세요"
            : label + " 수량을 입력해 주세요"
        }}
      </h1>
      <div class="plant-label">
        <PlantPhoto thumbnail :plant-id="props.plantId" />
        <h3>{{ quote.plant.name }}</h3>
      </div>
      <p>
        {{ pending ? "이전 주문 단가" : "플랫폼 모의 기준가" }} · 1조각
        {{ won(price) }}
      </p>
      <template v-if="pending">
        <p role="alert">
          체결 여부를 확인하지 못했어요. 거래 내역을 먼저 확인해 주세요. 같은
          주문을 다시 보내면 미체결 주문은 새로 체결될 수 있어요.
        </p>
        <p>{{ recent }}</p>
      </template>
      <template v-else>
        <p>
          {{
            buying ? "예수금 " + won(quote.cash) : "보유 " + shares(quote.owned)
          }}
          · 최대 {{ shares(maximum) }}
        </p>
        <div class="stepper" :class="{ long: input.length > 9 }">
          <button
            aria-label="한 조각 빼기"
            :disabled="quantity <= 1"
            @click="input = String(quantity - 1)"
          >
            <Minus />
          </button>
          <label
            ><input
              v-model="input"
              aria-label="주문 수량"
              inputmode="numeric"
              maxlength="16"
            />조각</label
          >
          <button
            aria-label="한 조각 더하기"
            :disabled="quantity >= maximum"
            @click="input = String(quantity + 1)"
          >
            <Plus />
          </button>
        </div>
      </template>
      <div class="card">
        <h2>주문 정보</h2>
        <StRow v-if="pending" label="주문 수량" :value="shares(quantity)" />
        <StRow
          :label="buying ? '결제 예정' : '환매 예정'"
          :value="natural(amount) ? won(amount) : '—'"
        />
        <StRow
          v-if="!pending"
          label="거래 후 잔액"
          :value="unavailable ? '—' : won(balance)"
        />
      </div>
      <p v-if="message" role="alert">{{ message }}</p>
      <p v-if="unavailable && !open" role="alert">{{ unavailable }}</p>
      <StButton
        v-if="unavailable"
        variant="secondary"
        @click="
          message = '';
          load();
        "
        >거래 정보 새로고침</StButton
      >
      <p class="notice">
        모의투자 주문입니다.<br />실제 자금의 결제나 입금은 발생하지 않습니다.
      </p>
      <StButton :disabled="!!unavailable" @click="open = true">{{
        pending ? "같은 주문 다시 확인" : label + " 주문 확인"
      }}</StButton>
      <StSheet
        v-model="open"
        :title="quote.plant.name + ' · ' + label + ' 확인'"
        :confirm-label="
          pending ? '같은 주문 재전송' : '모의 ' + label + ' 확정'
        "
        :loading="sending"
        :disabled="!!unavailable"
        @confirm="submit"
      >
        <p v-if="unavailable && open" role="alert">{{ unavailable }}</p>
        <StRow label="주문 수량" :value="shares(quantity)" />
        <StRow label="조각당 기준가" :value="won(price)" />
        <StRow label="거래금액" :value="won(amount)" />
        <StRow v-if="!pending" label="거래 후 잔액" :value="won(balance)" />
        <p v-else>
          이전 주문과 같은 조건으로 다시 요청해요. 이미 체결된 주문은 기존
          결과를 받아요.
        </p>
      </StSheet>
    </template>
  </section>
</template>
<style scoped>
section {
  padding: var(--space-5) var(--gutter);
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--space-3);
}
section > :first-child:is(span) {
  justify-self: start;
  gap: 6px;
}
h3 {
  margin-top: var(--space-2);
}
p {
  font-size: 14px;
  color: var(--muted);
}
.card,
.total,
.notice,
[role="alert"] {
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  background: var(--surface);
}
.card {
  box-shadow: var(--shadow);
}
.card h2 {
  border-bottom: 1px solid var(--line);
  padding-bottom: var(--space-3);
  margin-bottom: var(--space-1);
}
.total {
  background: var(--sun-soft);
  color: var(--deep);
  font-weight: 700;
}
.total strong {
  display: block;
  font-size: 30px;
}
.notice {
  background: var(--tint);
  color: var(--deep);
}
[role="alert"] {
  color: var(--danger);
  background: var(--warning-bg);
}
.stepper {
  display: grid;
  grid-template-columns: 48px minmax(0, 1fr) 48px;
  align-items: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  padding: 6px;
  background: var(--surface);
}
.stepper button {
  display: grid;
  place-items: center;
  height: 48px;
  border-radius: var(--radius-sm);
  color: var(--brand);
  background: var(--tint);
}
.stepper button:disabled {
  opacity: 0.45;
}
label {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 4px;
  font-weight: 700;
  font-size: 20px;
  white-space: nowrap;
}
input {
  border: 0;
  min-width: 0;
  width: 100%;
  max-width: 9.5ch;
  height: 48px;
  text-align: right;
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}
.long label {
  grid-column: 1 / -1;
  grid-row: 1;
}
.long input {
  max-width: 17ch;
}
.long button:last-child {
  grid-column: 3;
}
</style>
