import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { useSessionStore } from "@/features/auth/session";
import { api } from "./client";

const request = vi.fn();
const member = { memberId: 1, email: "demo@example.com", role: "USER" };
const csrf = { headerName: "X-CSRF-TOKEN", token: "example-csrf-token" };
beforeEach(() => {
  setActivePinia(createPinia());
  vi.stubGlobal("fetch", request.mockReset());
});
afterEach(() => {
  vi.unstubAllGlobals();
});

it("uses a fresh token only on an explicit new write", async () => {
  request
    .mockResolvedValueOnce(Response.json(csrf))
    .mockResolvedValueOnce(
      Response.json({ code: "INVALID_CSRF_TOKEN" }, { status: 403 }),
    )
    .mockResolvedValueOnce(Response.json({ ...csrf, token: "new" }))
    .mockResolvedValueOnce(Response.json({ id: 1 }));
  const submit = () =>
    api("/orders", { method: "POST", body: { quantity: 1 } });
  await expect(submit()).rejects.toMatchObject({
    kind: "csrf",
    status: 403,
    code: "INVALID_CSRF_TOKEN",
  });
  expect(request).toHaveBeenCalledTimes(2);
  await submit();
  expect(request.mock.calls.map(([url]) => url)).toEqual([
    "/api/v1/csrf",
    "/api/v1/orders",
    "/api/v1/csrf",
    "/api/v1/orders",
  ]);
  for (const [, init] of request.mock.calls)
    expect(init.credentials).toBe("include");
  expect(request.mock.calls[1][1].headers.get(csrf.headerName)).toBe(
    csrf.token,
  );
  expect(request.mock.calls[3][1].headers.get(csrf.headerName)).toBe("new");
});
it("blocks mutation on invalid CSRF data", async () => {
  request.mockResolvedValueOnce(
    Response.json({ headerName: "Authorization", token: "bad" }),
  );
  await expect(api("/orders", { method: "POST" })).rejects.toMatchObject({
    kind: "invalid",
  });
  expect(request).toHaveBeenCalledTimes(1);
});
it.each([
  [401, "unauthorized"],
  [403, "forbidden"],
  [502, "server"],
  [409, "request"],
] as const)(
  "preserves HTTP %i even with a non-JSON body",
  async (status, kind) => {
    request.mockResolvedValueOnce(new Response("error", { status }));
    await expect(api("/members/me")).rejects.toMatchObject({ kind, status });
  },
);
it("does not replay a write after a lost response", async () => {
  request
    .mockResolvedValueOnce(Response.json(csrf))
    .mockRejectedValueOnce(new TypeError());
  await expect(api("/orders", { method: "POST" })).rejects.toMatchObject({
    kind: "network",
  });
  expect(request).toHaveBeenCalledTimes(2);
});
it.each([204, 401])("clears the session on logout %i", async (status) => {
  const session = useSessionStore();
  request
    .mockResolvedValueOnce(Response.json(member))
    .mockResolvedValueOnce(Response.json(csrf))
    .mockResolvedValueOnce(new Response(null, { status }));
  expect(await session.refresh()).toEqual(member);
  await session.logout();
  expect(session.member).toBeNull();
});
it("does not restore a cleared session from a late response", async () => {
  const session = useSessionStore();
  request.mockResolvedValueOnce(Response.json(member));
  const pending = session.refresh();
  session.clear();
  await expect(pending).rejects.toMatchObject({ name: "AbortError" });
  expect(session.member).toBeNull();
});

it("allows both 10s AI calls before fallback while keeping ordinary reads at 8s", async () => {
  const timeout = vi.spyOn(AbortSignal, "timeout");
  try {
    const fallback = { analysisStatus: "FALLBACK" };
    request
      .mockResolvedValueOnce(Response.json(fallback))
      .mockResolvedValueOnce(Response.json({}));
    await expect(
      api("/plants/2/analysis?horizonMonths=12&units=1"),
    ).resolves.toEqual(fallback);
    expect(timeout.mock.calls[0][0]).toBeGreaterThan(2 * 10_000);
    await api("/plants/2");
    expect(timeout).toHaveBeenLastCalledWith(8_000);
  } finally {
    timeout.mockRestore();
  }
});

it("still cancels an analysis when leaving the panel", async () => {
  const controller = new AbortController();
  controller.abort();
  await expect(
    api("/plants/2/analysis", { signal: controller.signal }),
  ).rejects.toMatchObject({ name: "AbortError" });
  expect(request).not.toHaveBeenCalled();
});
