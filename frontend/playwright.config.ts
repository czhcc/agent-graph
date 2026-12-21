import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  use: {
    baseURL: 'http://127.0.0.1:5173',
    viewport: { width: 1350, height: 825 },
    launchOptions: { executablePath: process.env.CHROMIUM_PATH },
  },
})
