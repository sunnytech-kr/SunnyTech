<script setup lang="ts">
import { LoaderCircle } from "@lucide/vue";
withDefaults(
  defineProps<{
    variant?: "primary" | "secondary";
    type?: "submit" | "reset" | "button";
    disabled?: boolean;
    loading?: boolean;
  }>(),
  { variant: "primary", type: "button" },
);
</script>
<template>
  <button
    :class="variant"
    :type="type"
    :disabled="disabled || loading"
    :aria-busy="loading"
  >
    <LoaderCircle
      v-if="loading"
      class="spinner"
      :size="19"
      aria-hidden="true"
    />
    <slot />
  </button>
</template>
<style scoped>
button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  min-height: 52px;
  padding: var(--space-3) var(--space-4);
  font-size: 15px;
  font-weight: 700;
  border-radius: var(--radius-md);
  border: 1px solid var(--brand);
  background: var(--brand);
  color: var(--surface);
}
.secondary {
  color: var(--brand);
  background: var(--surface);
}
button:disabled {
  opacity: 0.56;
  cursor: not-allowed;
}
button[aria-busy="true"] {
  cursor: progress;
}
button:active:enabled {
  filter: brightness(0.91);
}
@media (prefers-reduced-motion: no-preference) {
  .spinner {
    animation: spin 0.9s linear infinite;
  }
}
@keyframes spin {
  to {
    transform: rotate(1turn);
  }
}
</style>
