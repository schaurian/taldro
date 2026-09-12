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
      include: ['src/**/*.test.{ts,tsx}', 'test/**/*.test.{ts,tsx}'],
    },
  }),
)
