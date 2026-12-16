import { readFileSync } from "node:fs";

const spec = JSON.parse(readFileSync("../docs/openapi.yaml", "utf8"));
export function example(path: string, method = "get", status = 200) {
  return structuredClone(
    spec.paths["/api/v1" + path][method].responses[status].content[
      "application/json"
    ].example,
  );
}
