import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const source = await readFile(new URL('../src/communication/recipientSelection.ts', import.meta.url), 'utf8');
const compiled = ts.transpileModule(source, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext } }).outputText;
const { searchRecipients, recipientPage, toggleRecipients, recipientTarget } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);
const recipients = Array.from({ length: 23 }, (_, i) => ({ employeeId: String(i + 1), fullName: i === 0 ? 'José Álvarez' : `Agente ${i + 1}`, role: 'Agente de Seguridad', pointName: i < 12 ? 'Garita Norte' : 'Acceso Sur', postName: 'Guardia', coordinationPostName: null }));

test('pagination shows 10 at a time, clamps pages, and handles an empty search', () => {
  assert.deepEqual([1, 2, 3].map(page => recipientPage(recipients, page).items.length), [10, 10, 3]);
  assert.equal(recipientPage(recipients, 99).page, 3);
  assert.equal(recipientPage(recipients, 3).start, 21);
  assert.equal(recipientPage(recipients, 3).end, 23);
  assert.deepEqual(recipientPage([], 9), { items: [], page: 1, pages: 1, start: 0, end: 0 });
});
test('search ignores accents and case and searches location and role', () => {
  assert.equal(searchRecipients(recipients, ' JOSE alvarez ')[0].employeeId, '1');
  assert.equal(searchRecipients(recipients, 'norte seguridad').length, 12);
  assert.equal(searchRecipients(recipients, 'unknown').length, 0);
});
test('select all applies to every search result across pages and preserves other selections', () => {
  const matches = searchRecipients(recipients, 'norte').map(item => item.employeeId);
  const selected = toggleRecipients(['23'], matches, true);
  assert.equal(selected.length, 13);
  assert.ok(selected.includes('11'));
  assert.deepEqual(toggleRecipients(selected, matches, false), ['23']);
  assert.equal(toggleRecipients(selected, ['1'], true).length, 13);
});
test('filtered sends contain only selected eligible employees, including other pages', () => {
  assert.deepEqual(recipientTarget('FILTER', recipients, ['1', '12', '23', 'stale-id']), { target: 'AGENTS', employeeIds: ['1', '12', '23'] });
  assert.deepEqual(recipientTarget('FILTER', recipients, []), { target: 'AGENTS', employeeIds: [] });
  assert.deepEqual(recipientTarget('ALL', recipients, ['1']), { target: 'ALL' });
});
