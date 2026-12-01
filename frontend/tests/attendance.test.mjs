/**
 * TurnoShift — Pruebas Focalizadas de Asistencia (Frontend)
 *
 * Cobertura focalizada:
 * 1. Conservación de la misma Idempotency-Key al reintentar la misma marcación tras error de red.
 * 2. Separación de intenciones entre entrada (CLOCK_IN) y salida (CLOCK_OUT): no reutiliza clave al cambiar de acción.
 * 3. Identificación de resultado incierto ante fallo de red vs. descarte de clave ante respuesta definitiva del servidor (4xx).
 * 4. Formateo de fechas, horas y duraciones de jornada.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  resolveAttendanceIdempotencyKey,
  handleAttendanceIdempotencyError,
  evaluateServerStatusForUncertainAttempt,
  canSafelyInitiateAttendanceAction,
  savePendingAttendanceAttempt,
  loadPendingAttendanceAttempt,
  clearPendingAttendanceAttempt,
  formatAttendanceDate,
  formatAttendanceTime,
  calculateAttendanceDuration,
  isAttendanceOvernight
} from '../src/utils/attendanceUtils.ts';
import { ApiProblemError } from '../src/types/api.ts';

test('Asistencia: conserva la misma Idempotency-Key al reintentar la misma marcación tras error de red', () => {
  let counter = 1;
  const mockGenerator = () => `test-key-${counter++}`;

  const employeeId = 'emp-001';

  // 1. Intento inicial de entrada (CLOCK_IN)
  const initial = resolveAttendanceIdempotencyKey(null, 'CLOCK_IN', employeeId, mockGenerator);
  assert.equal(initial.key, 'test-key-1');
  assert.equal(initial.isReused, false);
  assert.equal(initial.state.action, 'CLOCK_IN');

  // 2. Ocurre una falla de red (interrupción o timeout antes de respuesta del servidor)
  const networkError = ApiProblemError.createNetworkError();
  const evaluationNetwork = handleAttendanceIdempotencyError(initial.state, networkError);
  assert.equal(evaluationNetwork.isUncertain, true);
  assert.deepEqual(evaluationNetwork.pendingState, initial.state);

  // 3. Reintento de la misma marcación (CLOCK_IN para emp-001) tras error de red
  const retry = resolveAttendanceIdempotencyKey(
    evaluationNetwork.pendingState,
    'CLOCK_IN',
    employeeId,
    mockGenerator
  );
  assert.equal(retry.key, 'test-key-1', 'Debe reutilizar exactamente la misma clave de idempotencia');
  assert.equal(retry.isReused, true);
  assert.equal(retry.state.action, 'CLOCK_IN');

  // 4. Segundo tipo de error de red (TypeError nativo de fetch como "Failed to fetch")
  const fetchTypeError = new TypeError('Failed to fetch');
  const evaluationFetch = handleAttendanceIdempotencyError(retry.state, fetchTypeError);
  assert.equal(evaluationFetch.isUncertain, true);
  assert.deepEqual(evaluationFetch.pendingState, retry.state);

  const retry2 = resolveAttendanceIdempotencyKey(
    evaluationFetch.pendingState,
    'CLOCK_IN',
    employeeId,
    mockGenerator
  );
  assert.equal(retry2.key, 'test-key-1', 'Debe seguir conservando la clave en reintentos sucesivos');
  assert.equal(retry2.isReused, true);
});

test('Asistencia: Entrada y salida tienen intenciones separadas y no reutilizan la clave al cambiar de acción', () => {
  let counter = 10;
  const mockGenerator = () => `test-key-${counter++}`;
  const employeeId = 'emp-001';

  // 1. Marcación de entrada previa que quedó en estado incierto
  const clockInAttempt = resolveAttendanceIdempotencyKey(null, 'CLOCK_IN', employeeId, mockGenerator);
  assert.equal(clockInAttempt.key, 'test-key-10');

  // 2. El usuario cambia de intención o intenta registrar salida (CLOCK_OUT)
  // No debe reutilizar la clave de CLOCK_IN para CLOCK_OUT
  const clockOutAttempt = resolveAttendanceIdempotencyKey(
    clockInAttempt.state,
    'CLOCK_OUT',
    employeeId,
    mockGenerator
  );
  assert.equal(clockOutAttempt.key, 'test-key-11', 'Debe generar una clave nueva para una intención distinta');
  assert.equal(clockOutAttempt.isReused, false);
  assert.equal(clockOutAttempt.state.action, 'CLOCK_OUT');

  // 3. Si cambia de colaborador, tampoco reutiliza
  const otherEmployeeAttempt = resolveAttendanceIdempotencyKey(
    clockOutAttempt.state,
    'CLOCK_OUT',
    'emp-999',
    mockGenerator
  );
  assert.equal(otherEmployeeAttempt.key, 'test-key-12');
  assert.equal(otherEmployeeAttempt.isReused, false);
});

test('Asistencia: handleAttendanceIdempotencyError limpia la clave ante respuesta definitiva del servidor (4xx)', () => {
  const pendingState = {
    action: 'CLOCK_IN',
    signature: 'CLOCK_IN|emp-001',
    key: 'test-key-definitive'
  };

  // Error definitivo: 409 Conflicto (ya tiene jornada abierta)
  const conflictError = new ApiProblemError({
    type: 'urn:turnoshift:error:conflict',
    title: 'Conflicto de jornada',
    status: 409,
    detail: 'El colaborador ya cuenta con una jornada laboral abierta.'
  });

  const evaluation409 = handleAttendanceIdempotencyError(pendingState, conflictError);
  assert.equal(evaluation409.isUncertain, false);
  assert.equal(evaluation409.pendingState, null, 'Debe descartar la clave para no reintentar a ciegas');

  // Error definitivo: 400 Bad Request (sin jornada abierta para marcar salida)
  const badRequestError = new ApiProblemError({
    type: 'urn:turnoshift:error:bad-request',
    title: 'Solicitud inválida',
    status: 400,
    detail: 'No existe ninguna jornada abierta para registrar salida.'
  });

  const evaluation400 = handleAttendanceIdempotencyError(pendingState, badRequestError);
  assert.equal(evaluation400.isUncertain, false);
  assert.equal(evaluation400.pendingState, null);
});

test('Asistencia: cálculo de duraciones y detección de jornadas nocturnas', () => {
  const start = '2026-11-07T22:00:00Z';
  const endSameDay = '2026-11-07T23:30:00Z';
  const endNextDay = '2026-11-08T06:15:00Z';

  // Duración en curso
  assert.equal(calculateAttendanceDuration(start, null), 'En curso');

  // Duración jornada normal
  assert.equal(calculateAttendanceDuration(start, endSameDay), '1h 30m');

  // Duración jornada larga
  assert.equal(calculateAttendanceDuration(start, endNextDay), '8h 15m');

  // Detección de jornada nocturna (cruza medianoche en UTC)
  assert.equal(isAttendanceOvernight(start, endSameDay, 'UTC'), false);
  assert.equal(isAttendanceOvernight(start, endNextDay, 'UTC'), true);

  // Formateo de fecha y hora
  assert.equal(formatAttendanceDate(start, 'UTC'), '07/11/2026');
  assert.equal(formatAttendanceTime(start, 'UTC'), '22:00');
});

test('Asistencia: resolución neutral de estado del servidor en resultado incierto sin descartar Idempotency-Key ni afirmar éxito', () => {
  const employeeId = 'emp-001';
  const pendingClockIn = {
    action: 'CLOCK_IN',
    signature: `CLOCK_IN|${employeeId}`,
    key: 'key-uncertain-in-1'
  };

  // 1. Al consultar estado del servidor y observar 'ABIERTA', NO se afirma éxito ni se descarta la clave
  const evalIn = evaluateServerStatusForUncertainAttempt(pendingClockIn, 'ABIERTA');
  assert.equal(evalIn.isResolved, false, 'No debe dar por resuelta la solicitud basándose solo en ABIERTA');
  assert.equal(evalIn.pendingState?.key, 'key-uncertain-in-1', 'Debe conservar la clave pendiente intacta');
  assert.ok(evalIn.neutralMessage.includes('no confirma'), 'El mensaje debe ser neutral e indicar que no confirma el éxito');
  assert.ok(!evalIn.neutralMessage.includes('exitosa'), 'No debe afirmar que la marcación fue exitosa');

  // 2. Al consultar estado del servidor para salida incierta y observar 'SIN_JORNADA', tampoco descarta la clave
  const pendingClockOut = {
    action: 'CLOCK_OUT',
    signature: `CLOCK_OUT|${employeeId}`,
    key: 'key-uncertain-out-1'
  };
  const evalOut = evaluateServerStatusForUncertainAttempt(pendingClockOut, 'SIN_JORNADA');
  assert.equal(evalOut.isResolved, false, 'No debe dar por resuelta la salida basándose solo en SIN_JORNADA');
  assert.equal(evalOut.pendingState?.key, 'key-uncertain-out-1', 'Debe conservar la clave de salida pendiente');

  // 3. Protección contra respuesta tardía: no permite iniciar entrada mientras haya salida incierta
  // Evita que una respuesta tardía de salida cierre una jornada posterior distinta
  const checkInWhileOutPending = canSafelyInitiateAttendanceAction(pendingClockOut, true, 'CLOCK_IN');
  assert.equal(checkInWhileOutPending.allowed, false, 'Debe bloquear nueva entrada mientras haya salida incierta');
  assert.ok(checkInWhileOutPending.warning?.includes('cerrar la nueva jornada'), 'Debe advertir sobre el riesgo de respuesta tardía');

  // 4. Protección contra marcación duplicada: no permite marcar salida mientras haya entrada incierta
  const checkOutWhileInPending = canSafelyInitiateAttendanceAction(pendingClockIn, true, 'CLOCK_OUT');
  assert.equal(checkOutWhileInPending.allowed, false, 'Debe bloquear salida mientras haya entrada incierta');

  // 5. Reintento de la misma acción conserva la misma clave (no genera clave duplicada)
  const retryIn = resolveAttendanceIdempotencyKey(pendingClockIn, 'CLOCK_IN', employeeId);
  assert.equal(retryIn.key, 'key-uncertain-in-1');
  assert.equal(retryIn.isReused, true);
});

test('Asistencia: Salida identifica explícitamente attendanceRecordId, genera nueva clave ante jornada diferente y persiste en sessionStorage', () => {
  let counter = 100;
  const mockGenerator = () => `key-out-${counter++}`;
  const employeeId = 'emp-001';
  const shift1Id = 'rec-shift-111';
  const shift2Id = 'rec-shift-222';

  // 1. Salida para Jornada 1
  const outShift1 = resolveAttendanceIdempotencyKey(
    null,
    'CLOCK_OUT',
    employeeId,
    shift1Id,
    mockGenerator
  );
  assert.equal(outShift1.key, 'key-out-100');
  assert.equal(outShift1.isReused, false);
  assert.equal(outShift1.state.attendanceRecordId, shift1Id);
  assert.equal(outShift1.state.signature, `CLOCK_OUT|${employeeId}|${shift1Id}`);

  // 2. Reintento de la salida para la MISMA jornada (shift1Id) -> conserva la misma clave
  const retryShift1 = resolveAttendanceIdempotencyKey(
    outShift1.state,
    'CLOCK_OUT',
    employeeId,
    shift1Id,
    mockGenerator
  );
  assert.equal(retryShift1.key, 'key-out-100', 'Debe conservar la clave para el reintento de la misma jornada');
  assert.equal(retryShift1.isReused, true);

  // 3. Intento de salida para una jornada DIFERENTE (shift2Id) -> genera una NUEVA clave
  // Esto impide que una intención o clave anterior cierre la jornada nueva
  const outShift2 = resolveAttendanceIdempotencyKey(
    outShift1.state,
    'CLOCK_OUT',
    employeeId,
    shift2Id,
    mockGenerator
  );
  assert.equal(outShift2.key, 'key-out-101', 'Debe generar una clave nueva cuando cambia el attendanceRecordId');
  assert.equal(outShift2.isReused, false);
  assert.equal(outShift2.state.attendanceRecordId, shift2Id);
  assert.equal(outShift2.state.signature, `CLOCK_OUT|${employeeId}|${shift2Id}`);

  // 4. Persistencia en sessionStorage para recuperación tras recargar página
  const mockStorage = new Map();
  globalThis.window = {
    sessionStorage: {
      getItem: (key) => mockStorage.get(key) || null,
      setItem: (key, val) => mockStorage.set(key, String(val)),
      removeItem: (key) => mockStorage.delete(key)
    }
  };

  savePendingAttendanceAttempt(outShift1.state);
  const loaded = loadPendingAttendanceAttempt();
  assert.notEqual(loaded, null);
  assert.equal(loaded?.key, 'key-out-100');
  assert.equal(loaded?.attendanceRecordId, shift1Id);

  clearPendingAttendanceAttempt();
  assert.equal(loadPendingAttendanceAttempt(), null);
});
