import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// In dev, /api is proxied to the FastAPI backend on :8000.
export default defineConfig(({ mode }) => ({
  base: "./",   // relative asset paths: works at / and on GitHub Pages (/<repo>/)
  plugins: [react()],
  server: { proxy: { "/api": "http://localhost:8000" } },
  // Demo build (GitHub Pages): one JS bundle, no lazy chunks.
  build: mode === "demo" ? { rollupOptions: { output: { inlineDynamicImports: true } } } : {},
}));
