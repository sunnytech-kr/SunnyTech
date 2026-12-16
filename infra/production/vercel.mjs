import { cpSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';

const host = process.env.API_DOMAIN;
if (!host || host.length > 253 || !/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/.test(host)) {
  throw new Error('API_DOMAIN must be a DNS name without scheme, path or port');
}
if (!existsSync('dist/index.html') || existsSync('.vercel/output')) {
  throw new Error('Expected a fresh frontend build and an empty output path');
}
mkdirSync('.vercel/output', { recursive: true });
cpSync('dist', '.vercel/output/static', { recursive: true });
writeFileSync('.vercel/output/config.json', JSON.stringify({
  version: 3,
  routes: [
    { src: '^/api/(.*)$', dest: `https://${host}/api/$1` },
    { handle: 'filesystem' },
    { src: '^/assets/.*$', status: 404 },
    { src: '^/.*$', dest: '/index.html' },
  ],
}, null, 2));
