<script setup lang="ts">
import { ShieldCheck, PanelsTopLeft, ArrowUpRight } from "@lucide/vue";
import logo from "@/shared/assets/sunnytech-horizontal.webp";
</script>
<template>
  <div class="admin">
    <aside>
      <RouterLink class="logo" to="/"
        ><img :src="logo" width="165" height="34" alt="SunnyTech 상품 홈"
      /></RouterLink>
      <nav aria-label="관리자 메뉴">
        <small>ADMIN CONSOLE</small>
        <RouterLink to="/admin"
          ><PanelsTopLeft :size="19" />조각 발행 관리</RouterLink
        >
        <RouterLink to="/">상품 홈 <ArrowUpRight :size="17" /></RouterLink>
      </nav>
      <footer><ShieldCheck :size="19" />관리자 전용 작업 공간</footer>
    </aside>
    <div class="workspace">
      <header>
        <span>자산 운영　/　조각 발행 관리</span
        ><strong>모의투자 환경</strong>발행 관리자
      </header>
      <main><RouterView /></main>
    </div>
  </div>
</template>
<style scoped>
.admin {
  display: grid;
  grid-template-columns: 224px minmax(0, 1fr);
  min-height: 100dvh;
  background: var(--canvas);
}
aside {
  background: white;
  display: flex;
  flex-direction: column;
  color: var(--muted);
}
.logo,
header {
  background: white;
  display: flex;
  align-items: center;
  height: 64px;
  padding-inline: 24px;
  border-bottom: 1px solid var(--line);
}
header {
  gap: 16px;
  color: var(--muted);
  font-size: 14px;
}
header span {
  margin-right: auto;
}
header strong {
  font-size: 12px;
  background: var(--tint);
  color: var(--brand);
  padding: 6px 12px;
  border-radius: 14px;
}
nav {
  padding: 20px 16px;
  display: grid;
  gap: 8px;
}
small,
footer {
  opacity: 0.75;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.04em;
}
nav a,
footer {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  font-size: 15px;
  font-weight: 700;
}
nav a.router-link-exact-active,
nav a:hover {
  background: var(--tint);
  color: var(--brand);
  border-radius: 8px;
}
footer {
  margin-top: auto;
  padding: 24px;
  font-size: 13px;
}
main {
  max-width: 1280px;
  margin: auto;
  padding: 32px;
}
@media (max-width: 850px) {
  .admin {
    display: block;
  }
  aside {
    flex-direction: row;
    align-items: center;
    flex-wrap: wrap;
  }
  nav {
    display: flex;
    padding: 0 8px;
  }
  footer,
  small,
  header {
    display: none;
  }
  main {
    padding: 16px;
  }
}
</style>
