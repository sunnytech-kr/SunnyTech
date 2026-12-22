<script setup lang="ts">
import { onBeforeUnmount, ref } from "vue";
import { api, ApiError } from "@/shared/api/client";
import PlantPhoto from "@/shared/ui/PlantPhoto.vue";
import StButton from "@/shared/ui/StButton.vue";

const props = defineProps<{ plantId: number; name: string }>();
const busy = defineModel<boolean>("busy", { required: true });
const chooser = ref<HTMLInputElement>();
const file = ref<File>();
const preview = ref("");
const ready = ref(false);
const uploading = ref(false);
const error = ref("");
const saved = ref(false);
const revision = ref(0);
const sizeError = "5MB 이하의 사진을 선택해 주세요.";

function reset() {
  if (preview.value) URL.revokeObjectURL(preview.value);
  preview.value = "";
  ready.value = false;
  file.value = undefined;
  error.value = "";
  saved.value = false;
}
onBeforeUnmount(reset);

function choose() {
  const input = chooser.value;
  const next = input?.files?.[0];
  if (!input || !next) return;
  input.value = "";
  reset();
  if (!["image/jpeg", "image/png"].includes(next.type) || !next.size) {
    error.value = "JPG 또는 PNG 사진을 선택해 주세요.";
  } else if (next.size > 5 * 1024 * 1024) {
    error.value = sizeError;
  } else {
    preview.value = URL.createObjectURL(next);
    file.value = next;
  }
}

function validateDimensions(event: Event) {
  const image = event.currentTarget as HTMLImageElement;
  if (image.naturalWidth * image.naturalHeight > 16_000_000) {
    reset();
    error.value = "1,600만 화소 이하로 줄인 사진을 선택해 주세요.";
    return;
  }
  ready.value = true;
}

function invalidImage() {
  reset();
  error.value = "사진을 읽을 수 없습니다. 다른 파일을 선택해 주세요.";
}

async function save() {
  if (!ready.value || !file.value || busy.value) return;
  busy.value = uploading.value = true;
  error.value = "";
  try {
    await api(`/admin/plants/${props.plantId}/photo`, {
      method: "POST",
      body: file.value,
    });
    reset();
    revision.value++;
    saved.value = true;
  } catch (e) {
    const status = e instanceof ApiError ? e.status : undefined;
    if (status === 413) error.value = sizeError;
    else if (status === 400 || status === 415) invalidImage();
    else if (status === 401 || status === 403)
      error.value = "관리자 계정으로 다시 로그인해 주세요.";
    else if (status === 404)
      error.value = "목록을 새로고침한 뒤 발전소를 다시 선택해 주세요.";
    else if (
      e instanceof ApiError &&
      status === 503 &&
      e.code === "PHOTO_STORAGE_UNAVAILABLE"
    )
      error.value =
        "지금은 사진을 저장할 수 없습니다. 잠시 후 다시 시도해 주세요.";
    else error.value = "저장 결과를 확인할 수 없습니다. 다시 시도해 주세요.";
  } finally {
    busy.value = uploading.value = false;
  }
}
</script>
<template>
  <div class="editor">
    <strong>{{ name }} · #{{ plantId }}</strong>
    <img
      v-if="preview"
      :key="preview"
      :src="preview"
      alt="새 대표 사진 미리보기"
      @error="invalidImage"
      @load="validateDimensions"
    />
    <PlantPhoto v-else :key="revision" :plant-id="plantId" />
    <span>JPG, PNG · 최대 5MB · 1,600만 화소 이하</span>
    <input
      ref="chooser"
      hidden
      type="file"
      accept="image/jpeg,image/png"
      aria-label="대표 사진 파일"
      :disabled="busy"
      @change="choose"
    />
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="saved" role="status">대표 사진을 저장했습니다.</p>
    <StButton
      v-if="!file"
      variant="secondary"
      :disabled="busy"
      @click="chooser?.click()"
      >사진 선택</StButton
    >
    <div v-else class="actions">
      <StButton variant="secondary" :disabled="busy" @click="reset"
        >취소</StButton
      >
      <StButton :loading="uploading" :disabled="busy || !ready" @click="save"
        >사진 저장</StButton
      >
    </div>
  </div>
</template>
<style scoped>
.editor {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
  font-size: 14px;
  overflow-wrap: anywhere;
}
img {
  width: 100%;
  aspect-ratio: 2.36;
  object-fit: cover;
  border-radius: 16px;
}
.plant-photo {
  margin-bottom: 0;
}
.actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.actions button {
  padding-inline: 4px;
}
span {
  color: var(--muted);
}
[role="alert"] {
  color: var(--danger);
}
[role="status"] {
  color: var(--positive);
}
</style>
