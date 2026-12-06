import test from 'node:test';
import assert from 'node:assert/strict';
import { generator, consulter, receipt } from '../receipt.mjs';

const txId = '11111111-1111-4111-8111-111111111111';
const event = { txId, resultado: 'COMMIT', idOrigem: 3, idDestino: 4, valor: 25, coordenador: 2, decididaEm: '2026-12-06T10:00:00Z' };
const message = (value, messageId = '1') => ({ messageId, body: JSON.stringify({ Type: 'Notification', Message: JSON.stringify(value) }) });

test('Java long and decimal strings retain exact values', () => {
  const precise = receipt({ ...event, idOrigem: '9223372036854775807', idDestino: '4', valor: '9999999999999999.99' });
  assert.equal(JSON.parse(precise.body).idOrigem, '9223372036854775807');
  assert.equal(JSON.parse(precise.body).valor, '9999999999999999.99');
  assert.throws(() => receipt({ ...event, idOrigem: 9223372036854775807 }));
  assert.throws(() => receipt({ ...event, valor: '0.00' }));
});

test('SNS envelope to S3 and metadata, retry after metadata outage, duplicate is harmless', async () => {
  const metadata = new Map();
  const objects = new Map();
  let fail = true;
  let puts = 0;
  const handler = generator({
    lookup: async (id) => metadata.get(id),
    putObject: async (key, body) => { objects.set(key, body); puts++; },
    putMetadata: async (item) => { if (fail) throw Error('database unavailable'); metadata.set(item.txId, item); },
  });
  assert.deepEqual(await handler({ Records: [message(event)] }), { batchItemFailures: [{ itemIdentifier: '1' }] });
  fail = false;
  assert.deepEqual(await handler({ Records: [message(event)] }), { batchItemFailures: [] });
  assert.deepEqual(await handler({ Records: [message(event)] }), { batchItemFailures: [] });
  assert.equal(objects.size, 1);
  assert.equal(metadata.size, 1);
  assert.equal(puts, 2);
  assert.equal(metadata.get(txId).resultado, 'COMMIT');
  assert.deepEqual(await handler({ Records: [message({ ...event, resultado: 'ABORT' }, 'collision')] }),
    { batchItemFailures: [{ itemIdentifier: 'collision' }] });
});

test('partial batch reports only bad record and supports ABORT', async () => {
  const saved = [];
  const handler = generator({ lookup: async () => null, putObject: async () => {}, putMetadata: async item => saved.push(item) });
  assert.deepEqual(await handler({ Records: [{ messageId: 'bad', body: 'invalid' }, message({ ...event, resultado: 'ABORT' }, 'good')] }),
    { batchItemFailures: [{ itemIdentifier: 'bad' }] });
  assert.equal(saved[0].resultado, 'ABORT');
});

test('receipt API returns real 404 while pending, JSON when present and 503 on storage failure', async () => {
  const handler = consulter({ lookup: async id => id === txId ? { key: 'receipt', txId } : null, getObject: async () => JSON.stringify(event) });
  assert.equal((await handler({ pathParameters: { txId: '22222222-2222-4222-8222-222222222222' } })).statusCode, 404);
  const result = await handler({ pathParameters: { txId } });
  assert.equal(result.statusCode, 200);
  assert.equal(JSON.parse(result.body).comprovante.txId, txId);
  assert.equal((await handler({ pathParameters: { txId: 'nope' } })).statusCode, 400);
  const unavailable = consulter({ lookup: async () => { throw Error(); } });
  assert.equal((await unavailable({ pathParameters: { txId } })).statusCode, 503);
});
