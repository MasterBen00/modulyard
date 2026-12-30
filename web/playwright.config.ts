import { defineConfig, devices } from '@playwright/test'

const baseURL = process.env.WEB_URL ?? 'http://localhost:8088'

export default defineConfig({
  testDir: 'e2e',
  fullyParallel: true,
  workers: 4,
  use: {
    baseURL,
    trace: 'retain-on-failure',
    // Recents in the menu would show many records a second time, and the tests look for them by name. Long forms are open, as most people keep them.
    storageState: { cookies: [], origins: [{ origin: new URL(baseURL).origin, localStorage: [{ name: 'recents-closed', value: 'yes' }, { name: 'all-fields', value: 'yes' }] }] },
  },
  projects: [
    { name: 'sign in', testMatch: 'sign-in.setup.ts' },
    { name: 'desktop', dependencies: ['sign in'], use: { ...devices['Desktop Chrome'] } },
    { name: 'phone', dependencies: ['sign in'], use: { ...devices['Pixel 7'] } },
  ],
})
