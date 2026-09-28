import { defineConfig, mergeConfig } from 'vitest/config'

import viteConfig from './vite.config'

// The project has no @types/node (the app never runs in Node); this file does, and reads one variable.
declare const process: { env: Record<string, string | undefined> }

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
      // Two forks in CI, not the default `availableParallelism() - 1`. Each w0 runner container is
      // pinned to eight threads it shares with three other runners, so vitest sees 8 CPUs and starts
      // 7 jsdom forks: 2.6 GB at peak for the whole suite, measured. But each runner lives in a
      // cgroup with MemoryHigh=5-6G that its own Docker cache and service containers already keep
      // near full (hundreds of thousands of `high` events each), and past that line the kernel
      // throttles every allocation and reclaims through a disk that stalls. There a fork cannot
      // answer vitest 4's fixed 60 s start handshake (`START_TIMEOUT = 6e4` in the pool runner,
      // dist/chunks/cli-api.*.js of 4.1.11, not configurable: "Timeout waiting for worker to
      // respond", run 36375636487), and a first `Intl.DateTimeFormat` -- 9 ms on a quiet box, the
      // first touch of ICU's data -- ran for 26.8 s (format.test.ts, run 36395928274). Two forks
      // peak at 1.0 GB. Reproduced on w0: the 15 heaviest test files on two threads beside two
      // stress-ng hogs under a 1.5 GB MemoryHigh -- seven forks (1.75 GB, ~28 000 `high` events)
      // failed 5 runs of 5, two forks (0.75 GB, none) passed 5 of 5. The price is speed on a quiet
      // box: the whole suite takes 79 s instead of 35 s.
      // `maxWorkers` is what vitest 4 made of poolOptions.forks.maxForks ("Pool Rework" in the v4
      // migration guide); `InlineConfig.maxWorkers?: number | string`.
      ...(process.env.CI ? { maxWorkers: 2 } : {}),
      include: ['src/**/*.test.{ts,tsx}', 'test/**/*.test.{ts,tsx}'],
    },
  }),
)
