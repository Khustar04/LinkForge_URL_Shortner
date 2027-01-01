import { defineConfig } from "@playwright/test";
const baseURL = "http://127.0.0.1:4173";
export default defineConfig({
  testDir: "./tests/e2e",
  workers: 1,
  webServer: {
    command: "npm run preview",
    url: baseURL,
    reuseExistingServer: false,
    timeout: 30000,
  },
  use: { baseURL, serviceWorkers: "block" },
  projects: [
    {
      name: "chromium",
      use: {
        browserName: "chromium",
        ...(process.env.LF_BROWSER === "chrome" ? { channel: "chrome" } : {}),
      },
    },
    { name: "firefox", use: { browserName: "firefox" } },
    { name: "webkit", use: { browserName: "webkit" } },
  ],
});
