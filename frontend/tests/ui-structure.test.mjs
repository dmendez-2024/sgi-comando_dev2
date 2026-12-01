// @vitest-environment node
/**
 * Test estructural de CAJ-STD-UI-001 v1.1 (kit de adopción; en SGI: Comando solo cambian el
 * título esperado y la ruta %BASE_URL% de theme-init.js en index.html) (§14.2 reglas 1, 2, 3, 4, 5, 7, 8, 9 y 10;
 * §14.1 index.html). Falla el build si aparece un patrón prohibido, salvo lo declarado
 * en tests/ui-exceptions.json hasta su fecha de revisión (§0.5). La regla 6 y jsx-a11y
 * los comprueba tests/ui-lint.test.mjs; el tipo `Decimal` y el `label` obligatorio, `tsc`.
 */
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import ts from 'typescript'
import { describe, expect, it } from 'vitest'
import {
  FRONTEND,
  lineOf,
  loadExceptions,
  parseCss,
  parseTs,
  report,
  sourceFiles,
  stripCssComments,
  stripTsComments,
  todayIso,
  unexcused,
} from './ui-structure-lib.mjs'

/* Nombres de color de CSS Color 4 (sin transparent ni currentColor). */
const NAMED_COLORS = new Set(
  (
    'aliceblue antiquewhite aqua aquamarine azure beige bisque black blanchedalmond blue blueviolet brown burlywood ' +
    'cadetblue chartreuse chocolate coral cornflowerblue cornsilk crimson cyan darkblue darkcyan darkgoldenrod darkgray ' +
    'darkgreen darkgrey darkkhaki darkmagenta darkolivegreen darkorange darkorchid darkred darksalmon darkseagreen ' +
    'darkslateblue darkslategray darkslategrey darkturquoise darkviolet deeppink deepskyblue dimgray dimgrey dodgerblue ' +
    'firebrick floralwhite forestgreen fuchsia gainsboro ghostwhite gold goldenrod gray green greenyellow grey honeydew ' +
    'hotpink indianred indigo ivory khaki lavender lavenderblush lawngreen lemonchiffon lightblue lightcoral lightcyan ' +
    'lightgoldenrodyellow lightgray lightgreen lightgrey lightpink lightsalmon lightseagreen lightskyblue lightslategray ' +
    'lightslategrey lightsteelblue lightyellow lime limegreen linen magenta maroon mediumaquamarine mediumblue mediumorchid ' +
    'mediumpurple mediumseagreen mediumslateblue mediumspringgreen mediumturquoise mediumvioletred midnightblue mintcream ' +
    'mistyrose moccasin navajowhite navy oldlace olive olivedrab orange orangered orchid palegoldenrod palegreen ' +
    'paleturquoise palevioletred papayawhip peachpuff peru pink plum powderblue purple rebeccapurple red rosybrown ' +
    'royalblue saddlebrown salmon sandybrown seagreen seashell sienna silver skyblue slateblue slategray slategrey snow ' +
    'springgreen steelblue tan teal thistle tomato turquoise violet wheat white whitesmoke yellow yellowgreen'
  ).split(' '),
)

const HEX_RE = /#(?:[0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})\b/gi
const COLOR_FN_RE = /\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(/g
const IMPORTANT_RE = /!\s*important/gi

const COLOR_PROP_RE =
  /^(?:color|background(?:-color)?|border(?:-(?:top|right|bottom|left|block|inline|block-start|block-end|inline-start|inline-end))?(?:-color)?|outline(?:-color)?|fill|stroke|stop-color|flood-color|lighting-color|caret-color|accent-color|text-decoration(?:-color)?|column-rule(?:-color)?|box-shadow|text-shadow|scrollbar-color)$/

const DESIGN_PROP_RE =
  /^(?:font-size|font-weight|line-height|letter-spacing|border(?:-[a-z]+)*-radius|box-shadow|z-index|gap|row-gap|column-gap|padding(?:-[a-z-]+)?|margin(?:-[a-z-]+)?)$/
const TIME_PROP_RE = /^(?:transition|animation)(?:-[a-z-]+)?$/
const MEDIA_WIDTHS = new Set(['640px', '768px', '1024px', '1280px', '1536px'])

const CLASS_RE = /^cj-[a-z][a-z0-9]*(?:-[a-z0-9]+)*(?:__[a-z0-9]+(?:-[a-z0-9]+)*)?(?:--[a-z0-9]+(?:-[a-z0-9]+)*)?$/

const ICON_PACKAGE_RE =
  /^(?:react-icons|react-feather|@heroicons\/|@mui\/icons|@fortawesome\/|@tabler\/icons|@phosphor-icons\/|phosphor-react|@radix-ui\/react-icons|bootstrap-icons|@iconify\/|lucide(?!-react$)|@material-symbols|ionicons|remixicon|feather-icons)/

const STYLE_COLOR_KEYS = new Set(['color', 'background', 'backgroundColor', 'borderColor', 'outlineColor', 'fill', 'stroke', 'stopColor'])
const SVG_COLOR_PROPS = new Set(['fill', 'stroke', 'color', 'stopColor'])

const files = sourceFiles()
const exceptions = loadExceptions()
const violations = []

function add(rule, file, index, message, text = file.text) {
  violations.push({ rule: String(rule), file: file.rel, line: lineOf(text, index), message })
}

/** ¿El índice está dentro de `calc()`, `min()`, `max()` o `clamp()`? */
function insideMathFunction(value, index) {
  let depth = 0
  for (let i = index - 1; i >= 0; i -= 1) {
    const ch = value[i]
    if (ch === ')') depth += 1
    else if (ch === '(') {
      if (depth === 0) {
        const name = /([a-z-]+)$/i.exec(value.slice(0, i))?.[1]?.toLowerCase()
        if (name === 'calc' || name === 'min' || name === 'max' || name === 'clamp') return true
      } else depth -= 1
    }
  }
  return false
}

/** Literales de diseño de un valor: números o longitudes que no son `var(--cj-*)` ni lo admitido. */
export function designLiterals(value) {
  const v = value.replace(/var\(\s*--cj-[a-z0-9-]+\s*\)/gi, ' V ')
  const out = []
  const re = /(?<![\w-])(-?(?:\d+\.?\d*|\.\d+))([a-z%]*)/gi
  let m
  while ((m = re.exec(v))) {
    const [whole, num, unit] = m
    if (Number(num) === 0 && unit === '') continue
    if (Number(num) === 100 && unit === '%') continue
    if (unit === '' && insideMathFunction(v, m.index)) continue
    out.push(whole)
  }
  return out
}

function namedColorsIn(value) {
  const words = value.replace(/var\([^)]*\)/g, ' ').toLowerCase().match(/[a-z]+/g) ?? []
  return words.filter((w) => NAMED_COLORS.has(w))
}

/* ── CSS ── */
for (const file of files.filter((f) => f.rel.endsWith('.css'))) {
  const isTokens = file.rel === 'src/ui/tokens.css'
  const isSystem = file.rel === 'src/ui/system.css'
  const text = stripCssComments(file.text)
  const { rules, atRules } = parseCss(text)

  // Regla 2: sin !important en ningún .css, tokens.css incluido.
  for (const m of text.matchAll(IMPORTANT_RE)) add(2, file, m.index, '«!important»', text)

  if (!isTokens) {
    for (const rule of rules) {
      for (const decl of rule.decls) {
        // Regla 1: colores solo en tokens.css (y el acento en system.css).
        if (isSystem) {
          if (decl.prop !== '--cj-system-accent') add(1, file, decl.index, `system.css solo declara --cj-system-accent (declara ${decl.prop})`, text)
          continue
        }
        for (const m of decl.value.matchAll(HEX_RE)) add(1, file, decl.index, `color literal ${m[0]} en ${decl.prop}`, text)
        for (const m of decl.value.matchAll(COLOR_FN_RE)) add(1, file, decl.index, `función de color ${m[0]} en ${decl.prop}`, text)
        if (COLOR_PROP_RE.test(decl.prop)) {
          for (const name of namedColorsIn(decl.value)) add(1, file, decl.index, `nombre de color «${name}» en ${decl.prop}`, text)
        }
        // Regla 3: sin valores literales de diseño.
        if (DESIGN_PROP_RE.test(decl.prop)) {
          for (const literal of designLiterals(decl.value)) add(3, file, decl.index, `valor literal «${literal}» en ${decl.prop}`, text)
        }
        if (TIME_PROP_RE.test(decl.prop)) {
          for (const m of decl.value.matchAll(/(?<![\w-])\d*\.?\d+m?s\b/g)) add(3, file, decl.index, `duración literal «${m[0]}» en ${decl.prop}`, text)
        }
      }
      // Regla 4: clases definidas en CSS con prefijo cj- y BEM, sin tres dígitos seguidos.
      const selector = rule.selector.replace(/\[[^\]]*\]/g, ' ').replace(/"[^"]*"|'[^']*'/g, ' ')
      for (const m of selector.matchAll(/\.(-?[_a-zA-Z][\w-]*)/g)) {
        const name = m[1]
        if (!CLASS_RE.test(name) || /\d{3,}/.test(name)) add(4, file, rule.index, `clase «${name}» fuera de la convención cj- BEM`, text)
      }
    }
  }

  // Regla 3: @media de ancho solo con min-width y los cinco puntos de quiebre.
  for (const at of atRules.filter((a) => a.name === 'media')) {
    const prelude = at.prelude.replace(/^@media\s*/i, '')
    for (const query of prelude.split(',')) {
      for (const part of query.split(/\band\b/i)) {
        const cond = part.trim()
        if (!/width/i.test(cond)) continue
        const m = /^\(\s*min-width\s*:\s*([0-9.]+px)\s*\)$/i.exec(cond)
        if (!m || !MEDIA_WIDTHS.has(m[1])) add(3, file, at.index, `condición de @media no admitida «${cond}»`, text)
      }
    }
  }

  // Regla 9: sin URL absolutas en @import ni url(…).
  for (const at of atRules.filter((a) => a.name === 'import')) {
    if (/(?:https?:)?\/\//.test(at.prelude)) add(9, file, at.index, `@import con URL absoluta`, text)
  }
  for (const m of text.matchAll(/url\(\s*['"]?((?:https?:)?\/\/[^'")]*)/gi)) add(9, file, m.index, `url() absoluta ${m[1]}`, text)
}

/* ── TS y TSX ── */
for (const file of files.filter((f) => /\.tsx?$/.test(f.rel))) {
  const sf = parseTs(file)
  const clean = stripTsComments(sf)
  const inUi = file.rel.startsWith('src/ui/')
  const hrefRanges = []

  const visit = (node) => {
    // Importaciones: íconos solo de lucide-react; sin URL absolutas (regla 8 y 9).
    if ((ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) && node.moduleSpecifier && ts.isStringLiteral(node.moduleSpecifier)) {
      const spec = node.moduleSpecifier.text
      if (ICON_PACKAGE_RE.test(spec)) add(8, file, node.getStart(sf), `paquete de íconos no admitido «${spec}»`)
      if (/^(?:https?:)?\/\//.test(spec)) add(9, file, node.getStart(sf), `importación desde URL absoluta «${spec}»`)
    }
    if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword) {
      const arg = node.arguments[0]
      if (arg && ts.isStringLiteral(arg) && /^(?:https?:)?\/\//.test(arg.text)) add(9, file, node.getStart(sf), 'import() desde URL absoluta')
    }

    // Regla 3: setTimeout / setInterval con número literal fuera de ui/timing.ts.
    if (ts.isCallExpression(node) && file.rel !== 'src/ui/timing.ts') {
      const callee = node.expression
      const name = ts.isIdentifier(callee) ? callee.text : ts.isPropertyAccessExpression(callee) ? callee.name.text : ''
      if ((name === 'setTimeout' || name === 'setInterval') && node.arguments[1] && onlyNumericLiterals(node.arguments[1])) {
        add(3, file, node.getStart(sf), `${name} con un tiempo literal (use una constante de ui/timing.ts)`)
      }
    }

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) checkJsxElement(node)
    ts.forEachChild(node, visit)
  }

  function onlyNumericLiterals(expr) {
    if (ts.isNumericLiteral(expr)) return true
    if (ts.isParenthesizedExpression(expr)) return onlyNumericLiterals(expr.expression)
    if (ts.isPrefixUnaryExpression(expr)) return onlyNumericLiterals(expr.operand)
    if (ts.isBinaryExpression(expr)) return onlyNumericLiterals(expr.left) && onlyNumericLiterals(expr.right)
    return false
  }

  function attr(node, name) {
    return node.attributes.properties.find((p) => ts.isJsxAttribute(p) && p.name.getText(sf) === name)
  }

  function stringValue(attribute) {
    const init = attribute?.initializer
    if (!init) return null
    if (ts.isStringLiteral(init)) return init.text
    if (ts.isJsxExpression(init) && init.expression && (ts.isStringLiteral(init.expression) || ts.isNoSubstitutionTemplateLiteral(init.expression))) {
      return init.expression.text
    }
    return null
  }

  function checkJsxElement(node) {
    const tag = node.tagName.getText(sf)
    const start = node.getStart(sf)
    // Regla 7: type en <button>, alt en <img>, sin controles nativos fuera de ui/.
    if (tag === 'button' && !attr(node, 'type')) add(7, file, start, '<button> sin «type»')
    if (tag === 'img' && !attr(node, 'alt')) add(7, file, start, '<img> sin «alt»')
    if (!inUi && (tag === 'input' || tag === 'select' || tag === 'textarea')) add(7, file, start, `<${tag}> directo fuera de ui/ (use el control del kit)`)
    // Regla 8: sin <svg> en línea fuera de ui/.
    if (!inUi && tag === 'svg') add(8, file, start, '<svg> en línea fuera de ui/ (use lucide-react o el kit)')
    // Regla 9: sin URL absolutas en <link href> ni <script src>.
    if (tag === 'link' && /^(?:https?:)?\/\//.test(stringValue(attr(node, 'href')) ?? '')) add(9, file, start, '<link href> absoluto')
    if (tag === 'script' && /^(?:https?:)?\/\//.test(stringValue(attr(node, 'src')) ?? '')) add(9, file, start, '<script src> absoluto')

    for (const property of node.attributes.properties) {
      if (!ts.isJsxAttribute(property)) continue
      const name = property.name.getText(sf)
      if (name === 'href' && property.initializer) hrefRanges.push([property.initializer.getStart(sf), property.initializer.getEnd()])
      // Regla 1: nombres de color en props de color de SVG y gráficos.
      if (SVG_COLOR_PROPS.has(name)) {
        const value = stringValue(property)
        if (value && NAMED_COLORS.has(value.toLowerCase())) add(1, file, property.getStart(sf), `nombre de color «${value}» en ${name}`)
      }
      // Regla 5: objetos style con expresiones, o propiedades personalizadas.
      if (name === 'style' && property.initializer && ts.isJsxExpression(property.initializer)) {
        const expr = property.initializer.expression
        if (expr && ts.isObjectLiteralExpression(expr)) checkStyleObject(expr)
      }
    }
  }

  function checkStyleObject(object) {
    for (const prop of object.properties) {
      if (!ts.isPropertyAssignment(prop)) continue
      const key = ts.isStringLiteral(prop.name) || ts.isIdentifier(prop.name) ? prop.name.text : prop.name.getText(sf)
      if (key.startsWith('--')) continue
      const init = prop.initializer
      const literal =
        ts.isStringLiteral(init) ||
        ts.isNumericLiteral(init) ||
        ts.isNoSubstitutionTemplateLiteral(init) ||
        (ts.isPrefixUnaryExpression(init) && ts.isNumericLiteral(init.operand))
      if (literal) add(5, file, prop.getStart(sf), `style con valor literal en «${key}»`)
      if (ts.isStringLiteral(init) || ts.isNoSubstitutionTemplateLiteral(init)) {
        if (IMPORTANT_RE.test(init.text)) add(2, file, prop.getStart(sf), `«!important» en style.${key}`)
        IMPORTANT_RE.lastIndex = 0
        if (STYLE_COLOR_KEYS.has(key) && NAMED_COLORS.has(init.text.toLowerCase())) add(1, file, prop.getStart(sf), `nombre de color en style.${key}`)
      }
    }
  }

  visit(sf)

  // Regla 1: colores literales en TS/TSX (fuera de valores de href).
  for (const m of clean.matchAll(HEX_RE)) {
    if (hrefRanges.some(([a, b]) => m.index >= a && m.index < b)) continue
    add(1, file, m.index, `color literal ${m[0]}`)
  }
  for (const m of clean.matchAll(COLOR_FN_RE)) add(1, file, m.index, `función de color ${m[0]}`)
  for (const m of clean.matchAll(IMPORTANT_RE)) add(2, file, m.index, '«!important»')

  // Regla 8: caracteres rechazados.
  for (const m of clean.matchAll(/[\p{Extended_Pictographic}⋮←-⇿⌀-⏿■-➿⬀-⯿！-～]/gu)) {
    if (m[0] === '©' || m[0] === '®' || m[0] === '™') continue
    add(8, file, m.index, `carácter rechazado «${m[0]}» (U+${m[0].codePointAt(0).toString(16).toUpperCase().padStart(4, '0')})`)
  }

  // Regla 10: formateo solo en lib/format.ts; BigInt solo en lib/money.ts.
  if (file.rel !== 'src/lib/format.ts') {
    for (const m of clean.matchAll(/Intl\.NumberFormat|Intl\.DateTimeFormat|\.toLocaleString\(|\.toLocaleDateString\(|\.toLocaleTimeString\(|\.toFixed\(/g)) {
      add(10, file, m.index, `«${m[0]}» fuera de lib/format.ts`)
    }
  }
  if (file.rel !== 'src/lib/money.ts') {
    for (const m of clean.matchAll(/\bBigInt\(/g)) add(10, file, m.index, '«BigInt(» fuera de lib/money.ts')
  }
}

function violationsOf(...rules) {
  return unexcused(
    violations.filter((v) => rules.includes(v.rule)),
    exceptions,
  )
}

describe('CAJ-STD-UI-001 §14.2 · test estructural', () => {
  it('revisa archivos de src', () => {
    expect(files.length).toBeGreaterThan(50)
  })

  for (const [rule, title] of [
    ['1', 'regla 1: colores solo en tokens.css y system.css'],
    ['2', 'regla 2: sin !important'],
    ['3', 'regla 3: sin valores literales de diseño, @media y tiempos con nombre'],
    ['4', 'regla 4: clases cj- con BEM'],
    ['5', 'regla 5: objetos style con expresiones'],
    ['7', 'regla 7: type en botones, alt en imágenes y controles del kit'],
    ['8', 'regla 8: íconos de lucide-react y sin glifos rechazados'],
    ['9', 'regla 9: fuentes empaquetadas y sin URL absolutas'],
    ['10', 'regla 10: montos y fechas solo con lib/format.ts y lib/money.ts'],
  ]) {
    it(title, () => {
      const found = violationsOf(rule)
      expect(found, `\n${report(found)}\n`).toEqual([])
    })
  }

  it('regla 9: @fontsource-variable/inter es dependencia y el punto de entrada la importa', () => {
    const pkg = JSON.parse(readFileSync(join(FRONTEND, 'package.json'), 'utf8'))
    expect(pkg.dependencies?.['@fontsource-variable/inter']).toBeTruthy()
    const main = readFileSync(join(FRONTEND, 'src', 'main.tsx'), 'utf8')
    expect(main).toMatch(/import\s+['"]@fontsource-variable\/inter['"]/)
  })

  it('§14.1: index.html con #root, después #cj-layers, theme-init.js en <head> y sin código en línea', () => {
    const html = readFileSync(join(FRONTEND, 'index.html'), 'utf8')
    const root = html.indexOf('id="root"')
    const layers = html.indexOf('id="cj-layers"')
    expect(root).toBeGreaterThan(-1)
    expect(layers).toBeGreaterThan(root)
    const head = html.slice(0, html.indexOf('</head>'))
    // SGI: Comando se publica bajo /dev.comando/: Vite sustituye %BASE_URL% en la compilación.
    expect(head).toMatch(/<script (?:vite-ignore )?src="(?:\/|%BASE_URL%)theme-init\.js"><\/script>/)
    const stylesheet = head.search(/<link[^>]+rel="stylesheet"/)
    if (stylesheet > -1) expect(head.indexOf('theme-init.js')).toBeLessThan(stylesheet)
    // Sin scripts ni estilos en línea (CSP) ni URL absolutas en <link>/<script>.
    for (const m of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)) {
      expect(m[1], 'todo <script> carga un archivo').toMatch(/\bsrc=/)
      expect(m[2].trim()).toBe('')
    }
    expect(html).not.toMatch(/<style\b/i)
    expect(html).not.toMatch(/\sstyle=/i)
    expect(html).not.toMatch(/<(?:link|script)\b[^>]*(?:href|src)="(?:https?:)?\/\//i)
    expect(html).toMatch(/<title>SGI: Comando<\/title>/)
  })

  it('§0.5: las excepciones vigentes tienen motivo y fecha de revisión no vencida', () => {
    const today = todayIso()
    for (const e of exceptions) {
      expect(e.reason, `excepción sin motivo: ${JSON.stringify(e)}`).toBeTruthy()
      expect(e.reviewBy >= today, `excepción vencida: ${JSON.stringify(e)}`).toBe(true)
    }
  })
})

describe('designLiterals', () => {
  it('admite tokens, 0, 100 %, auto y multiplicadores en calc()', () => {
    expect(designLiterals('var(--cj-space-4) 0 auto')).toEqual([])
    expect(designLiterals('calc(-1 * var(--cj-border-width))')).toEqual([])
    expect(designLiterals('calc((var(--cj-target-min) - var(--cj-checkbox)) / 2)')).toEqual([])
    expect(designLiterals('100%')).toEqual([])
  })

  it('rechaza longitudes y números sueltos', () => {
    expect(designLiterals('8px')).toEqual(['8px'])
    expect(designLiterals('600')).toEqual(['600'])
    expect(designLiterals('calc(var(--cj-space-4) + 2px)')).toEqual(['2px'])
  })
})
