<script setup lang="ts">
import { computed } from "vue";
import { won, returnRate } from "@/shared/format";
const props = defineProps<{ value: number | null; rate?: boolean }>();
const display = computed(() => {
  const format = props.rate ? returnRate : won;
  const text = format(props.value);
  const zero = format(0);
  if (text === zero || text === "-" + zero) return { text: zero };
  if (props.value == null || !Number.isFinite(props.value)) return { text };
  return props.value > 0
    ? { text: "+" + text, tone: "gain" }
    : { text, tone: "loss" };
});
</script>
<template>
  <span class="pnl" :class="display.tone">{{ display.text }}</span>
</template>
<style scoped>
.pnl {
  color: inherit;
  overflow-wrap: anywhere;
}
.pnl.gain {
  color: #bd2530;
}
.pnl.loss {
  color: #1656bd;
}
</style>
