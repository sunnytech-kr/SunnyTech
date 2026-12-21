<script setup lang="ts">
import { ref } from "vue";
import { Download } from "@lucide/vue";
import { installed, installPrompt } from "@/app/install";
import symbol from "@/shared/assets/sunnytech-symbol.png";
const showHelp = ref(false);
const busy = ref(false);
const ios =
  /iPad|iPhone|iPod/.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
async function install() {
  const prompt = installPrompt.value;
  if (!prompt) {
    showHelp.value = !showHelp.value;
    return;
  }
  busy.value = true;
  try {
    await prompt.prompt();
    const choice = await prompt.userChoice;
    if (choice.outcome === "accepted") installed.value = true;
  } catch {
    showHelp.value = true;
  } finally {
    if (installPrompt.value === prompt) installPrompt.value = undefined;
    busy.value = false;
  }
}
</script>
<template>
  <div v-if="!installed" class="install">
    <button
      type="button"
      :disabled="busy"
      :aria-expanded="installPrompt ? undefined : showHelp"
      @click="install"
    >
      <img :src="symbol" alt="" width="34" height="36" />
      <span
        >SunnyTech 앱 설치<small>{{
          installPrompt ? "이 기기에 설치하기" : "홈 화면에 추가하는 방법"
        }}</small></span
      >
      <Download :size="20" aria-hidden="true" />
    </button>
    <p v-if="showHelp" role="status">
      <template v-if="ios"
        >Safari에서 공유 버튼을 누르고 ‘홈 화면에 추가’를 선택하세요. ‘웹 앱으로
        열기’가 보이면 켠 뒤 ‘추가’를 누르세요.</template
      >
      <template v-else
        >브라우저 메뉴에서 ‘앱 설치’ 또는 ‘홈 화면에 추가’를 선택하세요. 메뉴가
        없다면 Chrome이나 Edge에서 서비스 주소를 열어 보세요.</template
      >
    </p>
  </div>
</template>
<style scoped>
.install {
  background: white;
  border-radius: var(--radius-lg);
  padding: 16px;
}
button {
  display: flex;
  align-items: center;
  gap: 14px;
  min-height: 52px;
  width: 100%;
  font-weight: 700;
  text-align: left;
}
span {
  flex: 1;
}
small,
p {
  display: block;
  font-weight: 400;
  font-size: 14px;
  color: var(--muted);
  margin-top: 4px;
}
svg {
  color: var(--brand);
}
p {
  margin-top: 12px;
  line-height: 1.65;
}
</style>
