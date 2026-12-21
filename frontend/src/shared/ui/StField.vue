<script setup lang="ts">
import { useId } from "vue";
defineOptions({ inheritAttrs: false });
defineProps<{ id?: string; label: string; hint?: string; error?: string }>();
const model = defineModel<string>({ required: true });
const fieldId = useId();
const helpId = useId();
</script>
<template>
  <div class="field">
    <label :for="id ?? fieldId" :class="{ invalid: !!error }">
      <span>{{ label }}</span>
      <input
        v-bind="$attrs"
        :id="id ?? fieldId"
        v-model="model"
        :aria-invalid="!!error"
        :aria-describedby="error || hint ? helpId : undefined"
      />
    </label>
    <p v-if="error || hint" :id="helpId" :role="error ? 'alert' : undefined">
      {{ error || hint }}
    </p>
  </div>
</template>
<style scoped>
.field {
  font-size: 13px;
  color: var(--muted);
}
label {
  display: grid;
  gap: 8px;
  font-weight: 600;
}
input {
  padding-inline: 16px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  min-height: 56px;
}
input:focus {
  outline: 2px solid var(--brand);
  outline-offset: 1px;
}
input {
  font: inherit;
  font-size: 16px;
  color: var(--ink);
  font-weight: 400;
  min-width: 0;

  width: 100%;
}
input:disabled {
  color: var(--muted);
}
.invalid input {
  border-color: var(--danger);
}
p {
  margin-top: var(--space-1);
}
[role="alert"] {
  color: var(--danger);
}
</style>
