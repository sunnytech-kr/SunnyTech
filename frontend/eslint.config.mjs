import vue from "eslint-plugin-vue";
import js from "@eslint/js";
import { defineConfig, globalIgnores } from "eslint/config";
import globals from "globals";
import tseslint from "typescript-eslint";

export default defineConfig([
  globalIgnores([
    "dist/**",
    "coverage/**",
    "test-results/**",
    "playwright-report/**",
  ]),
  ...vue.configs["flat/essential"],
  {
    files: ["**/*.vue"],
    languageOptions: {
      parserOptions: { parser: tseslint.parser },
      globals: globals.browser,
    },
    rules: {
      "no-unused-vars": "off",
      "@typescript-eslint/no-unused-vars": "error",
    },
    plugins: { "@typescript-eslint": tseslint.plugin },
  },
  {
    files: ["**/*.{js,mjs,cjs}"],
    extends: [js.configs.recommended],
  },
  {
    files: ["**/*.{ts,tsx,mts,cts}"],
    extends: [js.configs.recommended, tseslint.configs.recommended],
    rules: { "no-unreachable": "error" },
  },
  {
    files: ["**/*.{js,mjs}"],
    ignores: ["*.config.*", "scripts/**"],
    languageOptions: { globals: globals.browser },
  },
  {
    files: ["*.config.{js,mjs}", "scripts/**/*.{js,mjs}", "**/*.cjs"],
    languageOptions: { globals: globals.node },
  },
]);
