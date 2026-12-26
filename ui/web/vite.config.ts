import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'
import type { Plugin } from 'vite'

/**
 * Vite empties `dist` on every build, which deletes the committed `dist/.gitkeep`.
 * `rust-embed`'s `#[folder = "../web/dist"]` has to exist at compile time, so that placeholder
 * is what makes a fresh clone compile the Rust crate at all — and a `git commit -a` after a
 * build would otherwise quietly remove it. Emit it as part of the bundle so it comes back.
 */
function keepDist(): Plugin {
  return {
    name: 'taldro-keep-dist',
    generateBundle() {
      this.emitFile({ type: 'asset', fileName: '.gitkeep', source: '' })
    },
  }
}

export default defineConfig({
  plugins: [react(), keepDist()],
  resolve: { alias: { '@': new URL('./src', import.meta.url).pathname } },
  // No source maps in the shipped build (web audit 2026-12-25, #15): `rust-embed` serves every
  // file in `dist`, so the 4.4 MB of maps -- the whole unminified source -- were public on every
  // deployment. `'hidden'` would only drop the comment and still embed the files. For a bundle
  // analysis, build locally with `npx vite build --sourcemap`.
  build: { target: 'es2022', sourcemap: false },
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      // Everything under /api goes to the local taldro-ui, which is the only thing that holds
      // the token. `changeOrigin: false` keeps the browser's Origin (http://localhost:5173)
      // intact, so TALDRO_UI_PUBLIC_ORIGIN=http://localhost:5173 makes the CSRF check bite in
      // development too rather than being a production-only surprise.
      '/api': { target: 'http://127.0.0.1:8091', changeOrigin: false },
    },
  },
})
