import { defineConfig } from '@playwright/test';

const baseURL = 'http://127.0.0.1:44328';

export default defineConfig({
  testDir: './tests',
  outputDir: '.launch-qa/visitor-journey',
  use: {
    baseURL,
    channel: process.env.PLAYWRIGHT_BROWSER_CHANNEL || 'chrome',
  },
  webServer: {
    command: 'npm run preview -- --host 127.0.0.1 --port 44328',
    url: baseURL,
  },
});
