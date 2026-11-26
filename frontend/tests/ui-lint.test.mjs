// @vitest-environment node
/**
 * ESLint dentro de `npm test` (CAJ-STD-UI-001 §14.2 reglas 6 y 7, §14.4): `no-alert` en
 * todo src y `jsx-a11y` (label-has-associated-control, control-has-associated-label) en
 * el kit. La configuración está en eslint.config.js.
 */
import { ESLint } from 'eslint'
import { describe, expect, it } from 'vitest'
import { FRONTEND } from './ui-structure-lib.mjs'

describe('CAJ-STD-UI-001 §14.2 · ESLint', () => {
  it('sin errores de no-alert ni de jsx-a11y', { timeout: 120_000 }, async () => {
    const eslint = new ESLint({ cwd: FRONTEND })
    const results = await eslint.lintFiles(['src/**/*.{ts,tsx}'])
    const errors = results.flatMap((r) => r.messages.filter((m) => m.severity === 2).map((m) => `${r.filePath}:${m.line} ${m.ruleId ?? ''} ${m.message}`))
    expect(errors).toEqual([])
  })

  it('la configuración aplica las reglas del estándar', async () => {
    const eslint = new ESLint({ cwd: FRONTEND })
    const ui = await eslint.calculateConfigForFile('src/ui/Button.tsx')
    expect(ui.rules['no-alert']?.[0]).toBe(2)
    expect(ui.rules['jsx-a11y/label-has-associated-control']?.[0]).toBe(2)
    expect(ui.rules['jsx-a11y/control-has-associated-label']?.[0]).toBe(2)
    const app = await eslint.calculateConfigForFile('src/app/App.tsx')
    expect(app.rules['no-alert']?.[0]).toBe(2)
  })
})
