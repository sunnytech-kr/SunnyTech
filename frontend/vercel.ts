const host = process.env.API_DOMAIN;
if (!host && process.env.VERCEL_ENV === "production") {
  throw new Error("Production requires API_DOMAIN");
}
if (
  host &&
  (host.length > 253 ||
    !/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/.test(host))
) {
  throw new Error("API_DOMAIN must be a DNS name without scheme, path or port");
}

export const config = {
  framework: "vite",
  installCommand: "npm ci",
  buildCommand: "npm run build",
  outputDirectory: "dist",
  routes: [
    host
      ? { src: "^/api/(.*)$", dest: `https://${host}/api/$1` }
      : { src: "^/api/(.*)$", status: 503 },
    { handle: "filesystem" },
    { src: "^/assets/.*$", status: 404 },
    { src: "^/.*$", dest: "/index.html" },
  ],
};
