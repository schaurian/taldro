import { defineConfig, mergeConfig } from 'vitest/config'

import viteConfig from './vite.config'

export default mergeConfig(
  viteConfig,
  defineConfig({
    test: {
      environment: 'jsdom',
      // vitest's jsdom default is http://localhost:3000; the msw handlers are written against
      // http://localhost, and a mismatch makes every request "unhandled" rather than stubbed.
      environmentOptions: { jsdom: { url: 'http://localhost' } },
      globals: true,
      setupFiles: ['./test/setup.ts'],
      restoreMocks: true,
      // 20 s is a hang detector, not a performance budget. vitest's default 5 s failed main's CI twice on
      // 2026-09-17: DetailPage's move-cycle test needs 3.3 s on a quiet runner (userEvent through a Mantine
      // page under jsdom) and the four runners share one box with the other main jobs, so it went over,
      // and the staging Build was skipped. A real hang still fails, 15 s later.
      testTimeout: 20_000,
      include: ['src/**/*.test.{ts,tsx}', 'test/**/*.test.{ts,tsx}'],
    },
  }),
)
