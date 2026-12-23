// StrykerJS over the web's vitest suite. Run nightly by .github/workflows/stryker-nightly.yml over
// the files that changed on main in the last day, one file per run; never on a pull request, because
// it costs minutes per file. By hand, for one file:
//
//   npx stryker run --mutate src/lib/format.ts
//
// and open reports/mutation/mutation.html. A survivor is a line no test notices when it changes.

/** @type {import('@stryker-mutator/api/core').PartialStrykerOptions} */
export default {
  testRunner: 'vitest',
  // Only the tests that import the mutated file run, in the dry run and for every mutant: the
  // vitest runner's `related` mode, on by default and spelled out because a whole-suite run per
  // mutant is what would make this unaffordable.
  vitest: { configFile: 'vitest.config.ts', related: true },
  coverageAnalysis: 'perTest',
  // Static mutants -- code that runs once, when a module loads, like the string tables in the
  // copy.ts files -- each need the whole environment reloaded and every related test run: run
  // 48520193024 spent 105 minutes on src/ai/copy.ts, 96% of it on 216 static mutants. Ignored, they
  // show as "Ignored" in the report and do not count towards the score.
  ignoreStatic: true,
  // The unmutated dry run of the related tests, which Stryker caps at 5 minutes by default. On the
  // shared w0 runner that run takes 2 to 5 minutes, and src/auth/copy.ts's went over the cap and
  // failed the night (run 48520193024: "Initial test run timed out").
  dryRunTimeoutMinutes: 15,
  // The default when no --mutate is given: every source file, which is hours. The nightly always
  // passes --mutate with one file.
  // Not src/screenshots/: the store-screenshot harness, which no test imports; the nightly skips
  // it too.
  mutate: [
    'src/**/*.{ts,tsx}',
    '!src/**/*.test.{ts,tsx}',
    '!src/**/*.d.ts',
    '!src/screenshots/**',
  ],
  reporters: ['clear-text', 'progress', 'json', 'html'],
  jsonReporter: { fileName: 'reports/mutation/mutation.json' },
  htmlReporter: { fileName: 'reports/mutation/mutation.html' },
  // A finding, not a failure: the nightly reports survivors as an issue and must not go red for
  // having found some. Stryker still exits non-zero when the suite fails WITHOUT any mutation.
  thresholds: { high: 80, low: 60, break: null },
  tempDirName: '.stryker-tmp',
  cleanTempDir: 'always',
}
