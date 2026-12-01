/**
 * TurnoShift — Pruebas Unitarias del Selector de Fecha Semanal y Navegación
 * Comprueba:
 * 1. Elección de cualquier fecha de calendario y resolución exacta de la semana lunes a domingo.
 * 2. Casos frontera: lunes, domingo, cambio de mes, cambio de año.
 * 3. Ausencia de distorsiones UTC en fechas de calendario (YYYY-MM-DD puro).
 * 4. Determinación de "Hoy" según la zona horaria oficial del tenant.
 * 5. Navegación secuencial (Anterior, Siguiente) y retorno a Hoy.
 * 6. Protección contra respuestas asíncronas fuera de orden (race condition).
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  getMonday,
  addDays,
  getWeekDays,
  getLocalDateString
} from '../src/utils/dateUtils.ts';
import {
  createAsyncRequestTracker,
  fetchPlanningWeekData,
  fetchMyScheduleWeekData
} from '../src/utils/weekDataLoader.ts';

// ── 1. Elección de Lunes y Domingo en la misma semana ────────────────────────

test('Selector de fecha: elegir un lunes retorna exactamente la semana que inicia en ese lunes', () => {
  const chosenMonday = '2026-11-09';
  const resolvedMonday = getMonday(chosenMonday, 'America/Lima');
  assert.equal(resolvedMonday, '2026-11-09');

  const days = getWeekDays(resolvedMonday);
  assert.equal(days[0].date, '2026-11-09');
  assert.equal(days[0].dayName, 'Lunes');
  assert.equal(days[6].date, '2026-11-15');
  assert.equal(days[6].dayName, 'Domingo');
});

test('Selector de fecha: elegir un domingo retorna la semana que lo contiene (lunes a domingo)', () => {
  const chosenSunday = '2026-11-15';
  const resolvedMonday = getMonday(chosenSunday, 'America/Lima');
  assert.equal(resolvedMonday, '2026-11-09');

  const days = getWeekDays(resolvedMonday);
  assert.equal(days[0].date, '2026-11-09');
  assert.equal(days[6].date, '2026-11-15');
});

test('Selector de fecha: elegir cualquier día entre semana retorna el lunes de esa semana', () => {
  assert.equal(getMonday('2026-11-10', 'America/Lima'), '2026-11-09'); // Martes
  assert.equal(getMonday('2026-11-11', 'America/Lima'), '2026-11-09'); // Miércoles
  assert.equal(getMonday('2026-11-12', 'America/Lima'), '2026-11-09'); // Jueves
  assert.equal(getMonday('2026-11-13', 'America/Lima'), '2026-11-09'); // Viernes
  assert.equal(getMonday('2026-11-14', 'America/Lima'), '2026-11-09'); // Sábado
});

// ── 2. Casos Frontera: Cambio de Mes y Cambio de Año ─────────────────────────

test('Selector de fecha: cambio de mes (noviembre a diciembre) resuelve correctamente la semana', () => {
  // Martes 1 de diciembre de 2026 -> su lunes es 30 de noviembre de 2026
  const tuesdayDec1 = '2026-12-01';
  const resolvedMonday = getMonday(tuesdayDec1, 'America/Lima');
  assert.equal(resolvedMonday, '2026-11-30');

  const days = getWeekDays(resolvedMonday);
  assert.equal(days[0].date, '2026-11-30');
  assert.equal(days[0].dayName, 'Lunes');
  assert.equal(days[1].date, '2026-12-01');
  assert.equal(days[1].dayName, 'Martes');
  assert.equal(days[6].date, '2026-12-06');
  assert.equal(days[6].dayName, 'Domingo');
});

test('Selector de fecha: cambio de año (2026 a 2027) resuelve la semana frontera', () => {
  // Viernes 1 de enero de 2027 -> su lunes es 28 de diciembre de 2026
  const fridayJan1 = '2027-01-01';
  const resolvedMonday = getMonday(fridayJan1, 'America/Lima');
  assert.equal(resolvedMonday, '2026-12-28');

  const days = getWeekDays(resolvedMonday);
  assert.equal(days[0].date, '2026-12-28');
  assert.equal(days[0].dayName, 'Lunes');
  assert.equal(days[4].date, '2027-01-01');
  assert.equal(days[4].dayName, 'Viernes');
  assert.equal(days[6].date, '2027-01-03');
  assert.equal(days[6].dayName, 'Domingo');

  // Lunes 4 de enero de 2027 -> primera semana completa de 2027
  const mondayJan4 = '2027-01-04';
  assert.equal(getMonday(mondayJan4, 'America/Lima'), '2027-01-04');
});

// ── 3. Navegación Secuencial: Anterior, Siguiente y Retorno a Hoy ────────────

test('Navegación: Anterior (-7 días) y Siguiente (+7 días) conservan la alineación de lunes a domingo', () => {
  const currentWeek = '2026-11-09';
  const prevWeek = addDays(currentWeek, -7);
  assert.equal(prevWeek, '2026-11-02');
  assert.equal(getMonday(prevWeek), '2026-11-02');

  const nextWeek = addDays(currentWeek, 7);
  assert.equal(nextWeek, '2026-11-16');
  assert.equal(getMonday(nextWeek), '2026-11-16');

  // Vuelta a la semana original con Anterior desde nextWeek
  assert.equal(addDays(nextWeek, -7), currentWeek);
});

test('Navegación: Retorno a Hoy utiliza la zona horaria oficial del tenant sin desfase UTC', () => {
  const timeZoneLima = 'America/Lima';
  const todayMonday = getMonday(undefined, timeZoneLima);

  // Debe ser un lunes válido
  assert.match(todayMonday, /^\d{4}-\d{2}-\d{2}$/);
  const [y, m, d] = todayMonday.split('-').map(Number);
  const dateUtc = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  assert.equal(dateUtc.getUTCDay(), 1, 'El día devuelto por getMonday para Hoy debe ser Lunes (1)');

  // Verificación con fecha y zona fija para validar comportamiento en frontera nocturna:
  // Domingo a las 22:00:00 UTC
  const sundayNightUtc = new Date('2026-11-01T22:00:00Z');
  // En America/Lima (UTC-5), son las 17:00 del domingo 1 de noviembre -> semana del 2026-10-26
  assert.equal(getMonday(sundayNightUtc, 'America/Lima'), '2026-10-26');
  // En Asia/Tokyo (UTC+9), son las 07:00 del lunes 2 de noviembre -> semana del 2026-11-02
  assert.equal(getMonday(sundayNightUtc, 'Asia/Tokyo'), '2026-11-02');
});

// ── 4. Protección Asíncrona Real: Concurrencia A -> B -> A y Carga Atómica ───────────

test('Tracker de solicitudes asíncronas: secuencia incremental única y cancelación', () => {
  const tracker = createAsyncRequestTracker();
  const id1 = tracker.nextRequestId();
  const id2 = tracker.nextRequestId();
  const id3 = tracker.nextRequestId();

  assert.equal(id1, 1);
  assert.equal(id2, 2);
  assert.equal(id3, 3);

  assert.equal(tracker.isLatest(id1), false);
  assert.equal(tracker.isLatest(id2), false);
  assert.equal(tracker.isLatest(id3), true);

  tracker.cancelAll();
  assert.equal(tracker.isLatest(id3), false);
});

test('Planificación — Concurrencia A -> B -> A: respuesta lenta de A no sobrescribe la respuesta más reciente de A', async () => {
  const tracker = createAsyncRequestTracker();

  const mockDeps = {
    getWeeklySchedule: async (weekStart) => ({
      weekStart,
      activeDraft: null,
      currentPublication: null,
      isDraftOutdated: false
    }),
    getScheduleDraft: async (id) => ({ id, status: 'BORRADOR', assignments: [] }),
    getEmployees: async () => [],
    getPositions: async () => []
  };

  // Simulación:
  // Req 1 (Semana A: 2026-11-09) tarda 80ms (lenta)
  const id1 = tracker.nextRequestId();
  const req1Promise = (async () => {
    await new Promise((r) => setTimeout(r, 80));
    return fetchPlanningWeekData('2026-11-09', id1, tracker.isLatest, mockDeps);
  })();

  // Req 2 (Semana B: 2026-11-16) tarda 20ms (intermedia)
  const id2 = tracker.nextRequestId();
  const req2Promise = (async () => {
    await new Promise((r) => setTimeout(r, 20));
    return fetchPlanningWeekData('2026-11-16', id2, tracker.isLatest, mockDeps);
  })();

  // Req 3 (Semana A: 2026-11-09 de nuevo) tarda 30ms (rápida)
  const id3 = tracker.nextRequestId();
  const req3Promise = (async () => {
    await new Promise((r) => setTimeout(r, 30));
    return fetchPlanningWeekData('2026-11-09', id3, tracker.isLatest, mockDeps);
  })();

  const [res1, res2, res3] = await Promise.all([req1Promise, req2Promise, req3Promise]);

  // Req 1 quedó obsoleta por Req 2 y Req 3 -> retorna null
  assert.equal(res1, null, 'Req 1 (Semana A inicial) debe descartarse al haber solicitudes posteriores');
  // Req 2 quedó obsoleta por Req 3 -> retorna null
  assert.equal(res2, null, 'Req 2 (Semana B) debe descartarse por la navegación de vuelta a A');
  // Req 3 es la solicitud más reciente -> retorna los datos de la semana A
  assert.notEqual(res3, null, 'Req 3 (Semana A final) debe resolverse exitosamente');
  assert.equal(res3.scheduleState.weekStart, '2026-11-09');
});

test('Planificación — Fallo en consulta del borrador: la promesa falla atómicamente y no mezcla estados parciales', async () => {
  const tracker = createAsyncRequestTracker();
  const requestId = tracker.nextRequestId();

  const mockDeps = {
    getWeeklySchedule: async (weekStart) => ({
      weekStart,
      activeDraft: { id: 'draft-999', draftLockVersion: 1 },
      currentPublication: null,
      isDraftOutdated: false
    }),
    getScheduleDraft: async (draftId) => {
      // Simular fallo en la segunda consulta (ej. error 500 de base de datos o 404)
      throw new Error(`Error al consultar detalle del borrador ${draftId}`);
    },
    getEmployees: async () => [{ id: 'emp-1', fullName: 'Juan Perez' }],
    getPositions: async () => [{ id: 'pos-1', name: 'Cajero' }]
  };

  // La llamada debe rechazar (falla atómica), evitando devolver weeklyState sin su borrador
  await assert.rejects(
    async () => {
      await fetchPlanningWeekData('2026-11-09', requestId, tracker.isLatest, mockDeps);
    },
    {
      name: 'Error',
      message: 'Error al consultar detalle del borrador draft-999'
    }
  );
});

test('Planificación — Solicitud cancelada durante la segunda fase (getScheduleDraft): se descarta sin propagar resultado', async () => {
  const tracker = createAsyncRequestTracker();
  const id1 = tracker.nextRequestId();

  const mockDeps = {
    getWeeklySchedule: async (weekStart) => ({
      weekStart,
      activeDraft: { id: 'draft-123', draftLockVersion: 1 },
      currentPublication: null,
      isDraftOutdated: false
    }),
    getScheduleDraft: async (id) => {
      // Mientras se resuelve la segunda fase, el usuario navega a otra semana (id2)
      tracker.nextRequestId(); // Invalida id1
      await new Promise((r) => setTimeout(r, 20));
      return { id, status: 'BORRADOR', assignments: [] };
    },
    getEmployees: async () => [],
    getPositions: async () => []
  };

  const res = await fetchPlanningWeekData('2026-11-09', id1, tracker.isLatest, mockDeps);
  assert.equal(res, null, 'Si una navegación posterior ocurre durante la segunda fase, la respuesta debe descartarse');
});

test('Mi Horario — Concurrencia A -> B -> A: respuesta desfasada no sobrescribe la semana activa', async () => {
  const tracker = createAsyncRequestTracker();

  const mockDeps = {
    getMyWeeklySchedule: async (weekStart) => ({
      weekStart,
      scheduleStatus: 'PUBLISHED_WITH_SHIFTS',
      shifts: [{ assignmentId: `shift-${weekStart}`, startsAt: `${weekStart}T08:00:00Z`, endsAt: `${weekStart}T16:00:00Z` }],
      totalPlannedMinutes: 480
    })
  };

  const id1 = tracker.nextRequestId();
  const p1 = (async () => {
    await new Promise((r) => setTimeout(r, 70));
    return fetchMyScheduleWeekData('2026-11-09', id1, tracker.isLatest, mockDeps);
  })();

  const id2 = tracker.nextRequestId();
  const p2 = (async () => {
    await new Promise((r) => setTimeout(r, 15));
    return fetchMyScheduleWeekData('2026-11-16', id2, tracker.isLatest, mockDeps);
  })();

  const id3 = tracker.nextRequestId();
  const p3 = (async () => {
    await new Promise((r) => setTimeout(r, 25));
    return fetchMyScheduleWeekData('2026-11-09', id3, tracker.isLatest, mockDeps);
  })();

  const [res1, res2, res3] = await Promise.all([p1, p2, p3]);

  assert.equal(res1, null, 'Req 1 (Semana A desfasada) debe ser descartada');
  assert.equal(res2, null, 'Req 2 (Semana B intermedia) debe ser descartada');
  assert.notEqual(res3, null, 'Req 3 (Semana A más reciente) debe ser aceptada');
  assert.equal(res3.shifts[0].assignmentId, 'shift-2026-11-09');
});
