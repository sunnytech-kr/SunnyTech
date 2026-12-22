import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import { expect, it, vi } from "vitest";
import { registerPwa, installPrompt, installed } from "./install";

it("ships standalone metadata and correctly sized app icons", () => {
  const manifest = JSON.parse(
    readFileSync("public/manifest.webmanifest", "utf8"),
  );
  expect(manifest).toMatchObject({
    id: "/",
    scope: "/",
    start_url: "/",
    display: "standalone",
    short_name: "SunnyTech",
  });
  expect(manifest.icons).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ sizes: "192x192" }),
      expect.objectContaining({ sizes: "512x512" }),
      expect.objectContaining({ purpose: "maskable", sizes: "512x512" }),
    ]),
  );
  for (const icon of [
    ...manifest.icons,
    { src: "/icons/sunny-apple.png", sizes: "180x180" },
  ]) {
    const png = readFileSync("public" + icon.src);
    expect(png.toString("ascii", 1, 4)).toBe("PNG");
    expect(png.readUInt32BE(16) + "x" + png.readUInt32BE(20)).toBe(icon.sizes);
  }
});

it("captures an installation request and clears it after installation", () => {
  const win = Object.assign(new EventTarget(), {
    isSecureContext: true,
    matchMedia: () => ({ matches: false }),
  });
  const register = vi.fn().mockResolvedValue({});
  vi.stubGlobal("window", win);
  vi.stubGlobal("navigator", { serviceWorker: { register } });
  try {
    registerPwa();
    expect(register).toHaveBeenCalledWith("/sw.js", {
      scope: "/",
      updateViaCache: "none",
    });
    const event = new Event("beforeinstallprompt", { cancelable: true });
    win.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
    expect(installPrompt.value).toBe(event);
    win.dispatchEvent(new Event("appinstalled"));
    expect(installPrompt.value).toBeUndefined();
    expect(installed.value).toBe(true);
  } finally {
    vi.unstubAllGlobals();
    installed.value = false;
    installPrompt.value = undefined;
  }
});

function worker() {
  const listen = vi.fn();
  const fetch = vi.fn().mockRejectedValue(new Error("offline"));
  runInNewContext(readFileSync("public/sw.js", "utf8"), {
    self: {
      location: { origin: "https://app.test" },
      addEventListener: listen,
    },
    fetch,
    URL,
    Response,
  });
  return { fetch, handle: listen.mock.calls[0][1] };
}
it("bypasses API, admin, non-navigation and non-GET requests", () => {
  const { handle, fetch } = worker();
  const respondWith = vi.fn();
  for (const [url, method, mode] of [
    ["https://app.test/api/v1/portfolio", "GET", "navigate"],
    ["https://app.test/admin", "GET", "navigate"],
    ["https://app.test/api/v1/trades", "POST", "cors"],
    ["https://app.test/", "POST", "navigate"],
    ["https://app.test/assets/a.js", "GET", "cors"],
    ["https://other.test/", "GET", "navigate"],
  ])
    handle({ request: { url, method, mode }, respondWith });
  expect(respondWith).not.toHaveBeenCalled();
  expect(fetch).not.toHaveBeenCalled();
});
it("serves a non-cacheable offline page and preserves server errors", async () => {
  const { handle, fetch } = worker();
  const respondWith = vi.fn();
  const event = {
    request: {
      url: "https://app.test/portfolio",
      method: "GET",
      mode: "navigate",
    },
    respondWith,
  };
  handle(event);
  const offline = await respondWith.mock.calls[0][0];
  expect(offline.status).toBe(503);
  expect(offline.headers.get("cache-control")).toBe("no-store");
  expect(await offline.text()).toContain("거래 내역");
  const error = new Response("error", { status: 500 });
  fetch.mockResolvedValueOnce(error);
  handle(event);
  expect(await respondWith.mock.calls[1][0]).toBe(error);
});
