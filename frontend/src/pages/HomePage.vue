<script setup lang="ts">
import { ref, watch, computed } from "vue";
import { useRoute, useRouter } from "vue-router";
import { Search, Sparkles } from "@lucide/vue";
import { ApiError } from "@/shared/api/client";
import StState from "@/shared/ui/StState.vue";
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import HomeBalance from "@/features/portfolio/HomeBalance.vue";
import PlantCard from "@/features/plants/PlantCard.vue";
import {
  regionCode,
  regionLabel,
  regions,
  search,
  sorts,
  type Catalog,
} from "@/features/plants/catalog";

const route = useRoute(),
  router = useRouter();
const keyword = ref(""),
  ai = ref(false),
  retry = ref(0);
const result = ref<Catalog>(),
  error = ref("");
const sort = computed(() => String(route.query.sort ?? "NAME_ASC"));
const region = computed(() =>
  typeof route.query.region === "string"
    ? regionCode(route.query.region.trim())
    : "",
);
// The API accepts exact regional codes and free-form locations saved by admins.
const seenRegions = ref(new Set(Object.keys(regions)));
const regionOptions = computed(() => {
  const options = new Set(seenRegions.value);
  if (region.value) options.add(region.value);
  return [...options];
});
const loading = ref(false);
const sameSearch = computed(
  () =>
    keyword.value.trim() === (route.query.keyword ?? "") &&
    ai.value === (route.query.ai === "1"),
);
function submit(selectedRegion = region.value) {
  const q = keyword.value.trim();
  if (ai.value && !q) return;
  if (sameSearch.value && selectedRegion === region.value) {
    if (loading.value) return;
    if (!Number(route.query.page)) {
      retry.value++;
      return;
    }
  }
  router.push({
    path: "/",
    query: {
      keyword: q || undefined,
      ai: ai.value ? "1" : undefined,
      region: ai.value ? undefined : selectedRegion || undefined,
      sort: ai.value ? undefined : route.query.sort,
    },
  });
}
function correctPage(page: number) {
  router.replace({
    path: "/",
    query: { ...route.query, page: page ? String(page) : undefined },
  });
}
function update(changes: { page?: string; sort?: string }) {
  router.push({ path: "/", query: { ...route.query, ...changes } });
}
watch(
  [() => route.fullPath, retry],
  (_, __, cleanup) => {
    if (route.name !== "home") return;
    const controller = new AbortController();
    cleanup(() => controller.abort());
    keyword.value = String(route.query.keyword ?? "").slice(0, 255);
    ai.value = route.query.ai === "1" && !!keyword.value.trim();
    const page = Number(route.query.page ?? 0);
    if (!Number.isInteger(page) || page < 0 || page > 2_147_483_647) {
      correctPage(0);
      return;
    }
    error.value = "";
    loading.value = true;
    search(
      keyword.value,
      ai.value,
      sort.value,
      page,
      controller.signal,
      region.value,
    )
      .then((data) => {
        if (controller.signal.aborted) return;
        const lastPage = Math.max(0, data.totalPages - 1);
        if (page > lastPage) {
          correctPage(lastPage);
          return;
        }
        for (const item of data.items) {
          if (item.region) seenRegions.value.add(regionCode(item.region));
        }
        result.value = data;
        loading.value = false;
      })
      .catch((e) => {
        if (controller.signal.aborted) return;
        loading.value = false;
        result.value = undefined;
        error.value =
          e instanceof ApiError && e.code === "UNSUPPORTED_SEARCH_CONDITION"
            ? "지원하지 않는 조건이에요. 지역, 배당률 또는 위험도로 검색해 주세요."
            : e instanceof ApiError && e.code === "AI_SEARCH_UNAVAILABLE"
              ? "AI 검색을 이용할 수 없어요. 이름 검색을 이용해 주세요."
              : "연결을 확인하고 다시 시도해 주세요.";
      });
  },
  { immediate: true },
);
</script>
<template>
  <section class="intro">
    <HomeBalance />
    <div class="search-panel">
      <h1>태양광 발전소 둘러보기</h1>
      <form role="search" @submit.prevent="submit()">
        <div class="mode">
          <button type="button" :aria-pressed="!ai" @click="ai = false">
            이름 검색
          </button>
          <button type="button" :aria-pressed="ai" @click="ai = true">
            <Sparkles :size="15" />AI 검색
          </button>
          <select
            v-if="!ai"
            aria-label="지역"
            :value="region"
            @change="submit(($event.target as HTMLSelectElement).value)"
          >
            <option value="">전체 지역</option>
            <option v-for="value in regionOptions" :key="value" :value="value">
              {{ regionLabel(value) }}
            </option>
          </select>
        </div>
        <div class="field">
          <input
            v-model="keyword"
            aria-label="상품 검색"
            type="search"
            maxlength="255"
            :required="ai"
            :placeholder="
              ai ? '전남에서 배당률 8% 이상' : '발전소 이름을 입력하세요'
            "
          />
          <button
            type="submit"
            aria-label="검색하기"
            :disabled="(ai && !keyword.trim()) || (loading && sameSearch)"
          >
            <Search :size="20" />
          </button>
        </div>
      </form>
    </div>
  </section>
  <section class="products" aria-label="투자상품 목록" :aria-busy="loading">
    <div class="heading">
      <h2>
        투자상품
        <span v-if="result?.totalElements != null">{{
          result.totalElements
        }}</span>
      </h2>
      <RouterLink v-if="route.fullPath !== '/'" to="/">초기화</RouterLink>
      <select
        v-if="route.query.ai !== '1'"
        aria-label="정렬"
        :value="sort"
        @change="
          update({
            sort: ($event.target as HTMLSelectElement).value,
            page: undefined,
          })
        "
      >
        <option v-for="(label, key) in sorts" :key="key" :value="key">
          {{ label }}
        </option>
      </select>
    </div>
    <StState
      v-if="error"
      status="error"
      :description="error"
      @retry="retry++"
    />
    <StState
      v-else-if="!result || (loading && !result.items.length)"
      status="loading"
    />
    <template v-else>
      <StState
        v-if="!result.items.length && result.totalPages > 1"
        status="empty"
        title="이 페이지에는 표시할 상품이 없어요"
        description="다른 페이지를 확인해 주세요."
      />
      <div
        v-else-if="!result.items.length && route.fullPath === '/'"
        class="empty-list"
      >
        <PlantPhoto />
        <h3>아직 등록된 발전소가 없어요</h3>
        <p>상품이 등록되면 여기서 가격과 예상 배당수익률을 확인할 수 있어요.</p>
      </div>
      <StState
        v-else-if="!result.items.length"
        status="empty"
        title="검색 결과가 없어요"
        description="다른 이름이나 조건으로 검색해 주세요."
      />
      <div v-else class="cards" :inert="loading">
        <PlantCard
          v-for="(item, index) in result.items"
          :key="item.plantId"
          :item="item"
          :priority="index === 0"
        />
      </div>
      <div v-if="result.totalPages > 1" class="pages">
        <button
          :disabled="loading || !result.page"
          @click="update({ page: String(result.page - 1) })"
        >
          이전
        </button>
        <span>{{ result.page + 1 }} / {{ result.totalPages }}</span>
        <button
          :disabled="loading || !result.hasNext"
          @click="update({ page: String(result.page + 1) })"
        >
          다음
        </button>
      </div>
    </template>
    <p>
      예상 배당수익률은 확정 수익이 아니며, 모의투자 금액은 실제 자산이
      아닙니다.
    </p>
  </section>
</template>
<style scoped>
.intro {
  padding: 20px var(--gutter);
  background: var(--canvas);
}
form {
  margin-top: 16px;
  background: white;
  padding: 8px 12px 12px;
  border-radius: var(--radius-lg);
}
.mode,
.field,
.heading,
.pages,
button,
.heading a {
  display: flex;
  align-items: center;
  gap: 6px;
}
.mode select {
  margin-left: auto;
  width: 96px;
  flex-shrink: 0;
  padding-inline: 0;
  text-overflow: ellipsis;
}
.mode {
  flex-wrap: wrap;
}
@media (max-width: 359px) {
  .mode {
    gap: 2px;
  }
  .mode button[type="button"] {
    padding-inline: 4px;
  }
}
.mode button {
  font-weight: 700;
  color: var(--muted);
  padding: 0 8px;
}
.mode [aria-pressed="true"] {
  color: var(--brand);
  box-shadow: inset 0 -3px var(--brand);
}
.field {
  margin-top: 8px;
  min-height: 56px;
  background: var(--canvas);
  border-radius: var(--radius-sm);
  gap: 0;
}
input {
  align-self: stretch;
  padding-left: 12px;
  width: 100%;
  min-width: 0;
  border: none;
  font-size: 15px;
  background: none;
}
button,
.heading a,
select {
  min-height: 44px;
  min-width: 44px;
  justify-content: center;
  color: var(--brand);
  font-size: 14px;
}
button:disabled {
  opacity: 0.5;
  cursor: default;
}
.empty-list {
  background: white;
  padding: 12px 12px 20px;
  border-radius: var(--radius-lg);
  text-align: center;
}
.products {
  padding: 0 var(--gutter) 24px;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
}
.heading {
  justify-content: space-between;
  flex-wrap: wrap;
}
.heading span {
  color: var(--brand);
}
select {
  font: inherit;
  font-size: 14px;
  background: none;
  border: none;
}
.pages {
  justify-content: center;
  gap: 24px;
}
p {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.55;
  padding: 6px 8px;
}
.cards {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
}
.cards[inert] {
  opacity: 0.6;
}
@media (min-width: 768px) {
  .cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 20px;
  }
  .intro {
    display: grid;
    grid-template-columns: minmax(300px, 35%) minmax(0, 1fr);
    align-items: center;
    gap: 24px;
  }
  .intro .balance {
    margin-bottom: 0;
  }
}
@media (min-width: 1024px) {
  .cards {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .intro {
    padding-block: 32px;
  }
  .heading h2 {
    font-size: 20px;
  }
}
</style>
