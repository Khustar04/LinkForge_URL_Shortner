import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";
import { target } from "./tools/proxy.ts";
const local = { host: "127.0.0.1", strictPort: true };
export default defineConfig(({ mode }) => ({
  plugins: [react(), tailwind()],
  envPrefix: "LF_PUBLIC_",
  server: {
    ...local,
    port: 5173,
    proxy: {
      "^/api/v1/": {
        target: target(
          loadEnv(mode, process.cwd(), "LF_API_ORIGIN").LF_API_ORIGIN,
        ),
        changeOrigin: true,
        xfwd: false,
      },
    },
  },
  preview: { ...local, port: 4173, proxy: {} },
}));
