// @vitest-environment node
/**
 * Test de tokens de CAJ-STD-UI-001 v1.1 (§14.4): SHA-256 y cabecera de tokens.css, los
 * dos bloques oscuros idénticos, system.css con solo --cj-system-accent y toda
 * var(--cj-*) de src definida en tokens.css (también las que el kit redefine).
 */
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { FRONTEND, parseCss, sourceFiles, stripCssComments } from './ui-structure-lib.mjs'

/** SHA-256 que publica el README de la carpeta canónica para la versión 1.1 (2026-11-14). */
const TOKENS_SHA256_V1_1 = '0d0e6ed56abfb792cdf2247cb75bcea23a20e2c4f62c865529b139cb6b8e10b9'
const DECLARED_VERSION = 'v1.1'

const tokensPath = join(FRONTEND, 'src', 'ui', 'tokens.css')
const tokensRaw = readFileSync(tokensPath)
const tokensText = stripCssComments(tokensRaw.toString('utf8'))
const defined = new Set([...tokensText.matchAll(/(--cj-[a-z0-9-]+)\s*:/g)].map((m) => m[1]))

function blockDecls(selector) {
  const { rules } = parseCss(tokensText)
  const rule = rules.find((r) => r.selector.replace(/\s+/g, ' ') === selector)
  if (!rule) throw new Error(`No se encontró el bloque ${selector}`)
  return Object.fromEntries(rule.decls.map((d) => [d.prop, d.value.replace(/\s+/g, ' ')]))
}

describe('CAJ-STD-UI-001 §14.4 · tokens', () => {
  it('tokens.css es la copia canónica de la versión declarada', () => {
    expect(createHash('sha256').update(tokensRaw).digest('hex')).toBe(TOKENS_SHA256_V1_1)
    expect(tokensRaw.toString('utf8').slice(0, 200)).toContain(`CAJ-STD-UI-001 ${DECLARED_VERSION}`)
  })

  it('los dos bloques oscuros declaran las mismas propiedades con los mismos valores', () => {
    const bySystem = blockDecls(':root:not([data-theme="light"])')
    const byAttribute = blockDecls(':root[data-theme="dark"]')
    expect(Object.keys(bySystem).length).toBeGreaterThan(20)
    expect(byAttribute).toEqual(bySystem)
  })

  it('system.css solo declara --cj-system-accent', () => {
    const text = stripCssComments(readFileSync(join(FRONTEND, 'src', 'ui', 'system.css'), 'utf8'))
    const { rules } = parseCss(text)
    const props = rules.flatMap((r) => r.decls.map((d) => d.prop))
    expect(props.length).toBeGreaterThan(0)
    expect(new Set(props)).toEqual(new Set(['--cj-system-accent']))
  })

  it('toda var(--cj-*) usada en src está definida en tokens.css', () => {
    const missing = []
    for (const file of sourceFiles()) {
      if (file.rel === 'src/ui/tokens.css') continue
      for (const m of file.text.matchAll(/var\(\s*(--cj-[a-z0-9-]+)/g)) {
        if (!defined.has(m[1])) missing.push(`${file.rel}: ${m[1]}`)
      }
    }
    expect(missing).toEqual([])
  })

  it('fuera de tokens.css no se inventan propiedades --cj-* (solo se redefinen las existentes)', () => {
    const invented = []
    for (const file of sourceFiles()) {
      if (file.rel === 'src/ui/tokens.css') continue
      const text = file.rel.endsWith('.css') ? stripCssComments(file.text) : file.text
      const pattern = file.rel.endsWith('.css') ? /(--cj-[a-z0-9-]+)\s*:/g : /['"](--cj-[a-z0-9-]+)['"]\s*:/g
      for (const m of text.matchAll(pattern)) {
        if (!defined.has(m[1])) invented.push(`${file.rel}: ${m[1]}`)
      }
    }
    expect(invented).toEqual([])
  })
})
