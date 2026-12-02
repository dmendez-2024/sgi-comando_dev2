/**
 * Utilidades del test estructural (CAJ-STD-UI-001 §14.2, §14.4): lectura de archivos,
 * comentarios fuera, un analizador CSS mínimo y las excepciones de ui-exceptions.json.
 */
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import ts from 'typescript'

export const FRONTEND = fileURLToPath(new URL('..', import.meta.url))
export const SRC = join(FRONTEND, 'src')

export function rel(file) {
  return relative(FRONTEND, file).split(sep).join('/')
}

export function walk(dir) {
  const out = []
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    if (statSync(full).isDirectory()) out.push(...walk(full))
    else out.push(full)
  }
  return out
}

/** `frontend/src/**\/*.{css,ts,tsx}` sin `**\/*.test.*` (§14.2). */
export function sourceFiles() {
  return walk(SRC)
    .filter((f) => /\.(css|ts|tsx)$/.test(f) && !/\.test\./.test(f) && !f.endsWith('.d.ts'))
    .map((f) => ({ path: f, rel: rel(f), text: readFileSync(f, 'utf8') }))
}

export function lineOf(text, index) {
  let line = 1
  for (let i = 0; i < index && i < text.length; i += 1) if (text.charCodeAt(i) === 10) line += 1
  return line
}

/** Reemplaza un rango por espacios conservando los saltos de línea (y así las líneas). */
function blank(text, start, end) {
  return text.slice(0, start) + text.slice(start, end).replace(/[^\n]/g, ' ') + text.slice(end)
}

export function stripCssComments(text) {
  let out = text
  const re = /\/\*[\s\S]*?\*\//g
  let m
  while ((m = re.exec(text))) out = blank(out, m.index, m.index + m[0].length)
  return out
}

export function parseTs(file) {
  const kind = file.rel.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS
  return ts.createSourceFile(file.rel, file.text, ts.ScriptTarget.Latest, true, kind)
}

/** Texto del archivo TS/TSX sin comentarios (los rangos de comentario quedan en blanco). */
export function stripTsComments(sourceFile) {
  const text = sourceFile.text
  const ranges = new Map()
  const visit = (node) => {
    if (node.kind !== ts.SyntaxKind.JsxText) {
      for (const r of ts.getLeadingCommentRanges(text, node.pos) ?? []) ranges.set(r.pos, r.end)
      for (const r of ts.getTrailingCommentRanges(text, node.end) ?? []) ranges.set(r.pos, r.end)
    }
    for (const child of node.getChildren(sourceFile)) visit(child)
  }
  visit(sourceFile)
  let out = text
  for (const [start, end] of ranges) out = blank(out, start, end)
  return out
}

/* ── CSS mínimo: reglas, declaraciones y @-reglas ── */

const GROUP_AT_RULES = new Set(['media', 'supports', 'layer', 'container', 'document'])

/**
 * Devuelve `{ rules: [{ selector, decls: [{ prop, value, index }], index }], atRules: [{ name, prelude, index }] }`.
 * `@keyframes` entra como reglas cuyo selector es el paso (`from`, `50%`).
 */
export function parseCss(text) {
  const rules = []
  const atRules = []
  let i = 0

  function readBlock(start) {
    // Devuelve el índice del `}` que cierra el bloque que empieza en `start` (después de `{`).
    let depth = 1
    let j = start
    while (j < text.length && depth > 0) {
      const ch = text[j]
      if (ch === '"' || ch === "'") {
        const close = text.indexOf(ch, j + 1)
        j = close === -1 ? text.length : close + 1
        continue
      }
      if (ch === '{') depth += 1
      else if (ch === '}') depth -= 1
      j += 1
    }
    return j - 1
  }

  function parseDecls(body, offset) {
    const decls = []
    let depth = 0
    let startDecl = 0
    for (let k = 0; k <= body.length; k += 1) {
      const ch = body[k]
      if (ch === '(') depth += 1
      else if (ch === ')') depth -= 1
      if ((ch === ';' && depth === 0) || k === body.length) {
        const chunk = body.slice(startDecl, k)
        const colon = chunk.indexOf(':')
        if (colon > 0) {
          const prop = chunk.slice(0, colon).trim().toLowerCase()
          const value = chunk.slice(colon + 1).trim()
          if (prop) decls.push({ prop, value, index: offset + startDecl + (chunk.length - chunk.trimStart().length) })
        }
        startDecl = k + 1
      }
    }
    return decls
  }

  function parseRange(from, to) {
    let buffer = ''
    let bufferStart = from
    let k = from
    while (k < to) {
      const ch = text[k]
      if (ch === '{') {
        const prelude = buffer.trim()
        const close = readBlock(k + 1)
        const index = bufferStart + (buffer.length - buffer.trimStart().length)
        if (prelude.startsWith('@')) {
          const name = /^@([a-z-]+)/i.exec(prelude)?.[1]?.toLowerCase() ?? ''
          atRules.push({ name, prelude, index })
          if (GROUP_AT_RULES.has(name) || name.endsWith('keyframes')) parseRange(k + 1, close)
          else rules.push({ selector: prelude, decls: parseDecls(text.slice(k + 1, close), k + 1), index })
        } else {
          rules.push({ selector: prelude, decls: parseDecls(text.slice(k + 1, close), k + 1), index })
        }
        k = close + 1
        buffer = ''
        bufferStart = k
        continue
      }
      if (ch === ';' && buffer.trim().startsWith('@')) {
        const prelude = buffer.trim()
        const index = bufferStart + (buffer.length - buffer.trimStart().length)
        atRules.push({ name: /^@([a-z-]+)/i.exec(prelude)?.[1]?.toLowerCase() ?? '', prelude, index })
        buffer = ''
        bufferStart = k + 1
        k += 1
        continue
      }
      if (buffer === '') bufferStart = k
      buffer += ch
      k += 1
    }
  }

  parseRange(0, text.length)
  return { rules, atRules }
}

/* ── Excepciones (§0.5) ── */

export function loadExceptions() {
  const data = JSON.parse(readFileSync(join(FRONTEND, 'tests', 'ui-exceptions.json'), 'utf8'))
  return Array.isArray(data.exceptions) ? data.exceptions : []
}

/** Hoy en ISO (`YYYY-MM-DD`). */
export function todayIso() {
  return new Date().toISOString().slice(0, 10)
}

/**
 * Filtra las infracciones cubiertas por una excepción vigente: misma regla, mismo
 * archivo y, si la excepción trae `match`, ese texto en el mensaje.
 */
export function unexcused(violations, exceptions, today = todayIso()) {
  return violations.filter(
    (v) =>
      !exceptions.some(
        (e) => String(e.rule) === String(v.rule) && e.file === v.file && (!e.match || v.message.includes(e.match)) && e.reviewBy >= today,
      ),
  )
}

export function report(violations) {
  return violations.map((v) => `  [regla ${v.rule}] ${v.file}:${v.line} ${v.message}`).join('\n')
}
