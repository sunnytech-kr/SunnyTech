import { expect, it } from "vitest";
import { h } from "vue";
import { renderToString } from "vue/server-renderer";
import PlantPhoto from "./PlantPhoto.vue";
it("uses the mock photo only when a real image is not supplied", async () => {
  const fallback = await renderToString(h(PlantPhoto));
  expect(fallback).toContain("예시 이미지");
  const supplied = await renderToString(h(PlantPhoto, { src: "/plant.webp" }));
  expect(supplied).toContain("/plant.webp");
  expect(supplied).not.toContain("예시 이미지");
});
