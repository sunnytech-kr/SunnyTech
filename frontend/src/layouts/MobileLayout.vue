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
import { useSessionStore } from "@/features/auth/session";
import logo from "@/shared/assets/sunnytech-horizontal.webp";
const route = useRoute();
const router = useRouter();
const session = useSessionStore();
// Only the summary and expanded analysis share a page lifetime.
const pageKey = computed(() =>
  route.name === "plant" || route.name === "analysis"
    ? `plant:${route.params.plantId}`
    : route.path,
);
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
  <div
    class="mobile"
    :class="{ wide: route.name === 'home' || route.name === 'portfolio' }"
  >
    <header class="bar" :class="{ detail: !branded }">
      <RouterLink v-if="branded" to="/" aria-label="SunnyTech 상품 홈"
        ><img :src="logo" alt="SunnyTech" width="165" height="34"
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
      <RouterLink
        v-if="route.name === 'home'"
        class="account-link"
        :to="session.member ? '/account' : '/login'"
        >{{ session.member ? "마이" : "로그인" }}</RouterLink
      ><span v-else-if="branded">모의투자</span>
    </header>
    <main><RouterView :key="pageKey" /></main>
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
  min-height: calc(52px + env(safe-area-inset-top, 0px));
  padding: calc(4px + env(safe-area-inset-top, 0px)) var(--gutter) 4px;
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
.bar .account-link {
  font-weight: 700;
  font-size: 15px;
  padding-inline: 16px;
  border-radius: 12px;
  background: var(--tint);
}
.bar span {
  color: var(--brand);
  background: var(--tint);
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
  min-height: calc(44px + env(safe-area-inset-top, 0px));
  padding-block: env(safe-area-inset-top, 0px) 0;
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
  padding: 0 0 calc(0px + env(safe-area-inset-bottom, 0px));
  min-height: var(--tab-height);
}
nav a {
  flex: 1;
  display: grid;
  justify-items: center;
  align-content: center;
  gap: var(--space-1);
  color: var(--muted);
  min-height: 65px;
  position: relative;
  font-size: 13px;
}
nav [aria-current] {
  color: var(--brand);
  font-weight: 700;
}
nav [aria-current]::before {
  content: "";
  position: absolute;
  top: 0;
  width: 42px;
  height: 3px;
  background: currentColor;
  border-radius: 2px;
}
nav a:active {
  background: var(--tint);
  border-radius: var(--radius-md);
}
@media (min-width: 768px) {
  .mobile.wide {
    max-width: 960px;
  }
}
@media (min-width: 1024px) {
  .mobile.wide {
    max-width: 1200px;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto 1fr;
  }
  .wide .bar,
  .wide nav {
    grid-area: 1 / 1;
  }
  .wide nav {
    position: static;
    justify-self: center;
    width: 50%;
    background: transparent;
    border: none;
    padding: env(safe-area-inset-top, 0px) 0 0;
  }
  .wide nav a {
    display: flex;
    justify-content: center;
    align-items: center;
    gap: 8px;
    font-size: 16px;
  }
  .wide nav [aria-current]::before {
    top: auto;
    bottom: 0;
  }
}
</style>
