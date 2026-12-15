<script setup lang="ts">
import { useId, useTemplateRef, watchEffect } from "vue";
import StButton from "./StButton.vue";
const open = defineModel<boolean>({ required: true });
const props = withDefaults(
  defineProps<{
    title: string;
    confirmLabel?: string;
    cancelLabel?: string;
    disabled?: boolean;
    loading?: boolean;
  }>(),
  { confirmLabel: "확인", cancelLabel: "취소" },
);
const emit = defineEmits<{ confirm: []; cancel: [] }>();
const dialog = useTemplateRef<HTMLDialogElement>("dialog");
const titleId = useId();
watchEffect(
  () => {
    const sheet = dialog.value;
    if (!sheet) return;
    if (open.value && !sheet.open) sheet.showModal();
    else if (!open.value && sheet.open) sheet.close();
  },
  { flush: "post" },
);
function cancel() {
  if (props.loading) return;
  open.value = false;
  emit("cancel");
}
</script>
<template>
  <dialog
    class="st-sheet"
    ref="dialog"
    :aria-labelledby="titleId"
    @cancel.prevent="cancel"
  >
    <h2 :id="titleId">{{ title }}</h2>
    <slot />
    <div class="actions">
      <StButton
        autofocus
        variant="secondary"
        :disabled="loading"
        @click="cancel"
        >{{ cancelLabel }}</StButton
      >
      <StButton
        :loading="loading"
        :disabled="disabled"
        @click="emit('confirm')"
        >{{ confirmLabel }}</StButton
      >
    </div>
  </dialog>
</template>
<style scoped>
:global(html:has(.st-sheet[open])) {
  overflow: hidden;
}
dialog {
  position: fixed;
  inset: auto 0 0;
  margin: 0 auto;
  width: min(100%, 480px);
  max-width: none;
  max-height: 90dvh;
  background: var(--surface);
  border: 0;
  border-radius: var(--radius-lg) var(--radius-lg) 0 0;
  padding: var(--space-5) var(--space-5)
    calc(var(--space-5) + env(safe-area-inset-bottom));
  color: var(--ink);
  overscroll-behavior: contain;
}
dialog::backdrop {
  background: rgb(13 15 23 / 48%);
}
h2 {
  font-size: 19px;
  margin-bottom: var(--space-4);
}
.actions {
  display: grid;
  grid-template-columns: 1fr 2fr;
  gap: var(--space-2);
  margin-top: var(--space-5);
}
</style>
