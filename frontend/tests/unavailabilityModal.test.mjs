/**
 * TurnoShift — Verificación de conversión local en UnavailabilityModal
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_UnavailabilityModal.mjs');

const assetAndCssShim = {
  name: 'asset-css-shim',
  setup(build) {
    build.onResolve({ filter: /\.(css|png|jpg|svg)$/ }, args => ({ path: args.path, namespace: 'shim' }));
    build.onLoad({ filter: /.*/, namespace: 'shim' }, () => ({ contents: 'export default "";', loader: 'js' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/unavailabilities/UnavailabilityModal.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [assetAndCssShim]
});

const { formatLocalIntervalEquivalence } = await import('./.tmp_UnavailabilityModal.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('formatLocalIntervalEquivalence convierte intervalo UTC que cruza medianoche en America/Lima', () => {
  // 2026-11-29T04:28Z -> 2026-11-28 23:28 en America/Lima (-05:00)
  // 2026-11-29T06:28Z -> 2026-11-29 01:28 en America/Lima (-05:00)
  const result = formatLocalIntervalEquivalence('2026-11-29T04:28', '2026-11-29T06:28', 'America/Lima');
  assert.equal(result, 'Hora local (America/Lima) · sáb. 28 nov., 23:28 → dom. 29 nov., 01:28');
});

test('formatLocalIntervalEquivalence retorna null si falta una fecha u hora', () => {
  assert.equal(formatLocalIntervalEquivalence('', '2026-11-29T06:28', 'America/Lima'), null);
});
