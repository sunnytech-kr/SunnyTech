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
