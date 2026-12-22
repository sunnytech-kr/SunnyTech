<script setup lang="ts">
import { computed, ref, nextTick } from "vue";
import { changedTerms, termFields, termKeys } from "@/features/admin/terms";
import PlantList from "@/features/admin/PlantList.vue";
import PhotoEditor from "@/features/admin/PhotoEditor.vue";
import { ShieldCheck, ClipboardCheck, ArrowRight } from "@lucide/vue";
import {
  actions,
  operate,
  explain,
  type Action,
  type AdminPlant,
  type Result,
} from "@/features/admin/plant";
import { won } from "@/shared/format";
import StButton from "@/shared/ui/StButton.vue";
import StSheet from "@/shared/ui/StSheet.vue";
import StField from "@/shared/ui/StField.vue";

const revision = ref(0);
const editor = ref<HTMLElement>();
async function selectPlant(item: AdminPlant) {
  if (busy.value) return;
  resetTarget();
  target.value = String(item.plantId);
  issued.value = item.issued;
  if (!item.issued) {
    saved.value = termFields(item);
    Object.assign(edit.value, saved.value);
  }
  selectedName.value = item.name;
  status.value = item.status === "SUSPENDED" ? "ACTIVE" : "SUSPENDED";
  switchTo("edit");
  await nextTick();
  editor.value?.focus();
}
const action = ref<Action>("register");
const target = ref("");
const selectedName = ref("");
const issued = ref<boolean>();
const valuation = ref<number>();
const latest = ref<Result>();
const busy = ref(false);
const error = ref("");
const open = ref(false);
const confirmed = ref("");
const id = computed(() => Number(target.value));
const validId = computed(
  () => /^[1-9]\d*$/.test(target.value) && Number.isSafeInteger(id.value),
);
const registering = computed(() => action.value === "register");
const fields = () => ({
  name: "",
  region: "",
  description: "",
  ...termFields(),
});
const edit = ref(fields());
const saved = ref(termFields());
const requiresValuation = ref(false);
const draft = ref({
  ...fields(),
  sourceCode: "",
  externalId: "",
  targetInitialPriceKrw: "10000",
  discountRatePct: "8",
  marketRegion: "MAINLAND",
});
const form = computed(() => (registering.value ? draft.value : edit.value));
const clearDescription = ref(false);
const status = ref("SUSPENDED");
const reason = ref("");
const guidance: Record<Action, string> = {
  register:
    "등록 후 발급되는 발전소 ID를 별도로 보관하세요. 미발행 발전소는 공개 목록에 표시되지 않습니다.",
  edit: "변경할 항목만 입력하세요. 빈칸은 기존 값을 유지합니다.",
  value:
    "발전량과 시장 가격을 예측해 현재 가치를 평가합니다. 이미 발행한 상품은 기준가가 갱신될 수 있습니다.",
  issue:
    "최초 발행에는 DCF 평가와 12개월 예측이 필요합니다. 발행 수량과 단가는 서버에서 확정됩니다.",
  status:
    "중단과 재개 사유는 변경 이력에 남습니다. 실제 거래 가능 여부는 가격 유효기간 등에도 영향을 받습니다.",
  remove:
    "미발행 발전소만 삭제할 수 있습니다. 관련 기록이 있으면 삭제가 제한됩니다.",
};
function switchTo(next: Action) {
  action.value = next;
  error.value = "";
  confirmed.value = "";
}
function resetTarget() {
  selectedName.value = "";
  issued.value = undefined;
  valuation.value = undefined;
  saved.value = termFields();
  requiresValuation.value = false;
  edit.value = fields();
  clearDescription.value = false;
  reason.value = "";
  status.value = "SUSPENDED";
  error.value = "";
  confirmed.value = "";
}
function payload() {
  const {
    name,
    region,
    description,
    monthlyOperatingCostKrw: cost,
  } = form.value;
  if (registering.value) {
    if (!Number.isSafeInteger(Number(cost)))
      throw new RangeError("운영비 범위를 확인하세요.");
    const d = draft.value;
    if (
      !name.trim() ||
      !region.trim() ||
      !d.sourceCode.trim() ||
      !d.externalId.trim()
    )
      throw new RangeError("공백만 입력할 수 없습니다.");
    if (
      d.sourceCode.trim().toUpperCase() === "KOEN" &&
      !/^[^:\s]+:[^:\s]+$/.test(d.externalId.trim())
    )
      throw new RangeError("KOEN 설비 ID를 ippt:hogi 형식으로 입력하세요.");
    if (d.operationEndDate <= d.operationStartDate)
      throw new RangeError("운영 종료일은 시작일 이후여야 합니다.");
    if (!Number.isSafeInteger(Number(d.targetInitialPriceKrw)))
      throw new RangeError("목표 단가 범위를 확인하세요.");
    return {
      ...d,
      name: name.trim(),
      region: region.trim(),
      description: description.trim() || null,
      sourceCode: d.sourceCode.trim(),
      externalId: d.externalId.trim(),
      capacityKw: Number(d.capacityKw),
      targetInitialPriceKrw: Number(d.targetInitialPriceKrw),
      discountRatePct: Number(d.discountRatePct),
      recWeight: Number(d.recWeight),
      monthlyOperatingCostKrw: Number(cost),
    };
  }
  if (action.value === "edit") {
    const terms = issued.value ? {} : changedTerms(edit.value, saved.value);
    if (
      !name.trim() &&
      !region.trim() &&
      !description.trim() &&
      !clearDescription.value &&
      !Object.keys(terms).length
    )
      throw new RangeError("수정할 항목을 입력하세요.");
    return {
      name: name.trim() || undefined,
      region: region.trim() || undefined,
      description: clearDescription.value
        ? null
        : description.trim() || undefined,
      ...terms,
    };
  }
  if (action.value === "status") {
    if (!reason.value.trim()) throw new RangeError("변경 사유를 입력하세요.");
    return { status: status.value, reason: reason.value.trim() };
  }
}
async function submit() {
  if (busy.value) return;
  error.value = "";
  if (!registering.value && !validId.value) {
    error.value = "유효한 발전소 ID를 입력하세요.";
    return;
  }
  if (action.value === "issue" && requiresValuation.value) {
    error.value = "발행 조건이 변경되었습니다. DCF 평가를 다시 실행하세요.";
    return;
  }
  if (action.value === "issue" || action.value === "remove") {
    if (!open.value) {
      confirmed.value = "";
      open.value = true;
      return;
    }
    if (confirmed.value !== target.value) return;
  }
  busy.value = true;
  try {
    const body = payload();
    const result = await operate(action.value, id.value, body);
    latest.value = result;
    revision.value++;
    if (registering.value) {
      resetTarget();
      target.value = String(result.id);
      selectedName.value = draft.value.name.trim();
      saved.value = termFields(draft.value);
      Object.assign(edit.value, saved.value);
      draft.value = {
        ...draft.value,
        ...fields(),
        discountRatePct: draft.value.discountRatePct,
        targetInitialPriceKrw: draft.value.targetInitialPriceKrw,
        externalId: "",
      };
      switchTo("value");
    } else if (action.value === "edit") {
      if (edit.value.name.trim()) selectedName.value = edit.value.name.trim();
      if (body && !issued.value) {
        for (const key of termKeys) {
          if (Object.hasOwn(body, key)) {
            saved.value[key] = String(edit.value[key]);
            valuation.value = undefined;
            requiresValuation.value = true;
          }
        }
      }
      edit.value = { ...fields(), ...saved.value };
      clearDescription.value = false;
    } else if (action.value === "remove") {
      target.value = "";
      resetTarget();
      switchTo("register");
    } else if (action.value === "issue") {
      switchTo("status");
    } else if (action.value === "status") {
      reason.value = "";
    }
    if (result.issued !== undefined) issued.value = result.issued;
    if (result.issued) {
      edit.value.monthlyOperatingCostKrw = "";
      valuation.value = undefined;
    }
    if (result.valuation !== undefined && !result.issued) {
      valuation.value = result.valuation;
      requiresValuation.value = false;
    }
  } catch (e) {
    error.value = e instanceof RangeError ? e.message : explain(e);
  } finally {
    open.value = false;
    busy.value = false;
  }
}
</script>
<template>
  <h1>조각 발행 관리</h1>
  <p class="intro">
    발전소를 등록하거나 목록에서 관리를 선택하면 대표 사진을 올릴 수 있습니다.
  </p>
  <PlantList
    :revision="revision"
    :disabled="busy"
    :selected="registering ? undefined : id"
    @select="selectPlant"
  />
  <div class="tabs" aria-label="발전소 작업" ref="editor" tabindex="-1">
    <button
      v-for="(label, key) in actions"
      :key="key"
      :disabled="busy"
      :aria-pressed="action === key"
      @click="switchTo(key)"
    >
      {{ label }}
    </button>
  </div>
  <div class="columns">
    <form aria-label="발전소 작업" @submit.prevent="submit">
      <fieldset :disabled="busy">
        <h2>{{ actions[action] }}</h2>
        <p>{{ guidance[action] }}</p>
        <template v-if="!registering">
          <StField
            v-model="target"
            label="발전소 ID"
            required
            inputmode="numeric"
            pattern="[1-9][0-9]*"
            placeholder="등록 결과의 ID 입력"
            @update:model-value="resetTarget"
          />
          <strong v-if="selectedName"
            >{{ selectedName }} · #{{ target }}</strong
          >
        </template>
        <div v-if="registering || action === 'edit'" class="grid">
          <StField
            label="발전소명"
            v-model="form.name"
            maxlength="255"
            :required="registering"
          />
          <StField
            label="지역"
            v-model="form.region"
            maxlength="80"
            :required="registering"
          />
          <StField
            label="설명 (선택)"
            v-model="form.description"
            :disabled="!registering && clearDescription"
          />
          <label v-if="!registering"
            ><input type="checkbox" v-model="clearDescription" /> 기존 설명
            지우기</label
          >
          <template v-else>
            <StField
              label="원천 코드"
              v-model="draft.sourceCode"
              maxlength="32"
              placeholder="예) KOEN"
              required
            />
            <StField
              label="설비 ID"
              v-model="draft.externalId"
              maxlength="128"
              placeholder="KOEN은 ippt:hogi"
              required
            />
            <label class="select"
              >전력 시장<select v-model="draft.marketRegion">
                <option value="MAINLAND">육지</option>
                <option value="JEJU">제주</option>
              </select></label
            >
          </template>
        </div>
        <template v-if="registering || (action === 'edit' && issued !== true)">
          <div class="terms">
            <h3>발행 조건</h3>
            <p v-if="!registering">
              조건을 변경하면 발행 전에 DCF 평가를 다시 실행해야 합니다.
            </p>
          </div>
          <div class="grid">
            <StField
              label="월 운영비 (원)"
              v-model="form.monthlyOperatingCostKrw"
              type="number"
              min="0"
              :required="registering"
            />
            <StField
              label="설비 용량 (kW)"
              v-model="form.capacityKw"
              type="number"
              min="0.000001"
              max="99999999999999.999999"
              step="0.000001"
              :required="registering"
            />
            <StField
              label="운영 시작일"
              type="date"
              min="1000-01-01"
              max="9999-12-31"
              v-model="form.operationStartDate"
              :required="registering"
            />
            <StField
              label="운영 종료일"
              type="date"
              min="1000-01-01"
              max="9999-12-31"
              v-model="form.operationEndDate"
              :required="registering"
            />
            <StField
              label="목표 단가 (원)"
              type="number"
              v-model="form.targetInitialPriceKrw"
              min="1"
              :required="registering"
            />
            <StField
              label="할인율 (%)"
              type="number"
              v-model="form.discountRatePct"
              min="0"
              max="999999.999999"
              step="0.000001"
              :required="registering"
            />
            <StField
              label="REC 가중치"
              type="number"
              v-model="form.recWeight"
              min="0"
              max="999999.999999"
              step="0.000001"
              :required="registering"
            />
          </div>
        </template>
        <p v-if="action === 'edit' && issued">
          발행된 상품은 발전소명, 지역, 설명만 수정할 수 있습니다.
        </p>
        <template v-if="action === 'status'">
          <label class="select"
            >거래 상태<select v-model="status">
              <option value="SUSPENDED">중단</option>
              <option value="ACTIVE">재개</option>
            </select></label
          >
          <StField
            v-model="reason"
            label="변경 사유"
            required
            maxlength="255"
          />
        </template>
        <p
          role="status"
          v-if="requiresValuation && (action === 'edit' || action === 'issue')"
        >
          발행 조건을 저장했습니다. 새 조건으로 DCF 평가를 실행하세요.
        </p>
        <p v-if="error" role="alert">{{ error }}</p>
        <div class="buttons">
          <StButton
            v-if="
              requiresValuation && (action === 'edit' || action === 'issue')
            "
            variant="secondary"
            @click="switchTo('value')"
            >DCF 평가로 이동<ArrowRight :size="16"
          /></StButton>
          <StButton
            type="submit"
            :loading="busy"
            :class="{ danger: action === 'remove' }"
            >{{
              action === "status"
                ? status === "ACTIVE"
                  ? "거래 재개"
                  : "거래 중단"
                : actions[action]
            }}</StButton
          >
          <StButton
            v-if="
              action === 'value' && valuation !== undefined && issued === false
            "
            variant="secondary"
            @click="switchTo('issue')"
            >발행 검토<ArrowRight :size="16"
          /></StButton>
        </div>
      </fieldset>
    </form>
    <aside>
      <section
        v-if="!registering && validId && selectedName"
        aria-label="대표 사진"
      >
        <h2>대표 사진</h2>
        <PhotoEditor
          :key="id"
          :plant-id="id"
          :name="selectedName"
          v-model:busy="busy"
        />
      </section>
      <section aria-live="polite" v-if="latest" class="result">
        <h2><ClipboardCheck :size="20" />최근 처리 결과</h2>
        <strong>#{{ latest.id }} · {{ latest.summary }}</strong>
        <p v-for="fact in latest.facts" :key="fact">{{ fact }}</p>
      </section>
      <section>
        <h2>발행 전 확인 사항</h2>
        <ol>
          <li>발전소 ID와 운영 기간을 확인하세요.</li>
          <li>DCF 평가 결과를 검토하세요.</li>
          <li>최초 발행 후 수량과 단가를 확인하세요.</li>
        </ol>
      </section>
      <section class="notice">
        <h2><ShieldCheck :size="20" />모의투자 안내</h2>
        <p>
          실제 자금이나 자산의 이동은 없습니다. 발행된 상품은 상품 홈에서
          확인하세요.
        </p>
      </section>
    </aside>
  </div>
  <StSheet
    v-model="open"
    :title="actions[action] + ' 확인'"
    :confirm-label="actions[action]"
    :disabled="confirmed !== target"
    :loading="busy"
    @confirm="submit"
  >
    <strong>{{ selectedName }} 발전소 #{{ target }}</strong>
    <p v-if="action === 'issue' && valuation !== undefined">
      최근 평가액 {{ won(valuation) }}
    </p>
    <p>
      {{
        action === "remove"
          ? "삭제 후 복구할 수 없습니다."
          : "발행 후에는 발전소를 삭제할 수 없습니다. 최종 수량과 단가는 발행 시 결정됩니다."
      }}
    </p>
    <StField v-model="confirmed" label="발전소 ID 재입력" inputmode="numeric" />
  </StSheet>
</template>
<style scoped>
.intro,
p,
li {
  color: var(--muted);
  font-size: 14px;
  line-height: 1.65;
}
.intro {
  margin: 8px 0 24px;
}
.tabs {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
  margin-bottom: 20px;
}
.tabs button {
  min-height: 44px;
  padding: 10px 18px;
  border-radius: 10px;
  color: var(--muted);
  font-weight: 700;
  font-size: 15px;
}
.tabs button[aria-pressed="true"] {
  background: var(--brand);
  color: white;
}
.tabs button:hover:not([aria-pressed="true"]) {
  background: var(--tint);
}
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}
form,
section {
  background: white;
  border: 1px solid var(--line);
  border-radius: 16px;
  padding: 24px;
}
fieldset {
  border: none;
  padding: 0;
  margin: 0;
  min-width: 0;
  display: grid;
  gap: 16px;
}
.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
h2 {
  font-size: 18px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.terms {
  border-top: 1px solid var(--line);
  padding-top: 18px;
}
.terms h3 {
  font-size: 16px;
  margin: 0 0 4px;
}
.buttons {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  justify-content: flex-end;
}
.select {
  display: grid;
  padding: 8px 16px 4px;
  min-height: 76px;
  border: 1px solid var(--line);
  border-radius: 8px;
  color: var(--muted);
  font-size: 13px;
}
select {
  border: none;
  background: white;
  font-size: 16px;
  color: var(--ink);
  min-height: 44px;
}
aside {
  display: grid;
  gap: 16px;
}
section h2 {
  margin-bottom: 14px;
  font-size: 16px;
}
ol {
  padding-left: 20px;
  margin: 0;
}
li {
  margin: 8px 0;
}
li::marker {
  color: var(--brand);
  font-weight: 700;
}
.notice {
  background: var(--tint);
  color: var(--brand);
  border: 0;
}
.result {
  box-shadow: var(--shadow);
  border-color: var(--positive);
}
.result strong {
  display: block;
  color: var(--brand);
  font-size: 21px;
  margin-bottom: 8px;
}
[role="alert"] {
  color: var(--danger);
}
.danger {
  background: var(--danger);
  border-color: var(--danger);
}
dialog.st-sheet {
  margin: auto;
  inset: 0;
  border-radius: 20px;
}
.st-sheet p {
  margin: 12px 0;
}
@media (max-width: 1080px) {
  .columns {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 620px) {
  .grid {
    grid-template-columns: 1fr;
  }
  form,
  section {
    padding: 16px;
  }
}
</style>
