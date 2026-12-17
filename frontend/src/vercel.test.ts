import { afterEach, expect, it, vi } from "vitest";

afterEach(() => {
  vi.unstubAllEnvs();
  vi.resetModules();
});

it("keeps API and missing assets out of the Vue fallback", async () => {
  vi.stubEnv("VERCEL_ENV", "production");
  vi.stubEnv("API_DOMAIN", "api.example.org");
  const { config } = await import("../vercel");
  expect(config.routes).toEqual([
    { src: "^/api/(.*)$", dest: "https://api.example.org/api/$1" },
    { handle: "filesystem" },
    { src: "^/assets/.*$", status: 404 },
    { src: "^/.*$", dest: "/index.html" },
  ]);
});

it.each([
  "",
  "https://api.example.org",
  "api.example.org/path",
  "api.example.org:80",
])("rejects invalid production host %s", async (host) => {
  vi.stubEnv("VERCEL_ENV", "production");
  vi.stubEnv("API_DOMAIN", host);
  await expect(import("../vercel")).rejects.toThrow("API_DOMAIN");
});

it("does not send preview traffic to production by default", async () => {
  vi.stubEnv("VERCEL_ENV", "preview");
  vi.stubEnv("API_DOMAIN", "");
  const { config } = await import("../vercel");
  expect(config.routes[0]).toEqual({ src: "^/api/(.*)$", status: 503 });
});
