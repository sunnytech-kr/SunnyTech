<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { apiBase } from "@/shared/api/client";
import placeholder from "@/shared/assets/plant-placeholder.webp";
const props = defineProps<{
  priority?: boolean;
  thumbnail?: boolean;
  src?: string;
  plantId?: number;
}>();
const source = computed(
  () =>
    props.src ||
    (props.plantId ? `${apiBase}/plants/${props.plantId}/photo` : ""),
);
const failed = ref(false);
watch(source, () => {
  failed.value = false;
});
const photo = computed(() => (failed.value ? "" : source.value));
</script>
<template>
  <span class="plant-photo" :class="{ thumbnail }">
    <img
      :key="source"
      :src="photo || placeholder"
      alt=""
      :loading="priority ? 'eager' : 'lazy'"
      :fetchpriority="priority ? 'high' : 'auto'"
      @error="failed = true"
    />
    <span v-if="!photo && !thumbnail">예시 이미지</span>
  </span>
</template>
<style scoped>
.plant-photo {
  display: block;
  position: relative;
  overflow: hidden;
  background: var(--tint);
  aspect-ratio: 2.36;
  border-radius: 16px;
  margin-bottom: 16px;
}
img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.plant-photo span {
  position: absolute;
  bottom: 8px;
  right: 8px;
  color: white;
  background: #112d33cb;
  font-size: 12px;
  padding: 3px 8px;
  border-radius: 10px;
}
.thumbnail {
  width: 52px;
  height: 52px;
  flex: none;
  border-radius: 12px;
  margin: 0;
}
</style>
