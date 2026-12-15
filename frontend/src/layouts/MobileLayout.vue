<script setup lang="ts">
import {
  LayoutGrid,
  Layers,
  CalendarDays,
  UserRound,
  ChevronLeft,
} from "@lucide/vue";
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
function back() {
  if (window.history.state?.back) router.back();
  else router.replace(tabs.find((t) => t.key === route.meta.tab)?.to ?? "/");
}
</script>
<template>
  <div class="mobile">
    <header class="bar">
      <RouterLink
        v-if="tabs.some((t) => t.to === route.path)"
        to="/"
        aria-label="SunnyTech 상품 홈"
        ><img :src="logo" alt="SunnyTech" width="164" height="40"
      /></RouterLink>
      <button v-else type="button" @click="back">
        <ChevronLeft :size="22" /> {{ route.meta.title }}
      </button>
      <span>모의투자</span>
    </header>
    <main><RouterView :key="route.path" /></main>
    <nav aria-label="주요 메뉴">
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
