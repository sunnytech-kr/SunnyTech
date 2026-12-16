<script setup lang="ts">
import {
  LayoutGrid,
  Layers,
  CalendarDays,
  UserRound,
  ChevronLeft,
} from "@lucide/vue";
import { computed } from "vue";
import { useRoute, useRouter } from "vue-router";
import logo from "@/shared/assets/sunnytech.png";
const route = useRoute();
const router = useRouter();
const tabs = [
  { key: "products", text: "상품", to: "/", icon: LayoutGrid },
  { key: "portfolio", text: "내 조각", to: "/portfolio", icon: Layers },
  { key: "dividends", text: "배당", to: "/dividends", icon: CalendarDays },
  { key: "account", text: "계정", to: "/account", icon: UserRound },
];
const branded = computed(
  () =>
    tabs.some((t) => t.to === route.path) ||
    route.name === "login" ||
    route.name === "signup",
);
function back() {
  if (window.history.state?.back) router.back();
  else router.replace(tabs.find((t) => t.key === route.meta.tab)?.to ?? "/");
}
</script>
<template>
  <div class="mobile">
    <header class="bar" :class="{ detail: !branded }">
      <RouterLink v-if="branded" to="/" aria-label="SunnyTech 상품 홈"
        ><img :src="logo" alt="SunnyTech" width="164" height="40"
      /></RouterLink>
      <template v-else>
        <button type="button" aria-label="뒤로 가기" @click="back">
          <ChevronLeft :size="22" />
        </button>
        <strong>{{ route.meta.title }}</strong>
        <RouterLink
          class="close"
          :to="tabs.find((t) => t.key === route.meta.tab)?.to ?? '/'"
          replace
          >닫기</RouterLink
        >
      </template>
      <span v-if="branded">모의투자</span>
    </header>
    <main><RouterView :key="route.path" /></main>
    <nav v-if="route.name !== 'trade'" aria-label="주요 메뉴">
      <RouterLink
        v-for="tab in tabs"
        :key="tab.key"
        :to="tab.to"
        custom
        v-slot="{ href, navigate }"
      >
        <a
          :href="href"
          :aria-current="route.meta.tab === tab.key ? 'page' : undefined"
          @click="navigate"
        >
          <component
            :is="tab.icon"
            :size="21"
            :stroke-width="route.meta.tab === tab.key ? 2.3 : 1.65"
          />{{ tab.text }}
        </a>
      </RouterLink>
    </nav>
  </div>
</template>
<style scoped>
.mobile {
  max-width: 480px;
  margin: auto;
  min-height: 100dvh;
  background: var(--canvas);
  display: flex;
  flex-direction: column;
  box-shadow: 0 0 44px #183b3510;
}
main {
  flex: 1;
}
.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  min-height: calc(64px + env(safe-area-inset-top, 0px));
  padding: calc(9px + env(safe-area-inset-top, 0px)) var(--gutter) 9px;
  background: white;
  border-bottom: 1px solid var(--line);
}
.bar button,
.bar a {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  color: var(--brand);
}
.bar span {
  color: white;
  background: var(--brand);
  border-radius: 24px;
  padding: 5px 20px;
  font-size: 13px;
  font-weight: 700;
  white-space: nowrap;
}
.bar img {
  max-width: 42vw;
  height: auto;
}
.detail {
  padding-inline: var(--space-4);
}
.detail button,
.close {
  flex: none;
  width: 44px;
  border-radius: var(--radius-md);
  background: var(--canvas);
  font-size: 13px;
  font-weight: 600;
}
.detail strong {
  text-align: center;
  font-size: 17px;
}
nav {
  display: flex;
  background: white;
  border-top: 1px solid var(--line);
  position: sticky;
  bottom: 0;
  z-index: 2;
  padding: 5px 12px calc(7px + env(safe-area-inset-bottom, 0px));
  min-height: var(--tab-height);
}
nav a {
  flex: 1;
  display: grid;
  justify-items: center;
  align-content: center;
  gap: var(--space-1);
  color: var(--muted);
  min-height: 56px;
  font-size: 13px;
}
nav [aria-current] {
  color: var(--brand);
  font-weight: 700;
}
nav a:active {
  background: var(--tint);
  border-radius: var(--radius-md);
}
</style>
