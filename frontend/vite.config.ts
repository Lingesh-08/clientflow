import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// The proxy makes the API same-origin, so the HttpOnly cookie works and no CORS is needed.
export default defineConfig({
  plugins: [react()],
  server: {
    host: "127.0.0.1",
    port: 3100,
    strictPort: true,
    proxy: { "/api": process.env.API_URL ?? "http://127.0.0.1:8090" },
  },
});
