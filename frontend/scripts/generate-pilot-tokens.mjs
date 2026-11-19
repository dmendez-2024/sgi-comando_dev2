import {createHash} from 'node:crypto';
import {readFileSync} from 'node:fs';

const canonical = new URL('../src/ui/tokens.css', import.meta.url);
const bytes = readFileSync(canonical);
const expected = '0d0e6ed56abfb792cdf2247cb75bcea23a20e2c4f62c865529b139cb6b8e10b9';
if (createHash('sha256').update(bytes).digest('hex') !== expected) {
  throw new Error('tokens.css debe conservar la copia canónica CAJ-STD-UI-001 v1.1');
}

console.log('Tokens canónicos verificados');
