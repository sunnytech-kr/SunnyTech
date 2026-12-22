import { chromium } from "@playwright/test";
import { env } from "node:process";
import { join } from "node:path";

if (!env.PERF_URL)
  throw new Error("Set PERF_URL to the production preview URL");
const browser = await chromium.launch();

function observeVitals() {
  const metrics = (window.vitals = { lcpMs: null, cls: 0 });
  new PerformanceObserver((list) => {
    const entry = list.getEntries().at(-1);
    metrics.lcpMs = entry.startTime;
    metrics.element = entry.url
      ? new URL(entry.url).pathname
      : entry.element?.tagName;
  }).observe({ type: "largest-contentful-paint", buffered: true });
  let start = 0,
    last = 0,
    score = 0;
  new PerformanceObserver((list) => {
    for (const entry of list.getEntries()) {
      if (entry.hadRecentInput) continue;
      const time = entry.startTime;
      if (!score || time - last >= 1000 || time - start >= 5000) {
        start = time;
        score = 0;
      }
      last = time;
      score += entry.value;
      metrics.cls = Math.max(metrics.cls, score);
    }
  }).observe({ type: "layout-shift", buffered: true });
}

async function snapshot(page, readyMs, since = 0) {
  await page.waitForLoadState("networkidle");
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  // Allow Chromium to deliver buffered paint entries after the last response.
  await page.waitForTimeout(250);
  const { vitals, requests } = await page.evaluate(
    (from) => ({
      vitals: {
        ...window.vitals,
        fcpMs: performance.getEntriesByName("first-contentful-paint")[0]
          ?.startTime,
      },
      requests: performance
        .getEntriesByType("resource")
        .filter(
          (e) =>
            e.startTime >= from &&
            new URL(e.name).pathname.startsWith("/api/v1/"),
        )
        .map((e) => ({
          path: new URL(e.name).pathname,
          startMs: e.startTime - from,
          durationMs: e.duration,
          status: e.responseStatus,
        })),
    }),
    since,
  );
  if (!since && vitals.lcpMs === null) throw new Error("No LCP entry");
  const counts = {};
  for (const { path, status } of requests) {
    if (status >= 400) throw new Error(path + " returned " + status);
    counts[path] = (counts[path] ?? 0) + 1;
  }
  return {
    readyMs,
    ...(since ? {} : vitals),
    total: requests.length,
    counts,
    requests,
  };
}

async function sample(width, capture) {
  const run = {};
  for (const [name, path, selector] of [
    ["home", "/", 'a[href="/plants/1"]'],
    ["detail", "/plants/1", 'a[href="/plants/1/analysis"]'],
    ["analysis", "/plants/1/analysis", "text=배당과 기준가 산출 근거"],
  ]) {
    const page = await browser.newPage({
      baseURL: env.PERF_URL,
      viewport: { width, height: 812 },
      isMobile: true,
      hasTouch: true,
      deviceScaleFactor: 2,
      serviceWorkers: "block",
    });
    await page.addInitScript(observeVitals);
    await page.goto(path, { waitUntil: "commit" });
    await page.locator(selector).first().waitFor();
    run[name] = await snapshot(
      page,
      await page.evaluate(() => performance.now()),
    );
    if (capture)
      await page.screenshot({
        path: join(capture, name + "-" + width + ".png"),
        fullPage: true,
        animations: "disabled",
      });
    if (name === "detail") {
      const link = page.getByText("AI 분석 근거 보기", { exact: false });
      await link.evaluate((el) =>
        el.addEventListener(
          "click",
          () => {
            window.clickedAt = performance.now();
          },
          { once: true },
        ),
      );
      await link.click();
      await page.waitForFunction(() =>
        [...document.querySelectorAll("h3")].some(
          (h) =>
            h.textContent.includes("배당과 기준가 산출 근거") && h.offsetHeight,
        ),
      );
      const [start, end] = await page.evaluate(() => [
        window.clickedAt,
        performance.now(),
      ]);
      if (!start) throw new Error("Missing click timestamp");
      run.transition = await snapshot(page, end - start, start);
    }
    await page.close();
  }
  return run;
}

const median = (values) => [...values].sort((a, b) => a - b)[1];
function summarize(samples) {
  const keys = new Set(samples.flatMap((s) => Object.keys(s.counts)));
  const counts = Object.fromEntries(
    [...keys].map((k) => [k, median(samples.map((s) => s.counts[k] ?? 0))]),
  );
  const metrics = Object.keys(samples[0]).filter(
    (k) => typeof samples[0][k] === "number",
  );
  return {
    ...Object.fromEntries(
      metrics.map((k) => [k, median(samples.map((s) => s[k]))]),
    ),
    counts,
  };
}

try {
  const results = {};
  for (const width of [360, 390]) {
    const runs = [];
    for (let i = 0; i < 3; i++)
      runs.push(await sample(width, i === 0 && env.PERF_OUT));
    results[width] = {
      median: Object.fromEntries(
        Object.keys(runs[0]).map((k) => [k, summarize(runs.map((r) => r[k]))]),
      ),
      runs,
    };
  }
  console.log(JSON.stringify(results, null, 2));
} finally {
  await browser.close();
}
