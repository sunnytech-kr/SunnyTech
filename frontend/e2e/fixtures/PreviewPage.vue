<script setup lang="ts">
import { ref } from "vue";
import StButton from "@/shared/ui/StButton.vue";
import StField from "@/shared/ui/StField.vue";
import StRow from "@/shared/ui/StRow.vue";
import StSheet from "@/shared/ui/StSheet.vue";
import StState from "@/shared/ui/StState.vue";
const open = ref(false),
  amount = ref(""),
  done = ref(false);
</script>
<template>
  <main>
    <h1>조각 매수 예시</h1>
    <StField
      v-model="amount"
      label="수량"
      inputmode="numeric"
      :error="amount === '0' ? '1조각 이상 입력해 주세요.' : ''"
    />
    <StRow label="기준가" value="10,000원" />
    <StButton :disabled="!amount || amount === '0'" @click="open = true"
      >거래 확인</StButton
    >
    <StSheet
      v-model="open"
      title="거래 확인"
      @confirm="
        done = true;
        open = false;
      "
    >
      <StRow label="매수 수량" :value="amount + '조각'" />
    </StSheet>
    <StState v-if="done" status="empty" title="확인 완료" />
  </main>
</template>
<style scoped>
main {
  display: grid;
  gap: 16px;
  padding: 24px;
  background: white;
}
</style>
