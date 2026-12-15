<script setup lang="ts">
defineProps<{ label: string; value?: string | number | null }>();
</script>
<template>
  <div class="detail-row">
    <span>{{ label }}</span>
    <strong
      ><slot>{{ value ?? "—" }}</slot></strong
    >
  </div>
</template>
<style scoped>
.detail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-height: 44px;
  font-size: 15px;
  color: var(--muted);
}
strong {
  color: var(--ink);
  text-align: right;
  font-variant-numeric: tabular-nums;
}
</style>
