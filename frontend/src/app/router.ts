import { ApiError } from "@/shared/api/client";
import type { Pinia } from "pinia";
import {
  createRouter,
  createWebHistory,
  type RouterHistory,
  type RouteRecordRaw,
} from "vue-router";
import { useSessionStore } from "@/features/auth/session";

type Tab = "products" | "portfolio" | "dividends" | "account";
type Access = "member" | "admin";
declare module "vue-router" {
  interface RouteMeta {
    title?: string;
    tab?: Tab;
    access?: Access;
  }
}

function section(
  path: string,
  name: string,
  title: string,
  tab?: Tab,
  access?: Access,
): RouteRecordRaw {
  return {
    path,
    name,
    component: () => import("@/pages/SectionPage.vue"),
    meta: { title, tab, access },
  };
}

const plant = "plants/:plantId([1-9]\\d*)";

export function createAppRouter(
  pinia: Pinia,
  history: RouterHistory = createWebHistory(),
) {
  const router = createRouter({
    history,
    scrollBehavior: (_to, _from, saved) => saved ?? { top: 0 },
    routes: [
      {
        path: "/",
        component: () => import("@/layouts/MobileLayout.vue"),
        children: [
          {
            path: "",
            name: "home",
            component: () => import("@/pages/HomePage.vue"),
            meta: { title: "상품", tab: "products" },
          },
          section(plant, "plant", "발전소 상세", "products"),
          section(plant + "/analysis", "analysis", "AI 분석", "products"),
          section(
            plant + "/simulation",
            "simulation",
            "투자 수익 시뮬레이션",
            "products",
          ),
          section(
            plant + "/generation",
            "generation",
            "시간별 실적",
            "products",
          ),
          section("portfolio", "portfolio", "내 조각", "portfolio", "member"),
          section("dividends", "dividends", "배당", "dividends", "member"),
          section(
            "dividends/:dividendId([1-9]\\d*)",
            "dividend",
            "배당 명세",
            "dividends",
            "member",
          ),
          section("account", "account", "계정", "account"),
          section("login", "login", "로그인", "account"),
          section("signup", "signup", "회원가입", "account"),
          section("forbidden", "forbidden", "접근 권한이 없습니다"),
          section("unavailable", "unavailable", "접속을 확인해 주세요"),
          section(":pathMatch(.*)*", "not-found", "페이지를 찾을 수 없습니다"),
        ],
      },
      {
        path: "/admin",
        component: () => import("@/layouts/AdminLayout.vue"),
        meta: { access: "admin" },
        children: [
          {
            path: "",
            name: "admin",
            component: () => import("@/pages/AdminPage.vue"),
            meta: { title: "조각 발행 관리" },
          },
        ],
      },
    ],
  });

  router.beforeEach(async (to) => {
    if (!to.meta.access) return;
    const query = { redirect: to.fullPath };
    try {
      const member = await useSessionStore(pinia).refresh();
      if (!member) return { name: "login", query };
      if (to.meta.access === "admin" && member.role !== "ADMIN")
        return { name: "forbidden" };
    } catch (error) {
      if (error instanceof Error && error.name === "AbortError") return false;
      if (error instanceof ApiError && error.kind === "forbidden")
        return { name: "forbidden" };
      return { name: "unavailable", query };
    }
  });

  router.afterEach((to, _from, failure) => {
    if (!failure && typeof document !== "undefined")
      document.title = (to.meta.title ?? "모의투자") + " · SunnyTech";
  });
  return router;
}
