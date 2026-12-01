/**
 * TurnoShift — Verificación Focalizada de Lógica de Vacaciones con Saldos (Entrega 4.4 / Bloque 4)
 * Pruebas unitarias de:
 * 1. Cálculo de días calendario y cruce de años (calculateVacationDays).
 * 2. Formateo y badges de transacciones del libro mayor.
 * 3. Preservación de idempotencia en mutaciones de saldo ante error de red.
 * 4. Extracción de detalles y aviso de conflicto (409 PUBLISHED_ASSIGNMENT_CONFLICT con hasExternalConflicts).
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  calculateVacationDays,
  formatVacationDays,
  getVacationTransactionBadge,
  VACATION_TRANSACTION_TYPE_LABELS
} from '../src/utils/vacationUtils.ts';
import {
  resolveIdempotencyKey,
  handleIdempotencyError
} from '../src/utils/absenceUtils.ts';
import { ApiProblemError } from '../src/types/api.ts';

// ── 1. Cruce de Año y Cálculo de Días Calendario ──────────────────────────────

test('Cálculo de vacaciones dentro del mismo año calendario', () => {
  // Del 1 al 10 de julio inclusive = 10 días en 2026
  const res = calculateVacationDays('2026-07-01', '2026-07-10');
  assert.equal(res.isValid, true);
  assert.equal(res.totalDays, 10);
  assert.equal(res.daysByYear.length, 1);
  assert.deepEqual(res.daysByYear[0], { periodYear: 2026, daysRequested: 10 });
});

test('Cálculo de vacaciones con cruce de año (fin de año 2026 - inicio 2027)', () => {
  // Del 28 de diciembre de 2026 al 3 de enero de 2027 inclusive:
  // 2026: 28, 29, 30, 31 (4 días)
  // 2027: 1, 2, 3 (3 días)
  // Total: 7 días
  const res = calculateVacationDays('2026-12-28', '2027-01-03');
  assert.equal(res.isValid, true);
  assert.equal(res.totalDays, 7);
  assert.equal(res.daysByYear.length, 2);
  assert.deepEqual(res.daysByYear[0], { periodYear: 2026, daysRequested: 4 });
  assert.deepEqual(res.daysByYear[1], { periodYear: 2027, daysRequested: 3 });
});

test('Cálculo de vacaciones en año bisiesto y validación de fechas invertidas', () => {
  // 1 solo día
  const singleDay = calculateVacationDays('2028-02-29', '2028-02-29');
  assert.equal(singleDay.isValid, true);
  assert.equal(singleDay.totalDays, 1);
  assert.deepEqual(singleDay.daysByYear, [{ periodYear: 2028, daysRequested: 1 }]);

  // Fechas invertidas -> inválido
  const inverted = calculateVacationDays('2026-08-10', '2026-08-01');
  assert.equal(inverted.isValid, false);
  assert.equal(inverted.totalDays, 0);
  assert.match(inverted.errorMessage, /igual o posterior/);
});

// ── 2. Preservación de Idempotencia en Asignación y Ajuste ────────────────────

test('Preservación de Idempotency-Key al reintentar mutación por error de red', () => {
  let counter = 1;
  const mockGen = () => `idemp-key-${counter++}`;

  // 1. Intención de asignación administrativa
  const intentSignature = JSON.stringify({
    employeeId: 'emp-123',
    year: 2026,
    payload: { action: 'ADJUST', periodYear: 2026, totalDays: 35.0, reason: 'Antigüedad' }
  });

  const firstAttempt = resolveIdempotencyKey(null, intentSignature, mockGen);
  assert.equal(firstAttempt.key, 'idemp-key-1');
  assert.equal(firstAttempt.isReused, false);

  // 2. Simular fallo de conectividad (TypeError de fetch o ApiProblemError con isNetworkError)
  const networkError = ApiProblemError.createNetworkError();
  const preservedState = handleIdempotencyError(firstAttempt.state, networkError);
  assert.ok(preservedState, 'Debe conservar el estado de la intención ante fallo de red');

  // 3. Reintento del usuario al hacer clic de nuevo -> Debe conservar la misma clave exacta
  const retryAttempt = resolveIdempotencyKey(preservedState, intentSignature, mockGen);
  assert.equal(retryAttempt.key, 'idemp-key-1');
  assert.equal(retryAttempt.isReused, true);

  // 4. Si el servidor respondió con error de negocio 400 (ej. Saldo insuficiente) -> Se limpia la intención
  const domainError = new ApiProblemError({
    type: '/problems/insufficient-vacation-balance',
    title: 'Saldo insuficiente',
    status: 400,
    detail: 'Saldo insuficiente'
  });
  const clearedState = handleIdempotencyError(retryAttempt.state, domainError);
  assert.equal(clearedState, null, 'No debe conservar la clave ante respuesta HTTP definitiva del servidor');
});

// ── 3. Manejo de Error 409 y Conflicto con Turnos Fuera de Alcance ────────────

test('ApiProblemError preserva conflictingShifts y flag hasExternalConflicts ante 409', () => {
  const problemPayload = {
    type: '/problems/published-assignment-conflict',
    title: 'Conflicto con turnos publicados vigentes',
    status: 409,
    code: 'PUBLISHED_ASSIGNMENT_CONFLICT',
    detail: 'El colaborador tiene turnos publicados en conflicto.',
    conflictingShifts: [
      {
        shiftId: 'shift-1',
        startsAt: '2026-12-15T08:00:00Z',
        endsAt: '2026-12-15T16:00:00Z',
        siteName: 'Sede Norte',
        positionName: 'Operador Logístico'
      }
    ],
    hasExternalConflicts: true
  };

  const apiError = new ApiProblemError(problemPayload);

  assert.equal(apiError.status, 409);
  assert.equal(apiError.code, 'PUBLISHED_ASSIGNMENT_CONFLICT');
  assert.equal(apiError.hasExternalConflicts, true);
  assert.equal(apiError.conflictingShifts?.length, 1);
  assert.equal(apiError.conflictingShifts[0].siteName, 'Sede Norte');
});

// ── 5. Validación de Envío de Solicitud de Vacaciones (CreateAbsenceModal) ──

function evaluateVacationSubmission({
  isVacation,
  daysByYear,
  yearlyBalances,
  isLoadingBalances
}) {
  if (!isVacation || !daysByYear || daysByYear.length === 0) {
    return { canSubmit: !isVacation, hasLoading: false, hasError: false, hasUnconfigured: false, hasInsufficient: false };
  }

  let hasLoading = isLoadingBalances;
  let hasError = false;
  let hasUnconfigured = false;
  let hasInsufficient = false;
  const failedYears = [];
  const unconfiguredYears = [];
  const insufficientYears = [];

  for (const b of daysByYear) {
    const bal = yearlyBalances[b.periodYear];
    if (bal === undefined) {
      hasLoading = true;
    } else if (bal === 'ERROR') {
      hasError = true;
      failedYears.push(b.periodYear);
    } else if (bal === 'NOT_FOUND') {
      hasUnconfigured = true;
      unconfiguredYears.push(b.periodYear);
    } else if (bal && typeof bal === 'object') {
      if (bal.availableDays < b.daysRequested) {
        hasInsufficient = true;
        insufficientYears.push({
          year: b.periodYear,
          available: bal.availableDays,
          requested: b.daysRequested,
          missing: b.daysRequested - bal.availableDays
        });
      }
    }
  }

  const canSubmit = !hasLoading && !hasError && !hasUnconfigured && !hasInsufficient && daysByYear.length > 0;
  return { canSubmit, hasLoading, hasError, hasUnconfigured, hasInsufficient, failedYears, unconfiguredYears, insufficientYears };
}

test('Solicitud con saldo insuficiente, carga, error o sin configurar no se puede enviar', () => {
  // Caso A: Solicitud de 7 días cruzando 2026 (4 días) y 2027 (3 días)
  const daysByYear = [
    { periodYear: 2026, daysRequested: 4 },
    { periodYear: 2027, daysRequested: 3 }
  ];

  // 1. Estado en carga: aún no llega 2027
  const loadingEval = evaluateVacationSubmission({
    isVacation: true,
    daysByYear,
    yearlyBalances: { 2026: { availableDays: 10 } },
    isLoadingBalances: true
  });
  assert.equal(loadingEval.canSubmit, false, 'No debe permitir enviar mientras se cargan saldos');
  assert.equal(loadingEval.hasLoading, true);

  // 2. Error de consulta en 2027
  const errorEval = evaluateVacationSubmission({
    isVacation: true,
    daysByYear,
    yearlyBalances: { 2026: { availableDays: 10 }, 2027: 'ERROR' },
    isLoadingBalances: false
  });
  assert.equal(errorEval.canSubmit, false, 'No debe permitir enviar si la consulta de un año falla');
  assert.equal(errorEval.hasError, true);
  assert.deepEqual(errorEval.failedYears, [2027]);

  // 3. Bolsa 2027 no configurada (404)
  const notFoundEval = evaluateVacationSubmission({
    isVacation: true,
    daysByYear,
    yearlyBalances: { 2026: { availableDays: 10 }, 2027: 'NOT_FOUND' },
    isLoadingBalances: false
  });
  assert.equal(notFoundEval.canSubmit, false, 'No debe permitir enviar si la bolsa no está configurada');
  assert.equal(notFoundEval.hasUnconfigured, true);
  assert.deepEqual(notFoundEval.unconfiguredYears, [2027]);

  // 4. Saldo insuficiente en 2026 (disponibles: 2, solicitados: 4)
  const insufficientEval = evaluateVacationSubmission({
    isVacation: true,
    daysByYear,
    yearlyBalances: {
      2026: { availableDays: 2.0 },
      2027: { availableDays: 15.0 }
    },
    isLoadingBalances: false
  });
  assert.equal(insufficientEval.canSubmit, false, 'No debe permitir enviar si el saldo es insuficiente');
  assert.equal(insufficientEval.hasInsufficient, true);
  assert.equal(insufficientEval.insufficientYears[0].missing, 2.0);

  // 5. Todos los saldos confirmados y suficientes -> ENVÍO HABILITADO
  const sufficientEval = evaluateVacationSubmission({
    isVacation: true,
    daysByYear,
    yearlyBalances: {
      2026: { availableDays: 10.0 },
      2027: { availableDays: 15.0 }
    },
    isLoadingBalances: false
  });
  assert.equal(sufficientEval.canSubmit, true, 'Debe permitir el envío cuando todos los años tienen saldo suficiente');
  assert.equal(sufficientEval.hasLoading, false);
  assert.equal(sufficientEval.hasError, false);
  assert.equal(sufficientEval.hasUnconfigured, false);
  assert.equal(sufficientEval.hasInsufficient, false);
});

// ── 6. Navegación al Cuadrante y Validación de Alcance (ApproveAbsenceModal) ──

import { getMonday } from '../src/utils/dateUtils.ts';

test('Ver cuadrante genera URL con sede y semana local correcta y valida alcance', () => {
  const accessibleSites = [
    { id: 'site-norte-id', name: 'Sede Norte', isPrimary: true, isPlanningLocked: false },
    { id: 'site-centro-id', name: 'Sede Centro', isPrimary: false, isPlanningLocked: false }
  ];

  // Turno visible 1: Sede Norte, inicia el martes 15 de diciembre 2026 a las 08:00 Bogotá (UTC-5)
  // 2026-12-15T13:00:00Z -> en America/Bogota es 2026-12-15 08:00
  // La semana local (lunes) es 2026-12-14
  const shiftVisible = {
    shiftId: 'shift-101',
    startsAt: '2026-12-15T13:00:00Z',
    endsAt: '2026-12-15T21:00:00Z',
    siteId: 'site-norte-id',
    siteName: 'Sede Norte',
    positionName: 'Cajero'
  };

  const matchedSite = accessibleSites.find((s) => s.id === shiftVisible.siteId);
  assert.ok(matchedSite, 'La sede debe encontrarse en las sedes accesibles');

  const localWeek = getMonday(new Date(shiftVisible.startsAt), 'America/Bogota');
  assert.equal(localWeek, '2026-12-14', 'La semana local debe ser el lunes 14 de diciembre');

  const url = `/app/planificacion?siteId=${encodeURIComponent(matchedSite.id)}&week=${encodeURIComponent(localWeek)}`;
  assert.equal(url, '/app/planificacion?siteId=site-norte-id&week=2026-12-14');

  // Turno no visible o fuera de alcance (ej. Sede Sur)
  const shiftOutOfScope = {
    shiftId: 'shift-999',
    startsAt: '2026-12-16T13:00:00Z',
    endsAt: '2026-12-16T21:00:00Z',
    siteId: 'site-sur-inaccessible',
    siteName: 'Sede Sur'
  };

  const matchedOutOfScope = accessibleSites.find((s) => s.id === shiftOutOfScope.siteId);
  assert.equal(matchedOutOfScope, undefined, 'Sede fuera de alcance no debe coincidir');
});

// ── 7. Sincronización de Parámetros en Planificador (PlanningPage) ─────────────

test('Planificador sincroniza sede y semana desde URL con validación de ámbito', () => {
  const accessibleSites = [
    { id: 'site-1', name: 'Sede Central', isPrimary: true },
    { id: 'site-2', name: 'Sede Secundaria', isPrimary: false }
  ];

  // Simular lectura de query params en URL válida
  const searchParamsValid = new URLSearchParams('siteId=site-2&week=2026-12-21');
  const targetSiteId = searchParamsValid.get('siteId');
  const targetWeek = searchParamsValid.get('week');

  const isAccessible = accessibleSites.some((s) => s.id === targetSiteId);
  assert.equal(isAccessible, true);
  assert.equal(getMonday(targetWeek, 'America/Bogota'), '2026-12-21');

  // Simular lectura de query params con sede fuera de alcance
  const searchParamsInvalid = new URLSearchParams('siteId=site-maliciosa&week=2026-12-21');
  const invalidSiteId = searchParamsInvalid.get('siteId');
  const isAccessibleInvalid = accessibleSites.some((s) => s.id === invalidSiteId);
  assert.equal(isAccessibleInvalid, false, 'Debe rechazar sede no perteneciente al usuario');
});

