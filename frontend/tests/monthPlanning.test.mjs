/**
 * TurnoShift — Pruebas Unitarias de Cálculos para Planificación Mensual
 * Comprueba:
 * 1. Semanas que cubren el mes (incluidos meses que inician/terminan a mitad de semana).
 * 2. Navegación entre meses (avance, retroceso, cambio de año).
 * 3. Identificación de fechas dentro y fuera del mes seleccionado.
 * 4. Detección precisa de turnos nocturnos (medianoche exacta vs día siguiente).
 * 5. Formateo legible de mes.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  getMonthWeeks,
  addMonths,
  formatMonthReadable,
  isDateInMonth,
  isNightShift,
  getLocalMonthString
} from '../src/utils/dateUtils.ts';

// ── 1. getMonthWeeks: Mes que empieza y/o termina a mitad de semana ─────────

test('getMonthWeeks: Noviembre 2026 (inicia en domingo y termina en lunes)', () => {
  // 1 Nov 2026 es Domingo (semana inicia el Lunes 26 Oct 2026)
  // 30 Nov 2026 es Lunes (semana inicia el Lunes 30 Nov 2026)
  const weeks = getMonthWeeks('2026-11', 'UTC');
  assert.equal(weeks.length, 6);
  assert.equal(weeks[0], '2026-10-26');
  assert.equal(weeks[1], '2026-11-02');
  assert.equal(weeks[2], '2026-11-09');
  assert.equal(weeks[3], '2026-11-16');
  assert.equal(weeks[4], '2026-11-23');
  assert.equal(weeks[5], '2026-11-30');
});

test('getMonthWeeks: Febrero 2021 (inicia en lunes y termina en domingo - 4 semanas exactas)', () => {
  // 1 Feb 2021 es Lunes
  // 28 Feb 2021 es Domingo
  const weeks = getMonthWeeks('2021-02', 'UTC');
  assert.equal(weeks.length, 4);
  assert.equal(weeks[0], '2021-02-01');
  assert.equal(weeks[1], '2021-02-08');
  assert.equal(weeks[2], '2021-02-15');
  assert.equal(weeks[3], '2021-02-22');
});

test('getMonthWeeks: Diciembre 2026 (inicia en martes y termina en jueves - 5 semanas)', () => {
  // 1 Dic 2026 es Martes (semana inicia el Lunes 30 Nov 2026)
  // 31 Dic 2026 es Jueves (semana inicia el Lunes 28 Dic 2026)
  const weeks = getMonthWeeks('2026-12', 'UTC');
  assert.equal(weeks.length, 5);
  assert.equal(weeks[0], '2026-11-30');
  assert.equal(weeks[4], '2026-12-28');
});

// ── 2. addMonths: Avance, retroceso y cambio de año ─────────────────────────

test('addMonths: avance y retroceso regular', () => {
  assert.equal(addMonths('2026-03', 1), '2026-04');
  assert.equal(addMonths('2026-03', -1), '2026-02');
  assert.equal(addMonths('2026-03', 5), '2026-08');
});

test('addMonths: cambio de año hacia adelante (diciembre a enero)', () => {
  assert.equal(addMonths('2026-12', 1), '2027-01');
  assert.equal(addMonths('2026-11', 3), '2027-02');
});

test('addMonths: cambio de año hacia atrás (enero a diciembre)', () => {
  assert.equal(addMonths('2027-01', -1), '2026-12');
  assert.equal(addMonths('2027-02', -3), '2026-11');
});

// ── 3. isDateInMonth: Fechas de inicio/fin a mitad de semana ───────────────

test('isDateInMonth: identifica correctamente si una fecha pertenece al mes seleccionado', () => {
  assert.equal(isDateInMonth('2026-10-31', '2026-11'), false);
  assert.equal(isDateInMonth('2026-11-01', '2026-11'), true);
  assert.equal(isDateInMonth('2026-11-15', '2026-11'), true);
  assert.equal(isDateInMonth('2026-11-30', '2026-11'), true);
  assert.equal(isDateInMonth('2026-12-01', '2026-11'), false);
});

// ── 4. isNightShift: Detección de turnos nocturnos ──────────────────────────

test('isNightShift: turno diurno estándar no es nocturno', () => {
  const startsAt = '2026-11-05T08:00:00Z';
  const endsAt = '2026-11-05T16:00:00Z';
  assert.equal(isNightShift(startsAt, endsAt, 'UTC'), false);
});

test('isNightShift: turno nocturno que cruza medianoche (22:00 a 06:00)', () => {
  const startsAt = '2026-11-05T22:00:00Z';
  const endsAt = '2026-11-06T06:00:00Z';
  assert.equal(isNightShift(startsAt, endsAt, 'UTC'), true);
});

test('isNightShift: turno que termina exactamente a medianoche (00:00) NO es nocturno', () => {
  // Termina en 2026-11-06T00:00:00Z, que representa las 00:00 de la noche del 5
  const startsAt = '2026-11-05T16:00:00Z';
  const endsAt = '2026-11-06T00:00:00Z';
  assert.equal(isNightShift(startsAt, endsAt, 'UTC'), false);
});

// ── 5. formatMonthReadable ─────────────────────────────────────────────────

test('formatMonthReadable: formatea correctamente el mes en español', () => {
  assert.equal(formatMonthReadable('2026-11'), 'Noviembre de 2026');
  assert.equal(formatMonthReadable('2027-01'), 'Enero de 2027');
  assert.equal(formatMonthReadable('2026-07'), 'Julio de 2026');
});

// ── 6. fetchPlanningMonthData: Carga y Concurrencia ─────────────────────────

import { fetchPlanningMonthData } from '../src/utils/monthDataLoader.ts';

test('fetchPlanningMonthData: carga atómica de las semanas del mes identificando estados de publicación', async () => {
  const deps = {
    getWeeklySchedule: async (weekStart) => {
      // Simular semana 1: publicada
      if (weekStart === '2026-10-26') {
        return {
          schedule: { id: 's1', weekStart },
          currentPublication: { id: 'pub1', publicationNumber: 1, assignmentCount: 3 },
          publishedShifts: [
            {
              assignmentId: 'a1',
              employeeId: 'emp1',
              positionId: 'pos1',
              startsAt: '2026-10-26T08:00:00Z',
              endsAt: '2026-10-26T16:00:00Z',
              employeeNameSnapshot: 'Carlos Mendoza',
              positionNameSnapshot: 'Cajero'
            }
          ],
          activeDraft: null,
          isDraftOutdated: false,
          currentPolicy: { minimumRestMinutes: 660, weeklyWarningMinutes: 2400 }
        };
      }
      // Simular semana 2: borrador activo sobre publicación (REVISION_DRAFT)
      if (weekStart === '2026-11-02') {
        return {
          schedule: { id: 's2', weekStart },
          currentPublication: { id: 'pub2', publicationNumber: 1, assignmentCount: 1 },
          publishedShifts: [],
          activeDraft: { id: 'draft2', status: 'BORRADOR', assignmentCount: 2 },
          isDraftOutdated: false,
          currentPolicy: { minimumRestMinutes: 660, weeklyWarningMinutes: 2400 }
        };
      }
      // Simular semana 3: borrador inicial sin publicación (INITIAL_DRAFT)
      if (weekStart === '2026-11-09') {
        return {
          schedule: { id: 's3', weekStart },
          currentPublication: null,
          publishedShifts: [],
          activeDraft: { id: 'draft3', status: 'BORRADOR', assignmentCount: 1 },
          isDraftOutdated: false,
          currentPolicy: { minimumRestMinutes: 660, weeklyWarningMinutes: 2400 }
        };
      }
      // Semanas restantes: sin publicación (EMPTY)
      return {
        schedule: null,
        currentPublication: null,
        publishedShifts: [],
        activeDraft: null,
        isDraftOutdated: false,
        currentPolicy: { minimumRestMinutes: 660, weeklyWarningMinutes: 2400 }
      };
    },
    getScheduleDraft: async (draftId) => {
      return {
        id: draftId,
        status: 'BORRADOR',
        basePublicationId: draftId === 'draft2' ? 'pub2' : null,
        assignments: [
          {
            id: 'asg1',
            assignmentId: 'asg1',
            employeeId: 'emp1',
            positionId: 'pos1',
            startsAt: '2026-11-03T09:00:00Z',
            endsAt: '2026-11-03T17:00:00Z'
          }
        ]
      };
    },
    getEmployees: async () => [{ id: 'emp1', displayName: 'Carlos Mendoza', code: 'EMP-01', positionId: 'pos1' }],
    getPositions: async () => [{ id: 'pos1', name: 'Cajero' }]
  };

  const result = await fetchPlanningMonthData(
    '2026-11',
    'UTC',
    1,
    (id) => id === 1,
    deps
  );

  assert.ok(result);
  assert.equal(result.weeks.length, 6);
  assert.equal(result.weeks[0].workflowState, 'PUBLISHED');
  assert.equal(result.weeks[1].workflowState, 'REVISION_DRAFT');
  assert.equal(result.weeks[2].workflowState, 'INITIAL_DRAFT');
  assert.equal(result.weeks[3].workflowState, 'EMPTY');
  assert.equal(result.weeks[4].workflowState, 'EMPTY');
  assert.equal(result.weeks[5].workflowState, 'EMPTY');
});

test('fetchPlanningMonthData: descarta resultados desfasados (race condition)', async () => {
  const deps = {
    getWeeklySchedule: async () => ({
      schedule: null,
      currentPublication: null,
      publishedShifts: [],
      activeDraft: null,
      isDraftOutdated: false,
      currentPolicy: {}
    }),
    getScheduleDraft: async () => null,
    getEmployees: async () => [],
    getPositions: async () => []
  };

  // Simular que el requestId 1 quedó obsoleto porque el usuario navegó (requestId actual = 2)
  const result = await fetchPlanningMonthData(
    '2026-11',
    'UTC',
    1,
    () => false, // No es el más reciente
    deps
  );

  assert.equal(result, null);
});

