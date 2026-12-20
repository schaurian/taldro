import js from '@eslint/js'
import reactHooks from 'eslint-plugin-react-hooks'
import tseslint from 'typescript-eslint'

export default tseslint.config(
  // `scripts/` is the screenshot runner: a hand-run node script, outside the tsconfig project,
  // so the type-checked rules have nothing to check it against.
  // `.stryker-tmp` is StrykerJS's sandbox copy of this project, mutated, while a run is going on,
  // and `reports` is what it leaves behind; neither is source.
  { ignores: ['dist', 'src/api/schema.d.ts', 'scripts', '.stryker-tmp', 'reports'] },
  js.configs.recommended,
  ...tseslint.configs.recommendedTypeChecked,
  reactHooks.configs.flat['recommended-latest'],
  {
    languageOptions: {
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/no-floating-promises': 'error',
      // The design's central image simplification is that no object URL is ever created:
      // authenticated images are plain <img src>, previews are data: URLs. The CSP omits blob:
      // from img-src so a reintroduction fails at runtime; this makes it fail at lint time,
      // which is where a mistake is cheap.
      'no-restricted-properties': [
        'error',
        {
          object: 'URL',
          property: 'createObjectURL',
          message:
            'No object URLs. Authenticated images are <img src={image.thumb_url}> — the proxy injects the bearer. Previews are the data: URL the upload body was built from.',
        },
      ],
      // The token lives in the proxy's httpOnly cookie and must never reach page storage.
      'no-restricted-globals': [
        'error',
        { name: 'sessionStorage', message: 'No token, no server state in page storage.' },
      ],
    },
  },
  {
    files: ['**/*.test.{ts,tsx}', 'test/**'],
    rules: { '@typescript-eslint/no-non-null-assertion': 'off' },
  },
  // The config files themselves are plain modules with no TypeScript to check.
  { files: ['**/*.js'], ...tseslint.configs.disableTypeChecked },
)
