import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';

const calls = [];
const transport = {
  ApiError: class ApiError extends Error { constructor(status, body) { super(body); this.status = status; this.body = body; } },
  request: async (path, init) => { calls.push({ path, init }); return {}; },
  binaryRequest: async path => { calls.push({ path }); return new Blob(['file']); },
  multipartRequest: async (path, form, opts) => { calls.push({ path, form, opts }); return []; },
};
globalThis.__communicationTestTransport = transport;
const errorsSource = (await readFile(new URL('../src/lib/errors.ts', import.meta.url), 'utf8'))
  .replace("import {ApiError} from '../api';", 'const { ApiError } = globalThis.__communicationTestTransport;');
globalThis.__communicationErrors = await import(`data:text/javascript;base64,${Buffer.from(ts.transpileModule(errorsSource, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext } }).outputText).toString('base64')}`);
const source = (await readFile(new URL('../src/communication/communicationApi.ts', import.meta.url), 'utf8'))
  .replace("import { ApiError, binaryRequest, multipartRequest, request } from '../api';", 'const { ApiError, binaryRequest, multipartRequest, request } = globalThis.__communicationTestTransport;')
  .replace("import {errorMessage as describeError} from '../lib/errors';", 'const { errorMessage: describeError } = globalThis.__communicationErrors;');
const compiled = ts.transpileModule(source, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext } }).outputText;
const { communicationApi: api, communicationError } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

test('filters omit empty values and encode search and cursor safely', async () => {
  await api.conversations({ companyId: 'company', clientId: '', pointId: 'point', from: '2026-11-17' }, 'José & Ana', '123_id');
  const url = new URL(calls.at(-1).path, 'http://localhost');
  assert.equal(url.pathname, '/api/communication/conversations');
  assert.equal(url.searchParams.get('q'), 'José & Ana');
  assert.equal(url.searchParams.get('cursor'), '123_id');
  assert.equal(url.searchParams.has('clientId'), false);
  assert.equal(url.searchParams.get('limit'), '10');
});

test('bulk and chat retries preserve the supplied idempotency key', async () => {
  const body = { clientRequestId: 'same-key', companyId: 'company', target: 'AGENTS', employeeIds: ['employee'], mode: 'ONE_WAY', text: 'Hola', attachmentIds: [] };
  await api.send(body);
  await api.send(body);
  for (const call of calls.slice(-2)) {
    assert.equal(call.init.headers['Idempotency-Key'], 'same-key');
    assert.deepEqual(JSON.parse(call.init.body), body);
  }
  await api.write('conversation', { clientRequestId: 'chat-key', text: 'Hola', attachmentIds: [] });
  assert.equal(calls.at(-1).init.headers['Idempotency-Key'], 'chat-key');
  assert.equal(calls.at(-1).path, '/api/communication/conversations/conversation/messages');
});

test('upload uses metadata, sha256, stable file ids and multipart idempotency', async () => {
  const file = new File(['abc'], 'reporte.pdf', { type: 'application/pdf' });
  await api.upload('company', [file], 'batch-id', ['attachment-id']);
  const call = calls.at(-1);
  assert.equal(call.opts.idempotencyKey, 'batch-id');
  assert.deepEqual(JSON.parse(call.form.get('metadata')), { companyId: 'company', uploadBatchId: 'batch-id', items: [{ clientAttachmentId: 'attachment-id', originalName: 'reporte.pdf', sha256: 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad' }] });
  assert.equal(call.form.get('files').name, 'attachment-id.pdf');
});

test('downloads, read receipts and close use the authenticated transport paths', async () => {
  await api.content('attachment');
  assert.equal(calls.at(-1).path, '/api/communication/attachments/attachment/content?download=true');
  await api.read('conversation', 'last-message');
  assert.deepEqual(JSON.parse(calls.at(-1).init.body), { upTo: 'last-message' });
  await api.close('conversation');
  assert.equal(calls.at(-1).path, '/api/communication/conversations/conversation/close');
});

test('unavailable environments and denied access produce actionable messages', () => {
  assert.match(communicationError(new transport.ApiError(404, '')), /no está disponible/);
  assert.match(communicationError(new transport.ApiError(403, '')), /perfil/);
  assert.equal(communicationError(new transport.ApiError(400, '{"message":"Límite excedido"}')), 'No se pudo completar la operación. Límite excedido.');
});

test('optional company: recipients, conversations, summary and upload omit companyId', async () => {
  await api.recipients({ companyId: '' }, undefined, 'ALL');
  assert.equal(new URL(calls.at(-1).path, 'http://localhost').searchParams.has('companyId'), false);
  await api.conversations({}, '', undefined);
  assert.equal(new URL(calls.at(-1).path, 'http://localhost').searchParams.has('companyId'), false);
  await api.summary({ from: '2026-11-01' });
  assert.equal(new URL(calls.at(-1).path, 'http://localhost').pathname, '/api/communication/summary');
  await api.upload(undefined, [new File(['x'], 'foto.png', { type: 'image/png' })], 'batch', ['id']);
  assert.equal('companyId' in JSON.parse(calls.at(-1).form.get('metadata')), false);
});

test('photos are fetched with the authenticated transport using the backend photoUrl', async () => {
  await api.photo('/api/communication/employees/employee/photo');
  assert.equal(calls.at(-1).path, '/api/communication/employees/employee/photo');
});

test('only allowed send modes are offered, two-way first', async () => {
  const { sendModes } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);
  assert.deepEqual(sendModes({ canSendOneWay: false, allowedModes: ['TWO_WAY'] }), ['TWO_WAY']);
  assert.deepEqual(sendModes({ canSendOneWay: true, allowedModes: ['TWO_WAY', 'ONE_WAY'] }), ['TWO_WAY', 'ONE_WAY']);
  assert.deepEqual(sendModes({}), ['TWO_WAY', 'ONE_WAY'], 'backend anterior sin la bandera');
  assert.deepEqual(sendModes({ canSendOneWay: false }), ['TWO_WAY']);
});

test('avatar initials come from the full name, not from "Apellido. I • Cargo"', async () => {
  const { initials } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);
  assert.equal(initials('Bailon Leon Jhonny Ramon'), 'BL');
  assert.equal(initials('Bailon. J • Agente de Seguridad'), 'BJ');
  assert.equal(initials(''), '');
});

test('the one-way 403 shows the backend reason', () => {
  assert.equal(communicationError(new transport.ApiError(403, '{"code":"ONE_WAY_NOT_ALLOWED","message":"Solo Presidencia y Gerencia General pueden enviar mensajes unidireccionales."}')),
    'Solo Presidencia y Gerencia General pueden enviar mensajes unidireccionales.');
});
