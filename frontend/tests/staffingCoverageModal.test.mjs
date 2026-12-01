/**
 * TurnoShift — Verificación de duración, tramos nocturnos y valores ausentes en StaffingCoverageModal
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_StaffingCoverageModal.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/planning/StaffingCoverageModal.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const {
  formatDurationReadable,
  getSegmentDurationSeconds,
  formatSegmentRange
} = await import('./.tmp_StaffingCoverageModal.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('03:00-11:00 sin durationMinutes calcula 8 h desde startsAt/endsAt (sin NaNh NaNm)', () => {
  const sec = getSegmentDurationSeconds({
    startsAt: '2026-11-28T08:00:00Z',
    endsAt: '2026-11-28T16:00:00Z'
  });
  assert.equal(sec, 28800);
  assert.equal(formatDurationReadable(sec), '8 h');
});

test('tramo nocturno 22:00-06:00 calcula 8 h y marca cruce de medianoche', () => {
  const seg = {
    startsAt: '2026-11-29T03:00:00Z',
    endsAt: '2026-11-29T11:00:00Z',
    localStartTime: '22:00',
    localEndTime: '06:00'
  };
  const sec = getSegmentDurationSeconds(seg);
  const range = formatSegmentRange(seg, 'America/Lima');
  assert.equal(formatDurationReadable(sec), '8 h');
  assert.equal(range.label, '22:00–06:00');
  assert.equal(range.isOvernight, true);
});

test('distingue duración ausente de duración cero', () => {
  assert.equal(formatDurationReadable(0), '0 h');
  assert.equal(formatDurationReadable(null), '—');
  assert.equal(formatDurationReadable(undefined), '—');
  assert.equal(formatDurationReadable(Number.NaN), '—');
});
