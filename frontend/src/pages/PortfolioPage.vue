<script setup lang="ts">
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import { onUnmounted, ref, shallowRef } from "vue";
import { ChevronRight, Sun } from "@lucide/vue";
import { portfolio, trades } from "@/features/portfolio/api";
import PnlValue from "@/features/portfolio/PnlValue.vue";
import { won, kst, shares } from "@/shared/format";
import StState from "@/shared/ui/StState.vue";
import StRow from "@/shared/ui/StRow.vue";
import StButton from "@/shared/ui/StButton.vue";

const wideScreen = window.matchMedia("(min-width: 768px)");
const expanded = ref(wideScreen.matches);
function syncSummary() {
  expanded.value = wideScreen.matches;
}
wideScreen.addEventListener("change", syncSummary);
onUnmounted(() => wideScreen.removeEventListener("change", syncSummary));

const controller = new AbortController();
onUnmounted(() => controller.abort());
const account = shallowRef<Awaited<ReturnType<typeof portfolio>>>();
const failed = ref(false);
const history = shallowRef<Awaited<ReturnType<typeof trades>>>();
const page = ref(0);
const historyFailed = ref(false);

async function refresh() {
  failed.value = false;
  try {
    account.value = await portfolio(controller.signal);
  } catch {
    failed.value = true;
  }
}

async function loadHistory(next = page.value) {
  page.value = next;
  historyFailed.value = false;
  history.value = undefined;
  try {
    history.value = await trades(next, controller.signal);
  } catch {
    historyFailed.value = true;
  }
}
refresh();
loadHistory();
</script>
<template>
  <section class="portfolio">
    <StState v-if="failed" status="error" @retry="refresh" />
    <StState v-else-if="!account" status="loading" />
    <template v-else>
      <div>
        <h1>
          {{
            account.holdings.length || !history || history.items.length || page
              ? "내 조각 거래"
              : "첫 투자를 시작해요"
          }}
        </h1>
        <p>
          {{
            account.holdings.length
              ? "보유 상품을 선택해 기준가로 매수·환매하세요."
              : "현재 보유한 조각이 없어요."
          }}
        </p>
      </div>
      <div class="panel overview">
        <p>
          {{
            account.holdings.length ? "보유 조각의 모의 평가액" : "가상 예수금"
          }}
        </p>
        <strong class="total">{{
          won(
            account.holdings.length
              ? account.summary.totalHoldingValueKrw
              : account.summary.availableCashKrw,
          )
        }}</strong>
        <p>{{ kst(account.summary.valuedAt) }} 기준</p>
        <details :open="expanded">
          <summary>내 포트폴리오</summary>
          <StRow
            label="총 평가 자산"
            :value="won(account.summary.totalAssetsKrw)"
          />
          <StRow
            label="예수금"
            :value="won(account.summary.availableCashKrw)"
          />
          <StRow
            label="조각 평가액"
            :value="won(account.summary.totalHoldingValueKrw)"
          />
          <StRow label="평가 손익"
            ><PnlValue :value="account.summary.unrealizedPnlKrw"
          /></StRow>
          <StRow label="실현 손익"
            ><PnlValue :value="account.summary.realizedPnlKrw"
          /></StRow>
          <StRow
            label="누적 배당금"
            :value="won(account.summary.paidDividendsKrw)"
          />
          <StRow label="총손익"
            ><PnlValue :value="account.summary.totalPnlKrw"
          /></StRow>
          <StRow label="총수익률"
            ><PnlValue :value="account.summary.totalReturnPct" rate
          /></StRow>
        </details>
      </div>
      <div class="positions">
        <h2>
          보유 상품 <span>{{ account.holdings.length }}</span>
        </h2>
        <div v-if="!account.holdings.length" class="panel empty">
          <Sun :size="36" aria-hidden="true" />
          <h3>아직 보유한 조각이 없어요</h3>
          <p>상품에서 발전소별 예상 수익을 살펴보세요.</p>
          <RouterLink class="action" to="/">투자상품 둘러보기</RouterLink>
        </div>
        <article v-for="item in account.holdings" :key="item.plantId">
          <div class="panel">
            <RouterLink
              class="title"
              :to="{ name: 'plant', params: { plantId: item.plantId } }"
            >
              <span class="plant-label"
                ><PlantPhoto thumbnail :plant-id="item.plantId" />
                <h3>{{ item.plantName }}</h3></span
              >
              <ChevronRight :size="20" aria-hidden="true" />
            </RouterLink>
            <p>
              {{ shares(item.quantity) }} · 조각당
              {{ won(item.currentUnitPriceKrw) }}
            </p>
            <StRow label="모의 평가액" :value="won(item.marketValueKrw)" />
            <StRow label="평가 손익">
              <PnlValue :value="item.unrealizedPnlKrw" /> (<PnlValue
                rate
                :value="item.returnPct"
              />)</StRow
            >
            <p
              v-if="
                item.priceExpired ||
                !item.priceVersion ||
                item.currentUnitPriceKrw === null
              "
              class="warning"
            >
              {{
                item.priceExpired
                  ? "기준가가 만료됐어요."
                  : "기준가를 확인할 수 없어요."
              }}
              거래 가능 여부는 상세에서 확인하세요.
            </p>
          </div>
          <div
            v-if="
              !item.priceExpired &&
              item.priceVersion &&
              item.currentUnitPriceKrw !== null
            "
            class="buttons"
          >
            <RouterLink
              v-for="side in ['BUY', 'REDEEM']"
              :key="side"
              class="action"
              :to="{
                name: 'trade',
                params: { plantId: item.plantId },
                query: { side },
              }"
              >{{ side === "BUY" ? "매수하기" : "매도하기" }}</RouterLink
            >
          </div>
        </article>
        <h2>거래 내역</h2>
        <div class="panel">
          <StState v-if="historyFailed" status="error" @retry="loadHistory()" />
          <StState v-else-if="!history" status="loading" />
          <template v-else>
            <p v-if="!history.items.length">체결된 거래가 없어요.</p>
            <div
              v-for="trade in history.items"
              :key="trade.tradeId"
              class="trade"
            >
              <b>{{ trade.plantName }}</b>
              <p>{{ kst(trade.executedAt) }}</p>
              <StRow
                :label="
                  (trade.side === 'BUY' ? '매수' : '환매') +
                  ' · ' +
                  shares(trade.quantity)
                "
                :value="won(trade.amountKrw)"
              />
              <StRow v-if="trade.side === 'REDEEM'" label="실현 손익"
                ><PnlValue :value="trade.realizedPnlKrw"
              /></StRow>
            </div>
            <div v-if="page || history.hasNext" class="buttons">
              <StButton
                variant="secondary"
                :disabled="!page"
                @click="loadHistory(page - 1)"
                >이전</StButton
              >
              <StButton
                variant="secondary"
                :disabled="!history.hasNext"
                @click="loadHistory(page + 1)"
                >다음</StButton
              >
            </div>
          </template>
        </div>
        <p>
          모의 기준가로 평가한 금액으로, 실제 보유 자산이나 거래 내역이
          아닙니다.
        </p>
      </div>
    </template>
  </section>
</template>
<style scoped>
.portfolio {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 16px;
  padding: 24px var(--gutter) 32px;
}
h2 {
  margin-top: 8px;
  font-size: 18px;
}
h2 span,
.plant-label,
.total,
.title,
summary {
  color: var(--brand);
}
p {
  font-size: 13px;
  color: var(--muted);
  line-height: 1.6;
}
h1 + p,
.buttons {
  margin-top: 10px;
}
.panel {
  padding: 16px 18px;
  box-shadow: var(--shadow);
  background: white;
  border-radius: var(--radius-lg);
}
.overview {
  background: var(--brand);
  color: white;
  padding: 20px;
}
.overview > p,
.overview summary,
.overview .total {
  color: white;
}
.overview details[open] {
  background: white;
  border-radius: 12px;
  color: var(--ink);
  padding: 0 12px 8px;
}
.overview details[open] summary {
  color: var(--brand);
}
.total {
  font-size: clamp(24px, 8vw, 32px);
  display: block;
  margin: 4px 0;
}
summary {
  cursor: pointer;
  font-size: 14px;
  font-weight: 700;
  line-height: 44px;
}
details,
.trade + .trade {
  border-top: 1px solid var(--line);
  margin-top: 12px;
}
.trade + .trade {
  padding-top: 16px;
}
.title,
.action {
  display: flex;
  align-items: center;
  min-height: 44px;
  justify-content: space-between;
}
.title svg {
  flex: none;
}
.buttons {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.action {
  background: var(--brand);
  color: white;
  justify-content: center;
  min-height: 50px;
  font-weight: 700;
  border-radius: var(--radius-md);
  border: 1px solid var(--brand);
}
.action + .action {
  background: white;
  color: var(--brand);
}
.warning {
  color: var(--warning);
}
.empty {
  padding-block: 28px;
  display: grid;
  gap: 12px;
  text-align: center;
}
.empty svg {
  color: var(--sun);
  margin: auto;
}
.positions {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 16px;
}
@media (min-width: 768px) {
  .portfolio {
    grid-template-columns: minmax(300px, 35%) minmax(0, 1fr);
    gap: 24px;
    align-items: start;
  }
  .portfolio > :first-child {
    grid-column: 1 / -1;
  }
  .positions h2:first-child {
    margin-top: 0;
  }
}
</style>
