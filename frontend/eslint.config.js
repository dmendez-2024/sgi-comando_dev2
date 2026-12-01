/**
 * ESLint de SGI: Comando (copiado del kit de SIC: Recursos Financieros): solo las reglas que CAJ-STD-UI-001 §14.2 pide
 * verificar con ESLint (regla 6: `no-alert`; regla 7: `jsx-a11y` de etiquetas en el
 * kit). El resto de §14.2 lo comprueba tests/ui-structure.test.mjs. Lo ejecuta
 * tests/ui-lint.test.mjs dentro de `npm test`, y `npm run lint` a mano.
 */
import jsxA11y from 'eslint-plugin-jsx-a11y'
import tsParser from '@typescript-eslint/parser'
import reactHooks from 'eslint-plugin-react-hooks'

export default [
  { ignores: ['dist/**', 'node_modules/**', 'coverage/**'] },
  {
    files: ['src/**/*.{ts,tsx}'],
    languageOptions: {
      parser: tsParser,
      ecmaVersion: 'latest',
      sourceType: 'module',
      parserOptions: { ecmaFeatures: { jsx: true } },
    },
    linterOptions: { reportUnusedDisableDirectives: 'error' },
    // SGI: Comando: el código ya trae directivas `react-hooks/exhaustive-deps`; se registra el
    // complemento (como advertencia) para que esas directivas sean válidas.
    plugins: { 'react-hooks': reactHooks },
    rules: {
      'react-hooks/exhaustive-deps': 'warn',
      // Nada de alert/confirm/prompt del navegador: ConfirmDialog y toasts del kit (§5.14, §5.15).
      'no-alert': 'error',
    },
  },
  {
    files: ['src/ui/**/*.tsx'],
    plugins: { 'jsx-a11y': jsxA11y },
    rules: {
      'jsx-a11y/label-has-associated-control': ['error', { assert: 'either', depth: 3 }],
      'jsx-a11y/control-has-associated-label': [
        'error',
        {
          // Mismas exclusiones que la configuración recomendada del complemento: estos
          // elementos se nombran con `aria-label`, `aria-labelledby` o `<label htmlFor>`.
          ignoreElements: ['audio', 'canvas', 'embed', 'input', 'textarea', 'tr', 'video'],
          ignoreRoles: ['grid', 'listbox', 'menu', 'menubar', 'radiogroup', 'row', 'tablist', 'toolbar', 'tree', 'treegrid'],
        },
      ],
    },
  },
]
