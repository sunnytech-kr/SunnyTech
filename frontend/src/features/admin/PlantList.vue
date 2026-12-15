<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from "vue";
import { Search, ChevronLeft, ChevronRight } from "@lucide/vue";
import { shares, won } from "@/shared/format";
import {
  listPlants,
  statusLabels,
  type AdminPlant,
  type ListFilter,
} from "./plant";
import { ApiError } from "@/shared/api/client";
const props = defineProps<{
  revision: number;
  disabled: boolean;
  selected?: number;
}>();
defineEmits<{ select: [plant: AdminPlant] }>();
const keyword = ref("");
const filter = ref<ListFilter>({ page: 0, keyword: "", issuance: "" });
const tabs = { "": "전체", ISSUED: "발행", DRAFT: "미발행" } as const;
const result = ref<Awaited<ReturnType<typeof listPlants>>>();
const loading = ref(true);
const message = ref("");
let active: AbortController | undefined;

async function load(query: ListFilter) {
  active?.abort();
  const controller = new AbortController();
  active = controller;
  filter.value = query;
  loading.value = true;
  message.value = "";
  result.value = undefined;
  try {
    const next = await listPlants(query, controller.signal);
    if (controller.signal.aborted) return;
    if (!next.items.length && query.page > 0 && next.totalPages <= query.page) {
      void load({ ...query, page: Math.max(0, next.totalPages - 1) });
      return;
    }
    result.value = next;
  } catch (error) {
    if (controller.signal.aborted) return;
    message.value =
      error instanceof ApiError &&
      (error.status === 401 || error.status === 403)
        ? "관리자 세션과 권한을 확인하세요."
        : "발전소 목록을 불러오지 못했습니다.";
  } finally {
    if (active === controller) loading.value = false;
  }
}
function search(issuance = filter.value.issuance) {
  void load({ page: 0, keyword: keyword.value.trim(), issuance });
}
onMounted(() => load(filter.value));
watch(
  () => props.revision,
  () => load(filter.value),
);
onUnmounted(() => active?.abort());
</script>
<template>
  <section aria-label="발행 목록" :aria-busy="loading">
    <div class="head">
      <h2>발행 목록</h2>
      <span v-if="result"
        >검색 결과 {{ result.totalElements }}건　·　발행
        {{ result.issuedCount }}건　·　미발행 {{ result.draftCount }}건</span
      >
    </div>
    <div class="tools">
      <div class="filters">
        <button
          v-for="(title, key) in tabs"
          :key="key"
          :aria-pressed="filter.issuance === key"
          @click="search(key)"
        >
          {{ title }}
        </button>
      </div>
      <form role="search" @submit.prevent="search()">
        <input
          type="search"
          maxlength="255"
          aria-label="발전소명 검색"
          v-model="keyword"
          placeholder="발전소명으로 검색"
        />
        <button type="submit" aria-label="검색"><Search :size="18" /></button>
      </form>
    </div>
    <p v-if="loading" role="status">발전소 목록을 불러오는 중입니다.</p>
    <p v-else-if="message" role="alert">
      {{ message }} <button @click="load(filter)">다시 시도</button>
    </p>
    <p v-else-if="!result?.items.length" role="status">
      조건에 맞는 발전소가 없습니다.
    </p>
    <template v-else>
      <div class="scroll">
        <table>
          <thead>
            <tr>
              <th>발전소</th>
              <th>상태</th>
              <th>발행 수량</th>
              <th>남은 수량</th>
              <th>조각당 기준가</th>
              <th>관리</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="item in result.items"
              :key="item.plantId"
              :class="{ selected: item.plantId === selected }"
            >
              <th scope="row">
                {{ item.name }} <small>#{{ item.plantId }}</small>
              </th>
              <td>
                <span :class="item.status">{{
                  statusLabels[item.status]
                }}</span>
              </td>
              <td>
                {{ item.totalUnits === null ? "—" : shares(item.totalUnits) }}
              </td>
              <td>
                {{
                  item.availableUnits === null
                    ? "—"
                    : shares(item.availableUnits)
                }}
              </td>
              <td>
                {{ item.unitPriceKrw === null ? "—" : won(item.unitPriceKrw) }}
              </td>
              <td>
                <button
                  :disabled="disabled"
                  :aria-label="item.name + ' 관리'"
                  @click="$emit('select', item)"
                >
                  관리
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="pages">
        <span>미정 값은 — 로 표시합니다.</span>
        <button
          aria-label="이전 페이지"
          :disabled="!result.page"
          @click="load({ ...filter, page: result.page - 1 })"
        >
          <ChevronLeft :size="16" />
        </button>
        {{ result.page + 1 }} / {{ result.totalPages }}
        <button
          aria-label="다음 페이지"
          :disabled="!result.hasNext"
          @click="load({ ...filter, page: result.page + 1 })"
        >
          <ChevronRight :size="16" />
        </button>
      </div>
    </template>
  </section>
</template>
<style scoped>
section {
  background: white;
  border: 1px solid var(--line);
  border-radius: 16px;
  padding: 20px 24px 8px;
  margin-bottom: 24px;
  font-size: 14px;
}
.head,
.tools,
.filters,
.pages,
form,
button {
  display: flex;
  align-items: center;
  gap: 8px;
}
.head,
.tools,
.pages {
  flex-wrap: wrap;
}
.head {
  gap: 16px;
}
h2 {
  font-size: 18px;
}
.head span,
.pages,
small {
  font-size: 13px;
  color: var(--muted);
  font-weight: 400;
}
.tools {
  justify-content: space-between;
  margin: 16px 0;
}
button {
  justify-content: center;
  font-weight: 700;
  min-width: 40px;
  min-height: 40px;
  color: var(--brand);
  border-radius: 8px;
}
button:hover:enabled,
button[aria-pressed="true"] {
  background: var(--tint);
}
button:disabled {
  opacity: 0.4;
  cursor: default;
}
.filters button {
  padding: 0 14px;
}
form {
  border: 1px solid var(--line);
  padding: 0 4px 0 14px;
  border-radius: 8px;
}
input {
  min-width: 0;
  width: 220px;
  border: 0;
}
p {
  padding: 24px;
  text-align: center;
  color: var(--muted);
}
p button {
  margin: auto;
}
.scroll {
  overflow: auto;
  max-height: 350px;
}
table {
  width: 100%;
  min-width: 680px;
  border-collapse: collapse;
}
th,
td {
  text-align: right;
  padding: 8px 12px;
  border-bottom: 1px solid var(--line);
}
thead th {
  background: var(--canvas);
  color: var(--muted);
  position: sticky;
  top: 0;
  font-size: 13px;
  padding: 12px;
}
th:first-child,
th:nth-child(2),
td:nth-child(2) {
  text-align: left;
}
th:first-child {
  width: 28%;
}
small {
  margin-left: 4px;
}
tr.selected {
  background: var(--canvas);
}
td button {
  margin-left: auto;
  border: 1px solid var(--line);
  padding: 0 12px;
  background: white;
}
td span {
  display: inline-block;
  padding: 5px 10px;
  border-radius: 12px;
  background: var(--canvas);
  font-weight: 700;
  color: var(--muted);
  font-size: 12px;
}
.ACTIVE {
  background: var(--tint);
  color: var(--brand);
}
.SUSPENDED,
.DRAFT {
  background: var(--warning-bg);
  color: var(--warning);
}
.pages {
  padding-top: 8px;
}
.pages span {
  margin-right: auto;
}
@media (max-width: 600px) {
  section {
    padding-inline: 12px;
  }
  form {
    width: 100%;
  }
  input {
    flex: 1;
  }
}
</style>
