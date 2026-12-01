import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_planningTimelineUtils.mjs');

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/planning/planningTimelineUtils.ts')],
  bundle: true,
  format: 'esm',
  platform: 'node',
  outfile: tempOutputPath,
  logLevel: 'silent',
});

const {
  buildDayTimelineBlocks,
  computeGroupActivitySpans,
  formatTimelineShiftLabel,
  getCurrentTimeIndicator,
} = await import(`file://${tempOutputPath}`);

after(() => {
  if (existsSync(tempOutputPath)) {
    unlinkSync(tempOutputPath);
  }
});

test('formatTimelineShiftLabel muestra «00:00–06:00 · Continúa del sábado» en el tramo del domingo', () => {
  const overnightShift = {
    id: 's-1',
    employeeId: 'e-1',
    positionId: 'p-1',
    // Sábado 28 nov 2026 22:00 America/Lima -> Domingo 29 nov 2026 06:00 America/Lima
    startsAt: '2026-11-29T03:00:00Z',
    endsAt: '2026-11-29T11:00:00Z',
  };

  assert.equal(
    formatTimelineShiftLabel(overnightShift, '2026-11-29', 0, 360, 'America/Lima'),
    '00:00–06:00 · Continúa del sábado'
  );
  assert.equal(
    formatTimelineShiftLabel(overnightShift, '2026-11-28', 1320, 1440, 'America/Lima'),
    '22:00 – 06:00'
  );
});

test('getCurrentTimeIndicator ubica «Ahora · 00:05» en la posición exacta del domingo', () => {
  const days = [
    { date: '2026-11-28' },
    { date: '2026-11-29' },
  ];
  // Domingo 29 nov 2026 00:05 America/Lima = 05:05 UTC
  const nowMs = Date.parse('2026-11-29T05:05:00Z');
  const indicator = getCurrentTimeIndicator(days, nowMs, 'America/Lima', 28, 0, 24);
  assert.ok(indicator);
  assert.equal(indicator.date, '2026-11-29');
  assert.equal(indicator.label, 'Ahora · 00:05');
  assert.ok(Math.abs(indicator.topPx - (5 / 60) * 28) < 0.001);
});

test('computeGroupActivitySpans calcula franjas activas y buildDayTimelineBlocks agrupa horarios distintos', () => {
  const sundayShifts = [
    { id: '1', employeeId: 'e-1', positionId: 'p-1', startsAt: '2026-11-29T13:00:00Z', endsAt: '2026-11-29T17:00:00Z' },
    { id: '2', employeeId: 'e-2', positionId: 'p-1', startsAt: '2026-11-29T15:00:00Z', endsAt: '2026-11-29T19:00:00Z' },
    { id: '3', employeeId: 'e-3', positionId: 'p-2', startsAt: '2026-11-29T16:00:00Z', endsAt: '2026-11-29T20:00:00Z' },
  ];

  const blocks = buildDayTimelineBlocks(sundayShifts, '2026-11-29', 'America/Lima', 1);
  assert.equal(blocks.length, 1);
  assert.equal(blocks[0].isClusterGroup, true);
  assert.equal(blocks[0].hasMultipleSchedules, true);
  assert.equal(blocks[0].from, 480);
  assert.equal(blocks[0].to, 900);

  const spans = computeGroupActivitySpans(blocks[0].shifts, '2026-11-29', 480, 900, 'America/Lima');
  assert.equal(spans.length, 1);
  assert.equal(spans[0].topPct, 0);
  assert.equal(spans[0].heightPct, 100);
});
