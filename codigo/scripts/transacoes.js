import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { pathToFileURL } from 'node:url';

export function reconstruct(directory) {
  const transactions = new Map();
  const warnings = [];
  if (!existsSync(directory)) return { transactions: [], warnings: [`Diretório ausente: ${directory}`] };
  for (const name of readdirSync(directory).filter(n => /^eventos-agencia-.*\.jsonl$/.test(n)).sort()) {
    const lines = readFileSync(join(directory, name), 'utf8').split(/\r?\n/);
    for (let index = 0; index < lines.length; index++) {
      if (!lines[index].trim()) continue;
      let event;
      try { event = JSON.parse(lines[index]); }
      catch { warnings.push(`${name}:${index + 1}: JSON incompleto/inválido ignorado`); continue; }
      const type = event.type ?? event.tipo ?? '';
      if (!/2PC|TWOPC|PREPAR|COMMIT|ABORT|COORDEN/.test(type)) continue;
      let details = event.details ?? event.detalhes ?? {};
      if (typeof details === 'string') {
        try { details = JSON.parse(details); } catch { /* A legacy log can have free-form details. */ }
      }
      const txId = event.txId ?? details?.txId ??
        (typeof details === 'string' ? details.match(/(?:txId|transacao|transaction)[=: ]+([a-f\d-]{36})/i)?.[1] : null);
      if (!txId) continue;
      const entry = transactions.get(txId) ?? { txId, events: [] };
      entry.events.push({ ...event, type, details, agencyId: event.agencyId ?? event.agencia,
        wallClock: event.wallClock ?? event.horaParede ?? '' });
      transactions.set(txId, entry);
    }
  }
  for (const tx of transactions.values()) {
    // Wall-clock order is presentation only; vector timestamps retain causal information.
    tx.events.sort((a,b) => String(a.wallClock).localeCompare(String(b.wallClock)));
    const decisions = new Set(tx.events.map(e => e.details?.decisao ?? e.details?.decision ??
      (typeof e.details === 'string' ? e.details.match(/decisao=(COMMIT|ABORT)/)?.[1] : null))
      .filter(d => d === 'COMMIT' || d === 'ABORT'));
    tx.decisions = [...decisions];
    tx.contradictory = decisions.size > 1;
  }
  return { transactions: [...transactions.values()], warnings };
}

export async function queryAgencies() {
  const token = process.env.TOKEN_INTERNO ?? process.env.INTERNAL_API_KEY;
  if (!token) throw new Error('Defina TOKEN_INTERNO ou INTERNAL_API_KEY no ambiente.');
  const urls = (process.env.AGENCY_URLS ?? 'http://localhost:8581,http://localhost:8582,http://localhost:8583').split(',');
  for (const [id, url] of urls.entries()) {
    console.log(`\n=== Agência ${id}: ${url} ===`);
    try {
      const response = await fetch(`${url.trim()}/2pc/transacoes`, {
        headers: { 'x-token-interno': token }, signal: AbortSignal.timeout(3000),
      });
      if (!response.ok) { console.log(`HTTP ${response.status}`); continue; }
      const rows = await response.json();
      console.log(JSON.stringify(rows, null, 2));
    } catch { console.log('Agência indisponível ou timeout.'); }
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href && (!process.argv[2] || process.argv[2] === '--live')) {
  try { await queryAgencies(); } catch (error) { console.error(error.message); process.exitCode = 1; }
} else if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const result = reconstruct(resolve(process.argv[2] ?? 'data'));
  console.log('=== Transações 2PC (registros observados; logs não substituem estado persistido) ===');
  for (const warning of result.warnings) console.warn(warning);
  for (const tx of result.transactions) {
    console.log(`\nTX ${tx.txId}${tx.contradictory ? ' | ALERTA: decisões contraditórias nos logs' : ''}`);
    for (const event of tx.events) {
      console.log(`${event.wallClock} | Agência ${event.agencyId} | ${event.type} | vetor=${JSON.stringify(event.timestampVetorial ?? event.vetor)} | ${JSON.stringify(event.details)}`);
    }
  }
  if (!result.transactions.length) console.log('Nenhuma transação 2PC encontrada.');
  if (result.transactions.some(tx => tx.contradictory)) process.exitCode = 2;
}
