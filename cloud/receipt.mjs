import { createHash } from 'node:crypto';

export function receipt(value) {
  const event = typeof value === 'string' ? JSON.parse(value) : value;
  // Java long and decimal values must survive JSON without IEEE-754 rounding.
  const account = value => typeof value === 'string'
    ? /^\d+$/.test(value) && BigInt(value) <= 9223372036854775807n
    : Number.isSafeInteger(value) && value >= 0;
  const amount = value => typeof value === 'string'
    ? /^\d+(?:\.\d{1,2})?$/.test(value) && /[1-9]/.test(value)
    : typeof value === 'number' && Number.isFinite(value) && value > 0;
  if (!event || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(event.txId ?? '')
      || !['COMMIT', 'ABORT'].includes(event.resultado)
      || !account(event.idOrigem) || !account(event.idDestino)
      || !Number.isInteger(event.coordenador) || event.coordenador < 0 || event.coordenador > 2
      || !amount(event.valor)
      || !Number.isFinite(Date.parse(event.decididaEm))) throw new Error('Invalid coordinator decision');
  const normalized = {
    txId: event.txId.toLowerCase(), resultado: event.resultado, idOrigem: event.idOrigem,
    idDestino: event.idDestino, valor: event.valor, coordenador: event.coordenador, decididaEm: event.decididaEm,
  };
  const body = JSON.stringify(normalized);
  return { event: normalized, body, hash: createHash('sha256').update(body).digest('hex') };
}

export function generator({ lookup, putObject, putMetadata }) {
  return async ({ Records = [] }) => {
    const batchItemFailures = [];
    for (const record of Records) {
      try {
        const envelope = JSON.parse(record.body);
        const { event, body, hash } = receipt(envelope.Type === 'Notification' ? envelope.Message : envelope);
        const previous = await lookup(event.txId);
        if (previous) {
          if (previous.hash !== hash) throw new Error('Conflicting decision for existing transaction');
          continue;
        }
        const key = `comprovantes/${event.txId}.json`;
        // Put is conditional: a duplicate cannot overwrite the original receipt.
        await putObject(key, body, hash);
        await putMetadata({ ...event, key, hash });
      } catch {
        batchItemFailures.push({ itemIdentifier: record.messageId });
      }
    }
    return { batchItemFailures };
  };
}

export function consulter({ lookup, getObject }) {
  return async (request) => {
    const headers = { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' };
    const response = (statusCode, body) => ({ statusCode, headers, body: JSON.stringify(body) });
    const txId = request.pathParameters?.txId;
    if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(txId ?? ''))
      return response(400, { message: 'Identificador inválido' });
    try {
      const item = await lookup(txId.toLowerCase());
      if (!item) return response(404, { message: 'Comprovante ainda não disponível' });
      return response(200, { ...item, comprovante: JSON.parse(await getObject(item.key)) });
    } catch {
      return response(503, { message: 'Consulta de comprovante temporariamente indisponível' });
    }
  };
}
