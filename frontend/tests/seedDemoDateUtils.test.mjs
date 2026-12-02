import test from 'node:test';
import assert from 'node:assert/strict';
import { computeBreakWindowUtc, parseUtcTimestamp } from './seed_demo_presentation.mjs';

test('computeBreakWindowUtc interpreta fechas SQL como UTC sin desplazamiento de zona horaria local', () => {
  const clockIn = '2026-12-01 13:00:00'; // 08:00 America/Lima
  const clockOut = '2026-12-01 21:05:00'; // 16:05 America/Lima

  const { breakInUtc, breakOutUtc } = computeBreakWindowUtc(clockIn, 4, 45);

  assert.equal(breakInUtc, '2026-12-01 17:00:00'); // 12:00 America/Lima
  assert.equal(breakOutUtc, '2026-12-01 17:45:00'); // 12:45 America/Lima

  const inMs = parseUtcTimestamp(clockIn).getTime();
  const outMs = parseUtcTimestamp(clockOut).getTime();
  const bInMs = parseUtcTimestamp(breakInUtc).getTime();
  const bOutMs = parseUtcTimestamp(breakOutUtc).getTime();

  assert.ok(bInMs >= inMs, 'El inicio de la pausa debe estar dentro de la jornada');
  assert.ok(bOutMs <= outMs, 'El fin de la pausa debe estar dentro de la jornada');
  assert.equal((bOutMs - bInMs) / 60000, 45, 'La duración de la pausa debe ser exactamente 45 minutos');
});
