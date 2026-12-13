import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  base: "./",
  plugins: [react()],
  build: {
    outDir: "./dist",
    emptyOutDir: true,
    sourcemap: false,
  },
  test: {
    environment: "jsdom",
    environmentOptions: {
      jsdom: {
        url: "https://y98821866-hash.github.io/omnidown/",
      },
    },
    globals: true,
    setupFiles: ["./src/__tests__/setup.ts"],
  },
});
