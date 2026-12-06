import { build } from 'esbuild';
import { zipSync, strToU8 } from 'fflate';
import { mkdir, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

await mkdir(new URL('../serverless/build/', import.meta.url), { recursive: true });
for (const name of ['gerar-comprovante', 'consultar-comprovante']) {
  const result = await build({ entryPoints: [fileURLToPath(new URL(`./${name}.mjs`, import.meta.url))],
    platform: 'node', target: 'node22', bundle: true, format: 'cjs', write: false });
  await writeFile(new URL(`../serverless/build/${name}.zip`, import.meta.url), zipSync({ 'index.js': strToU8(result.outputFiles[0].text) }));
}
