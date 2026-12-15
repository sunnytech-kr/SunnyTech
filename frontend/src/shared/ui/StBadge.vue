<script setup lang="ts">
withDefaults(defineProps<{ tone?: "positive" | "warning" | "neutral" }>(), {
  tone: "neutral",
});
</script>
<template>
  <span :class="tone"><slot /></span>
</template>
<style scoped>
span {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: var(--space-1) var(--space-4);
  min-height: 28px;
  border-radius: var(--radius-md);
  background: var(--canvas);
  color: var(--muted);
  font-weight: 700;
  font-size: 12px;
}
.positive {
  background: var(--tint);
  color: var(--brand);
}
.warning {
  background: var(--warning-bg, #fbf4e9);
  color: var(--warning, #885c25);
}
</style>
