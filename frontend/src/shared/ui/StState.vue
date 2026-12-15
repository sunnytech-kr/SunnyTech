<script setup lang="ts">
import { CircleAlert, Inbox, LoaderCircle } from "@lucide/vue";
import StButton from "./StButton.vue";
defineProps<{
  status: "loading" | "empty" | "error";
  title?: string;
  description?: string;
}>();
defineEmits<{ retry: [] }>();
const states = {
  loading: { icon: LoaderCircle, label: "불러오는 중이에요" },
  empty: { icon: Inbox, label: "표시할 내역이 없어요" },
  error: { icon: CircleAlert, label: "정보를 불러오지 못했어요" },
};
</script>
<template>
  <div class="state">
    <div :role="status === 'error' ? 'alert' : 'status'">
      <component
        :is="states[status].icon"
        :class="status"
        aria-hidden="true"
        :size="28"
      />
      <h2>{{ title || states[status].label }}</h2>
      <p v-if="description">{{ description }}</p>
    </div>
    <slot
      ><StButton
        v-if="status === 'error'"
        variant="secondary"
        @click="$emit('retry')"
        >다시 시도</StButton
      ></slot
    >
  </div>
</template>
<style scoped>
.state {
  display: grid;
  justify-items: center;
  text-align: center;
  padding: var(--space-6) var(--space-4);
  gap: var(--space-4);
  color: var(--brand);
}
h2 {
  margin-top: var(--space-3);
  font-size: 19px;
  color: var(--ink);
}
p {
  margin-top: var(--space-2);
  font-size: 15px;
  color: var(--muted);
}
.error {
  color: var(--danger);
}
@media (prefers-reduced-motion: no-preference) {
  .loading {
    animation: spin 1s linear infinite;
  }
}
@keyframes spin {
  to {
    transform: rotate(1turn);
  }
}
</style>
