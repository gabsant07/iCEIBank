import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { reconstruct } from './transacoes.js';

test('reconstrói transações e sinaliza registros truncados sem fabricar decisão', () => {
  const directory = mkdtempSync(join(tmpdir(), 'iceibank-transacoes-'));
  try {
    const first = { type:'2PC_PREPARED', agencyId:0, wallClock:'2026-12-06T10:00:00Z', details:{txId:'tx-a'} };
    const second = { type:'2PC_DECISION', agencyId:2, wallClock:'2026-12-06T10:00:01Z', details:JSON.stringify({txId:'tx-a',decisao:'COMMIT'}) };
    writeFileSync(join(directory,'eventos-agencia-0.jsonl'), `${JSON.stringify(first)}\n{"incomplete"`);
    writeFileSync(join(directory,'eventos-agencia-2.jsonl'), `${JSON.stringify(second)}\n`);
    const result = reconstruct(directory);
    assert.equal(result.transactions.length, 1);
    assert.equal(result.transactions[0].events.length, 2);
    assert.deepEqual(result.transactions[0].decisions, ['COMMIT']);
    assert.equal(result.warnings.length, 1);
    assert.equal(result.transactions[0].contradictory, false);
  } finally { rmSync(directory, {recursive:true}); }
});
