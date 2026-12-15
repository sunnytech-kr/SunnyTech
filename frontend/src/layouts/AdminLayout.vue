<script setup lang="ts">
import logo from "@/shared/assets/sunnytech.png";
</script>
<template>
  <div class="admin">
    <aside>
      <RouterLink to="/"
        ><img :src="logo" width="164" height="40" alt="SunnyTech 상품 홈"
      /></RouterLink>
      <p>관리자</p>
      <nav aria-label="관리자 메뉴">
        <RouterLink to="/admin">조각 발행 관리</RouterLink>
      </nav>
    </aside>
    <main><RouterView /></main>
  </div>
</template>

<style scoped>
.admin {
  display: flex;
  gap: var(--space-2);
}
.admin {
  align-items: stretch;
  justify-content: start;
  min-height: 100dvh;
  background: var(--canvas);
}
.admin aside,
.admin main {
  padding: 32px;
}
.admin aside {
  background: white;
  color: var(--brand);
}
.admin aside p {
  margin: 28px 0 12px;
}
.admin nav a {
  display: block;
  padding: 14px;
  background: var(--tint);
  border-radius: 12px;
  font-weight: 700;
}
@media (max-width: 640px) {
  .admin {
    flex-direction: column;
  }
}
</style>
