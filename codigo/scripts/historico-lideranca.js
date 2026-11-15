const { existsSync, readFileSync } = require('node:fs');
const { resolve } = require('node:path');

const directory = resolve(process.argv[2] || resolve(__dirname, '../data'));
const leadership = new Set([
  'ELEICAO_INICIADA', 'ELEICAO_RECEBIDA', 'TORNOU_LIDER',
  'LIDER_ANUNCIADO', 'LIDER_NAO_RESPONDEU',
]);
const events = [];
for (let agency = 0; agency < 3; agency++) {
  const file = resolve(directory, `eventos-agencia-${agency}.jsonl`);
  if (!existsSync(file)) {
    console.error(`Log ausente: ${file}`);
    continue;
  }
  const lines = readFileSync(file, 'utf8').split(/\r?\n/);
  for (const [index, line] of lines.entries()) {
    if (!line.trim()) continue;
    try {
      const event = JSON.parse(line);
      if (leadership.has(event.type) && Number.isFinite(Date.parse(event.wallClock))) events.push(event);
    } catch (error) {
      console.error(`${file}:${index + 1}: linha ignorada (${error.message})`);
    }
  }
}

// Java Instant emits an optional fraction with up to nine digits.
const nanos = instant => (instant.match(/\.(\d+)Z$/)?.[1] || '').padEnd(9, '0');
events.sort((a, b) => Date.parse(a.wallClock) - Date.parse(b.wallClock)
  || nanos(a.wallClock).localeCompare(nanos(b.wallClock)) || a.agencyId - b.agencyId);

console.log('=== Eventos Bully (hora de parede; declarações não garantem consenso) ===');
for (const event of events) {
  console.log(`${event.wallClock} | Agência ${event.agencyId} | ${event.type} | [${event.timestampVetorial}] | ${event.details}`);
}
console.log('=== Declarações de liderança e falhas detectadas ===');
for (const event of events) {
  if (event.type === 'TORNOU_LIDER') console.log(`${event.wallClock} | líder declarada: ${event.agencyId}`);
  if (event.type === 'LIDER_NAO_RESPONDEU') console.log(`${event.wallClock} | queda detectada pela agência ${event.agencyId}: ${event.details}`);
}
if (!events.length) console.log('Nenhum evento de liderança encontrado.');
