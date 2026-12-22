import { preview } from "vite";
import { chromium } from "@playwright/test";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { argv, env, execPath } from "node:process";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { createServer } from "node:net";
import lighthouse from "lighthouse";

const label = argv[2] ?? "current";
if (!/^[a-z0-9_-]+$/i.test(label)) throw Error("Invalid label");
const dir = "test-results/perf/" + label;
mkdirSync(dir, { recursive: true });
const spec = JSON.parse(readFileSync("../docs/openapi.yaml", "utf8"));
function fixture(req, res) {
  const path = new URL(req.url, "http://localhost").pathname.replace(
    "/plants/1",
    "/plants/{plantId}",
  );
  if (path.endsWith("/photo")) return res.writeHead(204).end();
  const value =
    spec.paths["/api/v1" + path]?.get?.responses[200]?.content[
      "application/json"
    ]?.example;
  if (!value) return res.writeHead(404).end();
  const data = structuredClone(value);
  if (path === "/plants/{plantId}")
    Object.assign(data, {
      plantId: 1,
      validUntilAt: null,
      buyable: true,
      status: "ACTIVE",
    });
  if (path.endsWith("/analysis"))
    Object.assign(data, {
      plantId: 1,
      units: 1,
      horizonMonths: 12,
      analysisStatus: "COMPLETED",
      riskLevel: "LOW",
    });
  res
    .writeHead(200, {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    })
    .end(JSON.stringify(data));
}
const server = await preview({
  configFile: false,
  preview: { host: "127.0.0.1", port: 0 },
  plugins: [
    {
      name: "fixture",
      configurePreviewServer(s) {
        s.middlewares.use("/api/v1", (req, res) =>
          setTimeout(() => fixture(req, res), 120),
        );
      },
    },
  ],
});
const url = "http://127.0.0.1:" + server.httpServer.address().port;
try {
  const { stdout } = await promisify(execFile)(execPath, ["perf/flow.mjs"], {
    env: { ...env, PERF_URL: url, PERF_OUT: dir },
  });
  writeFileSync(dir + "/flow.json", stdout);
  console.log(JSON.parse(stdout)[390].median);
  if (!argv.includes("--flow-only")) await audit();
} finally {
  await server.close();
}
async function audit() {
  const socket = createServer();
  await new Promise((resolve) => socket.listen(0, "127.0.0.1", resolve));
  const port = socket.address().port;
  await new Promise((resolve) => socket.close(resolve));
  const browser = await chromium.launch({
    args: ["--remote-debugging-port=" + port],
  });
  try {
    const runs = [];
    const paths = argv.includes("--detail-only")
      ? ["/plants/1"]
      : ["/", "/plants/1", "/plants/1/analysis"];
    for (const path of paths) {
      for (let i = 0; i < 3; i++) {
        const { lhr } = await lighthouse(url + path, {
          port,
          onlyCategories: ["performance"],
          logLevel: "error",
          output: "json",
          maxWaitForLoad: 15000,
        });
        if (lhr.runtimeError) throw Error(lhr.runtimeError.message);
        const metric = (id) => lhr.audits[id].numericValue;
        const row = {
          path,
          score: lhr.categories.performance.score,
          lcp: metric("largest-contentful-paint"),
          cls: metric("cumulative-layout-shift"),
          tbt: metric("total-blocking-time"),
          bytes: metric("total-byte-weight"),
        };
        console.log(JSON.stringify(row));
        runs.push(row);
        writeFileSync(dir + "/lighthouse.json", JSON.stringify(runs, null, 2));
      }
    }
  } finally {
    await browser.close();
  }
}
