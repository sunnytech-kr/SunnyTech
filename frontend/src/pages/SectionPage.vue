<script setup lang="ts">
import { useRoute } from "vue-router";
import { useSessionStore } from "@/features/auth/session";
import { onMounted, ref } from "vue";
const route = useRoute();
const checking = ref(route.name === "account");
const failed = ref(false);
onMounted(async () => {
  if (!checking.value) return;
  try {
    await session.refresh();
  } catch {
    failed.value = true;
  } finally {
    checking.value = false;
  }
});

const session = useSessionStore();
const target = route.query.redirect;
const retry =
  typeof target === "string" &&
  /^\/(portfolio|dividends(\/\d+)?|admin)([?#].*)?$/.test(target)
    ? target
    : "/";
</script>
<template>
  <section class="products">
    <h1>{{ route.meta.title }}</h1>
    <div class="card">
      <template v-if="route.name === 'unavailable'">
        <p>회원 정보를 불러오지 못했어요.</p>
        <RouterLink :to="retry" replace>다시 시도</RouterLink>
      </template>
      <template v-else-if="!route.meta.tab"
        ><RouterLink to="/">상품으로 돌아가기</RouterLink></template
      >
      <template v-else-if="route.name === 'account'">
        <p v-if="checking">회원 정보 확인 중</p>
        <p v-else-if="failed">회원 정보를 불러오지 못했어요.</p>
        <p v-else-if="session.member">{{ session.member.email }}</p>
        <template v-else
          ><RouterLink to="/login">로그인</RouterLink
          ><RouterLink to="/signup">회원가입</RouterLink></template
        >
      </template>
      <template v-else-if="route.name === 'plant'">
        <p>발전소 {{ route.params.plantId }} · 상세 메뉴</p>
        <RouterLink
          v-for="name in ['analysis', 'generation', 'simulation']"
          :key="name"
          :to="{ name, params: route.params }"
          >{{
            $router.resolve({ name, params: route.params }).meta.title
          }}</RouterLink
        >
      </template>
      <template v-else>
        <p>{{ route.meta.title }} 화면을 준비하고 있어요.</p>
        <RouterLink v-if="route.name === 'login'" to="/signup"
          >회원가입</RouterLink
        >
        <RouterLink v-if="route.name === 'signup'" to="/login"
          >로그인</RouterLink
        >
        <RouterLink to="/">상품 둘러보기</RouterLink>
      </template>
    </div>
  </section>
</template>
