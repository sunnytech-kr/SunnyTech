<script setup lang="ts">
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { computed, ref, watch, onMounted, onUnmounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, ApiError } from "@/shared/api/client";
import { won, shares, returnRate, kst } from "@/shared/format";
import StField from "@/shared/ui/StField.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";
import StState from "@/shared/ui/StState.vue";

interface Plant {
  name: string;
  unitPriceKrw: number | null;
  buyable: boolean;
}
interface Estimate {
  plantId: number;
  currentUnitPriceKrw: number;
  quantity: number;
  holdingMonths: number;
  investedAmountKrw: number;
  unusedAmountKrw: number | null;
  estimatedDividendKrw: number;
  estimatedTradingPnlKrw: number;
  estimatedTotalPnlKrw: number;
  estimatedReturnPct: number;
  forecastAsOf: string;
  affordable: boolean | null;
  stockAvailable: boolean;
}
const route = useRoute(),
  router = useRouter();
const id = String(route.params.plantId);
const plant = ref<Plant>();
const result = ref<Estimate>();
const currentPrice = ref<number>();
const previousPrice = ref<number>();
const amountMode = ref(false);
const quantity = ref("5"),
  amount = ref(""),
  price = ref("");
const months = ref(12),
  retry = ref(0);
const error = ref("");
const lifetime = new AbortController();
onUnmounted(() => lifetime.abort());
async function load() {
  error.value = "";
  try {
    const detail = (await api(`/plants/${id}`, {
      signal: lifetime.signal,
    })) as Plant;
    if (detail.unitPriceKrw == null) {
      error.value = "현재 기준가가 없어 계산할 수 없어요.";
      return;
    }
    currentPrice.value = detail.unitPriceKrw;
    price.value = String(detail.unitPriceKrw);
    plant.value = detail;
  } catch {
    error.value = "발전소 정보를 불러오지 못했어요.";
  }
}
onMounted(load);
function valid(input: string, min: number) {
  return (
    /^\d+$/.test(input) &&
    Number.isSafeInteger(Number(input)) &&
    Number(input) >= min
  );
}
const input = computed(() =>
  amountMode.value ? amount.value : quantity.value,
);
const messages: Record<string, string> = {
  INVALID_HORIZON: "발전소 운영 기간 안에서 보유 기간을 선택해 주세요.",
  ZERO_PURCHASE_QUANTITY: "한 조각 이상 살 수 있는 금액을 입력해 주세요.",
  FORECAST_UNAVAILABLE: "아직 예상 배당을 계산할 수 없어요.",
  PRICE_EXPIRED: "기준가가 만료됐어요. 상세에서 새 가격을 확인해 주세요.",
  PRICE_UNAVAILABLE: "기준가를 확인할 수 없어요.",
};
watch([plant, amountMode, input, months, price, retry], (_, __, cleanup) => {
  result.value = undefined;
  error.value = "";
  if (!plant.value || !valid(input.value, 1) || !valid(price.value, 0)) return;
  const request = new AbortController();
  const body = {
    holdingMonths: months.value,
    assumedSellPriceKrw: Number(price.value),
    [amountMode.value ? "investmentAmountKrw" : "quantity"]: Number(
      input.value,
    ),
  };
  const timer = setTimeout(async () => {
    try {
      const data = (await api(`/plants/${id}/simulation`, {
        method: "POST",
        body,
        signal: request.signal,
      })) as Estimate;
      if (request.signal.aborted) return;
      if (
        String(data.plantId) !== id ||
        !Number.isSafeInteger(data.currentUnitPriceKrw) ||
        data.currentUnitPriceKrw < 1 ||
        !Number.isSafeInteger(data.quantity) ||
        data.quantity < 1
      )
        throw new Error();
      if (data.currentUnitPriceKrw !== currentPrice.value) {
        previousPrice.value = currentPrice.value;
        currentPrice.value = data.currentUnitPriceKrw;
      }
      result.value = data;
    } catch (e) {
      if (!request.signal.aborted)
        error.value =
          (e instanceof ApiError && messages[e.code ?? ""]) ||
          "계산 결과를 불러오지 못했어요.";
    }
  }, 270);
  cleanup(() => {
    clearTimeout(timer);
    request.abort();
  });
});
function trade() {
  if (result.value)
    router.push({
      name: "trade",
      params: { plantId: id },
      query: { side: "BUY", quantity: String(result.value.quantity) },
    });
}
</script>
<template>
  <section>
    <StState
      v-if="!plant"
      :status="error ? 'error' : 'loading'"
      :title="error"
      @retry="load"
    />
    <template v-else>
      <div class="plant-label">
        <PlantPhoto thumbnail :plant-id="Number(id)" />
        <h1>{{ plant.name }}</h1>
      </div>
      <div class="summary" aria-live="polite">
        <span>향후 {{ months }}개월 예상 배당금</span>
        <strong>{{ result ? won(result.estimatedDividendKrw) : "" }}</strong>
        <small>현재 기준가 {{ won(currentPrice) }} · 조각당</small>
      </div>
      <div class="card">
        <div class="choices">
          <button :aria-pressed="!amountMode" @click="amountMode = false">
            수량으로
          </button>
          <button :aria-pressed="amountMode" @click="amountMode = true">
            금액으로
          </button>
        </div>
        <StField
          v-if="amountMode"
          v-model="amount"
          label="투자 금액 (원)"
          inputmode="numeric"
          placeholder="금액 입력"
          :error="valid(amount, 1) ? '' : '1원 이상 정수로 입력해 주세요.'"
        />
        <template v-else>
          <StField
            v-model="quantity"
            label="투자 수량 (조각)"
            inputmode="numeric"
            :error="
              valid(quantity, 1) ? '' : '1조각 이상 정수로 입력해 주세요.'
            "
          />
          <input
            type="range"
            min="1"
            max="100"
            :value="quantity"
            aria-label="수량 빠른 선택"
            @input="quantity = ($event.target as HTMLInputElement).value"
          />
          <div class="choices">
            <button
              v-for="n in [5, 10]"
              :key="n"
              :aria-pressed="quantity === String(n)"
              @click="quantity = String(n)"
            >
              {{ shares(n) }}
            </button>
          </div>
        </template>
        <h2>보유 기간</h2>
        <div class="choices">
          <button
            v-for="n in [1, 3, 6, 12]"
            :key="n"
            :aria-pressed="months === n"
            @click="months = n"
          >
            {{ n }}개월
          </button>
        </div>
        <StField
          v-model="price"
          label="가정 매도가 (원/조각)"
          inputmode="numeric"
          :error="valid(price, 0) ? '' : '0원 이상 정수로 입력해 주세요.'"
        />
      </div>
      <StState v-if="error" status="error" :title="error" @retry="retry++" />
      <div v-else-if="result" class="card">
        <h2>예상 손익</h2>
        <div>
          <StRow label="투자 수량" :value="shares(result.quantity)" />
          <StRow
            label="모의 매입 금액"
            :value="won(result.investedAmountKrw)"
          />
          <StRow
            v-if="amountMode"
            label="남는 금액"
            :value="won(result.unusedAmountKrw)"
          />
          <StRow
            label="매매 손익"
            :value="won(result.estimatedTradingPnlKrw)"
          />
          <StRow
            label="배당 포함 손익"
            :value="won(result.estimatedTotalPnlKrw)"
          />
          <StRow
            label="보유 기간 수익률"
            :value="returnRate(result.estimatedReturnPct)"
          />
        </div>
        <small
          >예측 기준 {{ kst(result.forecastAsOf) }}<br />모의 계산은 계좌를
          변경하지 않으며 실제 수익을 보장하지 않아요.</small
        >
        <p v-if="previousPrice != null" role="status">
          기준가가 {{ won(previousPrice) }}에서
          {{ won(result.currentUnitPriceKrw) }}으로 변경됐어요. 매수 전에 금액을
          다시 확인해 주세요.
        </p>
        <p v-if="!plant.buyable">현재 매수할 수 없는 상품이에요.</p>
        <p v-else-if="!result.stockAvailable">매수 가능한 조각이 부족해요.</p>
        <p v-else-if="result.affordable === false">예수금이 부족해요.</p>
        <StButton v-else @click="trade">{{
          result.affordable === null ? "로그인 후 매수 검토" : "매수 조건 확인"
        }}</StButton>
      </div>
      <StState
        v-else-if="valid(input, 1) && valid(price, 0)"
        status="loading"
        title="예상 손익을 계산하고 있어요"
      />
    </template>
  </section>
</template>
<style scoped>
section,
.card,
.summary {
  display: grid;
  gap: var(--space-4);
}
section {
  padding: var(--space-5) var(--gutter);
}
.card,
.summary {
  padding: 20px;
  border-radius: var(--radius-lg);
  background: white;
  box-shadow: var(--shadow);
}
.summary {
  background: var(--brand);
  color: white;
  gap: 6px;
}
.summary strong {
  font-size: 32px;
  color: var(--sun);
}
small {
  font-size: 13px;
  color: var(--muted);
}
.summary small {
  color: var(--tint);
}
.choices {
  display: flex;
  gap: 6px;
}
button[aria-pressed] {
  flex: 1;
  min-height: 44px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  font-size: 14px;
}
button[aria-pressed="true"] {
  background: var(--tint);
  border-color: var(--brand);
  color: var(--brand);
  font-weight: 700;
}
input {
  width: 100%;
  accent-color: var(--brand);
  height: 44px;
  margin: -10px 0;
}
p {
  color: var(--warning);
  font-size: 14px;
}
</style>
