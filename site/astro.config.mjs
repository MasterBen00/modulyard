import { existsSync } from 'node:fs';
import { defineConfig } from 'astro/config';
import tailwindcss from '@tailwindcss/vite';

if (existsSync('.env')) process.loadEnvFile();

const site = process.env.SITE_URL?.trim() || undefined;
if (process.env.PUBLIC_SITE_INDEXABLE === 'true' && (!site || new URL(site).protocol !== 'https:')) {
  throw new Error('Set SITE_URL to the public HTTPS origin before enabling indexing.');
}

export default defineConfig({
  site,
  trailingSlash: 'always',
  vite: { plugins: [tailwindcss()] },
});
