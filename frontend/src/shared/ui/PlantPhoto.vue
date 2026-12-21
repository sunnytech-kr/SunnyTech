<script setup lang="ts">
import placeholder from "@/shared/assets/plant-placeholder.jpg";
defineProps<{ thumbnail?: boolean; src?: string }>();
</script>
<template>
  <span class="plant-photo" :class="{ thumbnail }">
    <img :src="src || placeholder" alt="" loading="lazy" />
    <span v-if="!src && !thumbnail">예시 이미지</span>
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
