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

const pages = {
  plant: () => import("@/pages/PlantPage.vue"),
  analysis: () => import("@/pages/PlantPage.vue"),
  generation: () => import("@/pages/PlantPage.vue"),
  simulation: () => import("@/pages/SimulationPage.vue"),
  trade: () => import("@/pages/TradePage.vue"),
  portfolio: () => import("@/pages/PortfolioPage.vue"),
  dividends: () => import("@/pages/DividendPage.vue"),
  dividend: () => import("@/pages/DividendPage.vue"),
  account: () => import("@/pages/AccountPage.vue"),
  login: () => import("@/pages/AuthPage.vue"),
  signup: () => import("@/pages/AuthPage.vue"),
  forbidden: () => import("@/pages/SectionPage.vue"),
  unavailable: () => import("@/pages/SectionPage.vue"),
  "not-found": () => import("@/pages/SectionPage.vue"),
};

function section(
  path: string,
  name: keyof typeof pages,
  title: string,
  tab?: Tab,
  access?: Access,
): RouteRecordRaw {
  return {
    path,
    name,
    component: pages[name],
    meta: { title, tab, access },
  };
}

const plant = "plants/:plantId([1-9]\\d*)";

export function createAppRouter(
  pinia: Pinia,
  history: RouterHistory = createWebHistory(),
) {
  let stopRestore: (() => void) | undefined;
  const router = createRouter({
    history,
    scrollBehavior(to, from, saved) {
      stopRestore?.();
      // Filtering the same catalog should keep the controls in place.
      if (
        !saved &&
        from.name === "home" &&
        to.name === "home" &&
        (to.query.page === from.query.page ||
          ["keyword", "region", "sort", "ai"].some(
            (key) => to.query[key] !== from.query[key],
          ))
      )
        return false;
      if (
        !saved ||
        !saved.top ||
        !["home", "dividends", "portfolio"].includes(String(to.name))
      )
        return saved ?? { top: 0 };
      // Wait for the API-backed list to grow before restoring browser history.
      const position = saved;
      return new Promise<typeof position | false>((resolve) => {
        function finish(restore: boolean) {
          observer.disconnect();
          clearTimeout(timer);
          window.removeEventListener("wheel", cancel);
          window.removeEventListener("touchstart", cancel);
          stopRestore = undefined;
          resolve(restore ? position : false);
        }
        const cancel = () => finish(false);
        const observer = new ResizeObserver(() => {
          if (
            document.documentElement.scrollHeight >=
            window.innerHeight + position.top
          )
            finish(true);
        });
        const timer = setTimeout(cancel, 8500);
        stopRestore = cancel;
        window.addEventListener("wheel", cancel);
        window.addEventListener("touchstart", cancel);
        observer.observe(document.body);
      });
    },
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
          section(
            plant + "/trade",
            "trade",
            "모의 주문",
            "portfolio",
            "member",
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
