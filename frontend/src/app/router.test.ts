import { createPinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryHistory } from "vue-router";
import { createAppRouter } from "./router";
import { useSessionStore } from "@/features/auth/session";

function setup() {
  const pinia = createPinia();
  const router = createAppRouter(pinia, createMemoryHistory());
  const fetch = vi.fn();
  vi.stubGlobal("fetch", fetch);
  return { router, fetch, session: useSessionStore(pinia) };
}
afterEach(() => {
  vi.unstubAllGlobals();
});

const user = { memberId: 1, email: "demo@example.com", role: "USER" };

it("restores a public detail URL and returns to the previous filter on back", async () => {
  const { router, fetch } = setup();
  await router.push("/?region=JEJU");
  await router.push("/plants/3/simulation");
  expect(router.currentRoute.value.meta.tab).toBe("products");
  router.back();
  await vi.waitFor(() =>
    expect(router.currentRoute.value.fullPath).toBe("/?region=JEJU"),
  );
  expect(fetch).not.toHaveBeenCalled();
});

it.each([
  "/plants/1/trade?side=BUY&quantity=5",
  "/portfolio",
  "/dividends/4?from=2026-01",
  "/admin",
])("preserves the intended destination %s when signed out", async (path) => {
  const { router, fetch } = setup();
  fetch.mockResolvedValueOnce(new Response(null, { status: 401 }));
  await router.push(path);
  expect(router.currentRoute.value).toMatchObject({
    name: "login",
    query: { redirect: path },
    meta: { tab: "account" },
  });
});

it("checks fresh permissions on every protected navigation", async () => {
  const { router, fetch, session } = setup();
  fetch
    .mockResolvedValueOnce(Response.json(user))
    .mockResolvedValueOnce(Response.json(user))
    .mockResolvedValueOnce(Response.json({ ...user, role: "ADMIN" }))
    .mockResolvedValueOnce(Response.json(user));
  await router.push("/portfolio");
  expect(router.currentRoute.value.meta.tab).toBe("portfolio");
  await router.push("/dividends/1");
  expect(router.currentRoute.value.meta.tab).toBe("dividends");
  await router.push("/admin");
  expect(router.currentRoute.value.name).toBe("admin");
  expect(session.member?.role).toBe("ADMIN");
  await router.push("/");
  await router.push("/admin");
  expect(router.currentRoute.value.name).toBe("forbidden");
});

it("keeps protected routes closed if session data cannot be verified", async () => {
  const { router, fetch } = setup();
  fetch
    .mockRejectedValueOnce(new Error("offline"))
    .mockResolvedValueOnce(Response.json({ role: "ADMIN" }));
  await router.push("/portfolio");
  expect(router.currentRoute.value.name).toBe("unavailable");
  await router.push("/admin");
  expect(router.currentRoute.value.name).toBe("unavailable");
});

it("keeps invalid deep links out of product and admin pages", () => {
  const { router } = setup();
  for (const path of ["/plants/0", "/admin/unknown", "/missing"])
    expect(router.resolve(path).name).toBe("not-found");
});
