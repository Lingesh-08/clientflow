import { defineConfig } from "@playwright/test";

// Started by backend BrowserE2ETest, which supplies API_URL for a throwaway backend and database.
export default defineConfig({
  testDir: "e2e",
  timeout: 120_000,
  expect: { timeout: 10_000 },
  use: { baseURL: "http://127.0.0.1:3101", channel: "msedge" }, // uses the installed Edge
  webServer: {
    command: "npx vite --port 3101",
    url: "http://127.0.0.1:3101",
    reuseExistingServer: false,
  },
});
