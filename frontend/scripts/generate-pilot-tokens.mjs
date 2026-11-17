import {createHash} from 'node:crypto';
import {readFileSync, writeFileSync} from 'node:fs';

const canonical = new URL('../src/ui/tokens.css', import.meta.url);
const output = new URL('../src/ui/pilot-tokens.css', import.meta.url);
const bytes = readFileSync(canonical);
const expected = '0d0e6ed56abfb792cdf2247cb75bcea23a20e2c4f62c865529b139cb6b8e10b9';
if (createHash('sha256').update(bytes).digest('hex') !== expected) {
  throw new Error('tokens.css debe conservar la copia canónica CAJ-STD-UI-001 v1.1');
}

// Adaptador temporal: no cargar :root ni activar el tema en módulos no migrados.
// Extraer bloques balanceados conserva las declaraciones del archivo original.
const source = bytes.toString('utf8').replace(/\/\*[\s\S]*?\*\//g, '');
function block(selector) {
  const start = source.indexOf(selector);
  if (start < 0) throw new Error(`Falta bloque canónico: ${selector}`);
  const opening = source.indexOf('{', start);
  let depth = 1;
  let end = opening + 1;
  while (depth && end < source.length) {
    if (source[end] === '{') depth++;
    if (source[end] === '}') depth--;
    end++;
  }
  if (depth) throw new Error('Bloque de tokens incompleto');
  return source.slice(start, end).replaceAll(':root', '.cj-pilot').trim();
}
const generated = '/* Generado desde tokens.css canónico. No editar. Tema claro, solo piloto. */\n'
  + [block(':root {'), block('@media (min-width: 1024px)'),
    block('@media (prefers-reduced-motion: reduce)')].join('\n\n') + '\n';
if (process.argv.includes('--check')) {
  if (readFileSync(output, 'utf8') !== generated) throw new Error('Regenerar pilot-tokens.css');
  console.log('Tokens canónicos y adaptador del piloto verificados');
} else {
  writeFileSync(output, generated);
}
