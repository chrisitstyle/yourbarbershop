/// <reference types="vitest" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  // preview server configuration
  preview: {
    port: 3000,
  },

  // development server configuration
  server: {
    port: 3000, // override default vite port (5173) to 3000
  },

  build: {
    outDir: "build",
    chunkSizeWarningLimit: 1000, // increase chunk warning limit to 1000 kb to prevent false alarms
    rollupOptions: {
      output: {
        // rolldown / vite 8 requires manualchunks to be a function for splitting vendor chunks
        manualChunks(id) {
          if (id.includes("node_modules")) {
            // Keep the shared TypeScript helpers in the existing React vendor chunk.
            // This avoids making the booking route preload the Supabase chunk for those helpers.
            if (id.includes("/tslib/")) {
              return "react";
            }
            // Keep the booking select and its positioning and scroll helpers out of the eager React chunk.
            if (id.includes("/@radix-ui/") || id.includes("/@floating-ui/")
              || /\/(?:react-remove-scroll(?:-bar)?|react-style-singleton|use-callback-ref|use-sidecar|get-nonce|detect-node-es)\//.test(id)) {
              return undefined;
            }
            // Leave DayPicker in the lazy booking route, outside the eager React vendor chunk.
            if (id.includes("/@fullcalendar/") || id.includes("/@full-ui/")
              || /\/(?:temporal-polyfill|temporal-spec|temporal-utils)\//.test(id)) {
              return undefined;
            }
            if (id.includes("/react-day-picker/") || id.includes("/@daypicker/react/")) {
              return undefined;
            }
            if (
              id.includes("react-router-dom") ||
              id.includes("react-dom") ||
              id.includes("react")
            ) {
              return "react";
            }
            if (
              id.includes("react-bootstrap") ||
              id.includes("bootstrap") ||
              id.includes("lucide-react")
            ) {
              return "ui";
            }
            if (id.includes("@fortawesome")) {
              return "fontawesome";
            }
            if (id.includes("@supabase")) {
              return "supabase";
            }
          }
        },
      },
    },
  },

  // vitest testing configuration
  test: {
    globals: true, // use describe, it, expect without importing them
    environment: "jsdom", // simulate browser environment
    setupFiles: "./src/setupTests.js", // path to the setup file
    css: true, // enable css parsing for visibility assertions

    coverage: {
      provider: "v8",
      reporter: ["text", "html", "lcov"],
      reportsDirectory: "./coverage",
      include: ["src/**/*.{js,jsx}"],
      exclude: [
        "src/**/__tests__/**",
        "src/**/*.{test,spec}.{js,jsx}",
        "src/setupTests.js",
      ],
    },
  },
  plugins: [react()],
  // BrowserRouter routes are rooted at /, including nested direct links.
  base: "/",
});
