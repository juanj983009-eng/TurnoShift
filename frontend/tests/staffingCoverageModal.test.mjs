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
  formatSegmentRange,
  getSegmentCoveragePresentation,
  formatDeficitHighlight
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

test('getSegmentCoveragePresentation diferencia cubierto, por encima del mínimo y déficit', () => {
  const ok = getSegmentCoveragePresentation({
    status: 'CUBIERTO',
    deficit: 0,
    plannedCount: 2,
    requiredCount: 2
  });
  assert.equal(ok.kind, 'ok');
  assert.equal(ok.pillLabel, 'Cubierto');

  const surplus = getSegmentCoveragePresentation({
    status: 'CUBIERTO',
    deficit: 0,
    plannedCount: 3,
    requiredCount: 2
  });
  assert.equal(surplus.kind, 'surplus');
  assert.equal(surplus.pillLabel, 'Por encima (+1)');

  const deficit1 = getSegmentCoveragePresentation({
    status: 'DEFICIT',
    deficit: 1,
    plannedCount: 1,
    requiredCount: 2
  });
  assert.equal(deficit1.kind, 'deficit');
  assert.equal(deficit1.pillLabel, 'Falta 1');

  const deficit2 = getSegmentCoveragePresentation({
    status: 'DEFICIT',
    deficit: 2,
    plannedCount: 0,
    requiredCount: 2
  });
  assert.equal(deficit2.kind, 'deficit');
  assert.equal(deficit2.pillLabel, 'Faltan 2');
});

test('formatDeficitHighlight incluye horario, personas faltantes y duración real', () => {
  const summary = formatDeficitHighlight(
    {
      startsAt: '2026-11-30T21:00:00Z',
      endsAt: '2026-12-01T03:00:00Z',
      localStartTime: '16:00',
      localEndTime: '22:00',
      deficit: 1,
      requiredCount: 2,
      plannedCount: 1
    },
    'America/Lima',
    1
  );
  assert.equal(summary, '16:00–22:00 · Falta 1 persona · 6 h');
});
