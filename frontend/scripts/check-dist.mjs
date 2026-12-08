/**
 * Comprobación posterior al build (`npm run build`): dist/ no tiene scripts ni estilos
 * en línea (la CSP de nginx solo admite 'self'), ni recursos `data:` en el CSS, ni URL
 * absolutas en <link>/<script>. Sale con código 1 si encuentra alguno.
 */
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const dist = fileURLToPath(new URL('../dist', import.meta.url))
const problems = []

function walk(dir) {
  return readdirSync(dir).flatMap((name) => {
    const full = join(dir, name)
    return statSync(full).isDirectory() ? walk(full) : [full]
  })
}

for (const file of walk(dist)) {
  const name = relative(dist, file)
  if (file.endsWith('.html')) {
    const html = readFileSync(file, 'utf8')
    for (const m of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)) {
      if (!/\bsrc=/.test(m[1]) || m[2].trim() !== '') problems.push(`${name}: <script> en línea`)
    }
    if (/<style\b/i.test(html)) problems.push(`${name}: <style> en línea`)
    if (/\sstyle=/i.test(html)) problems.push(`${name}: atributo style`)
    if (/\son[a-z]+=/i.test(html)) problems.push(`${name}: manejador de evento en línea`)
    if (/<(?:link|script)\b[^>]*(?:href|src)="(?:https?:)?\/\//i.test(html)) problems.push(`${name}: URL absoluta en <link>/<script>`)
    if (!/id="cj-layers"/.test(html)) problems.push(`${name}: falta #cj-layers`)
  }
  if (file.endsWith('.css') && /url\(\s*['"]?data:/i.test(readFileSync(file, 'utf8'))) problems.push(`${name}: recurso data: en el CSS`)
  if (file.endsWith('.js') && /data:audio\//i.test(readFileSync(file, 'utf8'))) problems.push(`${name}: audio incrustado como data: incompatible con la CSP`)
}

if (problems.length > 0) {
  console.error(`dist/ no cumple la política de contenido:\n${problems.map((p) => `  - ${p}`).join('\n')}`)
  process.exit(1)
}
console.log('dist/: sin scripts ni estilos en línea.')
