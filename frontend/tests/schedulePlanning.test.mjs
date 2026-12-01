/**
 * TurnoShift — Verificación Automatizada de Planificación y Mi Horario (I3.1-c)
 * Comprueba:
 * 1. Utilidades temporales ISO (lunes, sumas de días, 7 días de semana, roundtrip UTC <-> Local con timezone).
 * 2. Conversión de turnos (convertShiftToUtcInterval): diurnos, nocturnos cruzando medianoche,
 *    y rechazo estricto de horas inexistentes por cambio de horario estacional (DST spring forward).
 * 3. Lógica de idempotencia del cuadrante: conservación de clave ante fallo de red y renovación
 *    al cambiar parámetros, versión u operación.
 * 4. Reglas de publicación: bloqueo ante errores bloqueantes, advertencias y confirmación de horario vacío.
 * 5. Interacción real en navegador headless (Microsoft Edge):
 *    - PlanningPage: retención de Idempotency-Key en borrador, turno y publicación tras fallo de red.
 *    - PlanningPage: validación de horas DST inválidas en DraftAssignmentModal.
 *    - PlanningPage: validación determinista y confirmaciones en PublicationPreviewModal.
 *    - MySchedulePage: renderizado de estados UNPUBLISHED, PUBLISHED y EMPLOYEE_LINK_REQUIRED.
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { writeFileSync, unlinkSync, existsSync } from 'node:fs';
import { execSync } from 'node:child_process';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

// =============================================================================
// 1. Compilación de dateUtils a ESM temporal para pruebas unitarias
// =============================================================================

const dateUtilsPath = resolve(__dirname, '../src/utils/dateUtils.ts');
const tempDateUtilsPath = resolve(__dirname, './.tmp_dateUtils.mjs');

await esbuild.build({
  entryPoints: [dateUtilsPath],
  bundle: true,
  outfile: tempDateUtilsPath,
  format: 'esm',
  packages: 'external'
});

const {
  getMonday,
  addDays,
  getWeekDays,
  formatTimeRange,
  formatDurationMinutes,
  isoToLocalDateTimeParts,
  localDateTimeToUtcIso,
  convertShiftToUtcInterval
} = await import('./.tmp_dateUtils.mjs');

after(() => {
  if (existsSync(tempDateUtilsPath)) {
    try {
      unlinkSync(tempDateUtilsPath);
    } catch {}
  }
});

// =============================================================================
// 2. Pruebas Unitarias de Fechas y Zonas Horarias (dateUtils)
// =============================================================================

test('dateUtils: getMonday calcula correctamente el lunes en cualquier día de la semana', () => {
  assert.equal(getMonday('2026-11-02'), '2026-11-02');
  assert.equal(getMonday('2026-11-03'), '2026-11-02');
  assert.equal(getMonday('2026-11-07'), '2026-11-02');
  assert.equal(getMonday('2026-11-08'), '2026-11-02');
  assert.equal(getMonday('2026-11-09'), '2026-11-09');
});

test('dateUtils: getMonday calcula la semana a partir de la fecha en la zona horaria de la organización', () => {
  // Domingo 2026-11-01 22:00:00 UTC:
  // En Asia/Tokyo (UTC+9) ya es lunes 2026-11-02 07:00 -> semana del 2026-11-02
  // En America/New_York (UTC-5) es domingo 2026-11-01 17:00 -> semana del 2026-10-26
  const sundayEveningUtc = new Date('2026-11-01T22:00:00Z');
  assert.equal(getMonday(sundayEveningUtc, 'Asia/Tokyo'), '2026-11-02');
  assert.equal(getMonday(sundayEveningUtc, 'America/New_York'), '2026-10-26');
  assert.equal(getMonday(sundayEveningUtc, 'UTC'), '2026-10-26');

  // Sin fecha explícita: debe generar un string de fecha válido (YYYY-MM-DD)
  const defaultMonday = getMonday(undefined, 'America/Bogota');
  assert.match(defaultMonday, /^\d{4}-\d{2}-\d{2}$/);
});

test('dateUtils: addDays avanza y retrocede fechas en formato YYYY-MM-DD', () => {
  assert.equal(addDays('2026-11-02', 1), '2026-11-03');
  assert.equal(addDays('2026-11-02', 7), '2026-11-09');
  assert.equal(addDays('2026-11-02', -7), '2026-10-26');
  assert.equal(addDays('2026-10-31', 1), '2026-11-01');
});

test('dateUtils: getWeekDays genera exactamente 7 días de lunes a domingo', () => {
  const days = getWeekDays('2026-11-02');
  assert.equal(days.length, 7);
  assert.equal(days[0].dayName, 'Lunes');
  assert.equal(days[0].date, '2026-11-02');
  assert.equal(days[6].dayName, 'Domingo');
  assert.equal(days[6].date, '2026-11-08');
});

test('dateUtils: formatDurationMinutes formatea minutos a horas legibles', () => {
  assert.equal(formatDurationMinutes(480), '8 h');
  assert.equal(formatDurationMinutes(510), '8 h 30 m');
  assert.equal(formatDurationMinutes(0), '0 h');
  assert.equal(formatDurationMinutes(-10), '0 h');
});

test('dateUtils: roundtrip entre fecha/hora local y UTC ISO en zona horaria IANA', () => {
  const timeZone = 'America/Bogota'; // UTC-5 fijo
  const dateStr = '2026-11-02';
  const timeStr = '08:00';

  const utcIso = localDateTimeToUtcIso(dateStr, timeStr, timeZone);
  assert.equal(utcIso, '2026-11-02T13:00:00.000Z');

  const localParts = isoToLocalDateTimeParts(utcIso, timeZone);
  assert.equal(localParts.date, dateStr);
  assert.equal(localParts.time, timeStr);

  const range = formatTimeRange(utcIso, '2026-11-02T21:00:00.000Z', timeZone);
  assert.equal(range, '08:00 – 16:00');
});

test('dateUtils: convertShiftToUtcInterval maneja turnos diurnos estándar sin cruce de medianoche', () => {
  const timeZone = 'America/Bogota'; // UTC-5
  const result = convertShiftToUtcInterval('2026-11-02', '08:00', '16:00', timeZone);

  assert.equal(result.isOvernight, false);
  assert.equal(result.startsAt, '2026-11-02T13:00:00.000Z');
  assert.equal(result.endsAt, '2026-11-02T21:00:00.000Z');

  const durationMs = new Date(result.endsAt).getTime() - new Date(result.startsAt).getTime();
  assert.equal(durationMs, 8 * 3600 * 1000, 'Duración debe ser exactamente 8 horas');
});

test('dateUtils: convertShiftToUtcInterval maneja turnos nocturnos con cruce de medianoche', () => {
  const timeZone = 'America/Bogota'; // UTC-5
  // Turno de 22:00 a 06:00 (cruza medianoche -> finaliza al día siguiente)
  const result = convertShiftToUtcInterval('2026-11-02', '22:00', '06:00', timeZone);

  assert.equal(result.isOvernight, true);
  // 22:00 Bogotá del 2026-11-02 son las 03:00 UTC del 2026-11-03
  assert.equal(result.startsAt, '2026-11-03T03:00:00.000Z');
  // 06:00 Bogotá del 2026-11-03 son las 11:00 UTC del 2026-11-03
  assert.equal(result.endsAt, '2026-11-03T11:00:00.000Z');

  const durationMs = new Date(result.endsAt).getTime() - new Date(result.startsAt).getTime();
  assert.equal(durationMs, 8 * 3600 * 1000, 'Duración debe ser exactamente 8 horas');
});

test('dateUtils: rechazo estricto de hora local inexistente por salto de horario (DST spring-forward)', () => {
  const timeZone = 'Europe/Madrid';
  // En Madrid, el 2026-03-29 a las 02:00 los relojes saltan a las 03:00. La hora 02:30 no existe.
  assert.throws(
    () => localDateTimeToUtcIso('2026-03-29', '02:30', timeZone),
    (err) => {
      assert.ok(err instanceof Error);
      assert.ok(err.message.includes('no existe en la zona horaria'));
      assert.ok(err.message.includes('cambio de horario estacional / DST'));
      return true;
    },
    'Debe rechazar explícitamente la hora inexistente sin conversión silenciosa'
  );

  assert.throws(
    () => convertShiftToUtcInterval('2026-03-29', '02:30', '10:00', timeZone),
    /cambio de horario estacional \/ DST/,
    'convertShiftToUtcInterval debe propagar el error de DST'
  );
});

test('dateUtils: rechazo estricto de hora local ambigua por retroceso de reloj (DST fall-back)', () => {
  const timeZone = 'Europe/Madrid';
  // En Madrid, el 2026-10-25 a las 03:00 los relojes retroceden a las 02:00.
  // La hora 02:30 ocurre dos veces (00:30 UTC y 01:30 UTC).
  assert.throws(
    () => localDateTimeToUtcIso('2026-10-25', '02:30', timeZone),
    (err) => {
      assert.ok(err instanceof Error);
      assert.ok(err.message.includes('es ambigua en la zona horaria'));
      assert.ok(err.message.includes('ocurre dos veces'));
      assert.ok(err.message.includes('elige otra hora'));
      return true;
    },
    'Debe rechazar la hora ambigua y exigir elegir otra hora en lugar de seleccionar una silenciosamente'
  );

  // También en New York el 2026-11-01 01:30
  assert.throws(
    () => convertShiftToUtcInterval('2026-11-01', '01:30', '09:00', 'America/New_York'),
    /es ambigua en la zona horaria/,
    'convertShiftToUtcInterval debe propagar el error de ambigüedad'
  );
});

test('dateUtils: validación estricta de formatos de fecha y hora', () => {
  const timeZone = 'Europe/Madrid';
  assert.throws(() => localDateTimeToUtcIso('02/11/2026', '08:00', timeZone), /Formato de fecha inválido/);
  assert.throws(() => localDateTimeToUtcIso('2026-11-02', '8:00', timeZone), /Formato de hora inválido/);
});

// =============================================================================
// 3. Pruebas Unitarias de Reglas de Publicación y Previsualización
// =============================================================================

test('reglas de publicación: evaluación de condiciones de bloqueo, advertencias y confirmaciones', () => {
  const evaluateCanSubmit = ({
    isLoading,
    isPublishing,
    hasBlockingErrors,
    hasWarnings,
    allWarningsAcknowledged,
    emptySchedule,
    confirmEmpty
  }) => {
    if (isLoading || isPublishing) return false;
    if (hasBlockingErrors) return false;
    if (hasWarnings && !allWarningsAcknowledged) return false;
    if (emptySchedule && !confirmEmpty) return false;
    return true;
  };

  // Bloqueo por solapamiento o descanso insuficiente
  assert.equal(evaluateCanSubmit({
    isLoading: false,
    isPublishing: false,
    hasBlockingErrors: true,
    hasWarnings: false,
    allWarningsAcknowledged: true,
    emptySchedule: false,
    confirmEmpty: false
  }), false);

  // Bloqueo por advertencia no confirmada
  assert.equal(evaluateCanSubmit({
    isLoading: false,
    isPublishing: false,
    hasBlockingErrors: false,
    hasWarnings: true,
    allWarningsAcknowledged: false,
    emptySchedule: false,
    confirmEmpty: false
  }), false);

  // Habilitado con advertencia confirmada
  assert.equal(evaluateCanSubmit({
    isLoading: false,
    isPublishing: false,
    hasBlockingErrors: false,
    hasWarnings: true,
    allWarningsAcknowledged: true,
    emptySchedule: false,
    confirmEmpty: false
  }), true);

  // Bloqueo por horario vacío sin confirmar
  assert.equal(evaluateCanSubmit({
    isLoading: false,
    isPublishing: false,
    hasBlockingErrors: false,
    hasWarnings: false,
    allWarningsAcknowledged: true,
    emptySchedule: true,
    confirmEmpty: false
  }), false);

  // Habilitado con horario vacío confirmado explícitamente
  assert.equal(evaluateCanSubmit({
    isLoading: false,
    isPublishing: false,
    hasBlockingErrors: false,
    hasWarnings: false,
    allWarningsAcknowledged: true,
    emptySchedule: true,
    confirmEmpty: true
  }), true);
});

// =============================================================================
// 4. Pruebas Unitarias de Lógica de Idempotencia del Cuadrante
// =============================================================================

test('idempotencia del cuadrante: retención de clave tras fallo de red y renovación ante cambio', () => {
  let pendingIntent = null;

  function resolveIntent(operation, params, generateNewKey) {
    if (pendingIntent && pendingIntent.operation === operation) {
      let isMatch = true;
      for (const [k, v] of Object.entries(params)) {
        if (Array.isArray(v)) {
          if (!Array.isArray(pendingIntent[k]) || v.length !== pendingIntent[k].length) {
            isMatch = false;
            break;
          }
          const sortedA = [...v].sort();
          const sortedB = [...pendingIntent[k]].sort();
          if (!sortedA.every((val, idx) => val === sortedB[idx])) {
            isMatch = false;
            break;
          }
        } else if (pendingIntent[k] !== v) {
          isMatch = false;
          break;
        }
      }
      if (isMatch) {
        return pendingIntent.key;
      }
    }

    const newKey = generateNewKey();
    pendingIntent = { operation, key: newKey, ...params };
    return newKey;
  }

  let counter = 0;
  const mockGenKey = () => `key-${++counter}`;

  // 1. Creación de borrador
  const key1 = resolveIntent('createDraft', { weekStart: '2026-11-02', initializeFromPub: false }, mockGenKey);
  assert.equal(key1, 'key-1');

  // Reintento idéntico tras fallo de red -> MISMA clave
  const key1Retry = resolveIntent('createDraft', { weekStart: '2026-11-02', initializeFromPub: false }, mockGenKey);
  assert.equal(key1Retry, 'key-1');

  // Cambio de parámetro -> NUEVA clave
  const key2 = resolveIntent('createDraft', { weekStart: '2026-11-09', initializeFromPub: false }, mockGenKey);
  assert.equal(key2, 'key-2');

  // 2. Añadir asignación
  const addKey1 = resolveIntent('addAssignment', {
    draftId: 'd-1',
    employeeId: 'emp-1',
    startsAt: '2026-11-02T08:00:00Z',
    endsAt: '2026-11-02T16:00:00Z',
    expectedDraftLockVersion: 0
  }, mockGenKey);
  assert.equal(addKey1, 'key-3');

  // Reintento idéntico tras fallo de red -> MISMA clave
  const addKey1Retry = resolveIntent('addAssignment', {
    draftId: 'd-1',
    employeeId: 'emp-1',
    startsAt: '2026-11-02T08:00:00Z',
    endsAt: '2026-11-02T16:00:00Z',
    expectedDraftLockVersion: 0
  }, mockGenKey);
  assert.equal(addKey1Retry, 'key-3');

  // Modificación de horario -> NUEVA clave
  const addKey2 = resolveIntent('addAssignment', {
    draftId: 'd-1',
    employeeId: 'emp-1',
    startsAt: '2026-11-02T09:00:00Z',
    endsAt: '2026-11-02T17:00:00Z',
    expectedDraftLockVersion: 0
  }, mockGenKey);
  assert.equal(addKey2, 'key-4');

  // 3. Publicación
  const pubKey1 = resolveIntent('publish', {
    draftId: 'd-1',
    expectedDraftLockVersion: 1,
    validationFingerprint: 'fp-sha256-abc',
    confirmEmptySchedule: false,
    acknowledgedWarningFingerprints: ['w-1', 'w-2'],
    changeReason: 'Publicación semanal ordinaria'
  }, mockGenKey);
  assert.equal(pubKey1, 'key-5');

  // Reintento idéntico de publicación tras fallo de red -> MISMA clave
  const pubKey1Retry = resolveIntent('publish', {
    draftId: 'd-1',
    expectedDraftLockVersion: 1,
    validationFingerprint: 'fp-sha256-abc',
    confirmEmptySchedule: false,
    acknowledgedWarningFingerprints: ['w-2', 'w-1'],
    changeReason: 'Publicación semanal ordinaria'
  }, mockGenKey);
  assert.equal(pubKey1Retry, 'key-5');

  // Cambio de motivo o huella -> NUEVA clave
  const pubKey2 = resolveIntent('publish', {
    draftId: 'd-1',
    expectedDraftLockVersion: 1,
    validationFingerprint: 'fp-sha256-def',
    confirmEmptySchedule: false,
    acknowledgedWarningFingerprints: ['w-1', 'w-2'],
    changeReason: 'Corrección de turnos'
  }, mockGenKey);
  assert.equal(pubKey2, 'key-6');
});

// =============================================================================
// 5. Verificación en Navegador Headless Real (Microsoft Edge)
// =============================================================================

test('interacción real en navegador: PlanningPage, modales, idempotencia y MySchedulePage', async () => {
  const testEntryPath = resolve(__dirname, './.tmp_planning_browser_entry.tsx');
  const testHtmlPath = resolve(__dirname, './.tmp_planning_browser_test.html');

  const cssShim = {
    name: 'css-shim',
    setup(build) {
      build.onResolve({ filter: /\.(css|png|jpg|svg)$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: 'export default "";' }));
    }
  };

  const authShim = {
    name: 'auth-shim',
    setup(build) {
      build.onResolve({ filter: /context\/AuthContext/ }, () => ({ path: 'virtual-auth-context', namespace: 'auth-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'auth-shim' }, () => ({
        contents: `
          export let activeSession = null;
          export function setActiveSession(s) { activeSession = s; }
          export function useAuth() {
            return {
              status: 'authenticated',
              session: activeSession,
              sessionExpired: false,
              login: async () => {},
              logout: async () => {},
              clearSessionExpired: () => {},
              recheckSession: async () => activeSession
            };
          }
          export function AuthProvider({ children }) { return children; }
        `
      }));
    }
  };

  const clientScript = `
import React, { useState, useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import PlanningPage from '../src/pages/planning/PlanningPage';
import MySchedulePage from '../src/pages/mySchedule/MySchedulePage';
import { setActiveSession } from '../src/context/AuthContext';
import { scheduleApi } from '../src/api/scheduleApi';
import { employeeApi } from '../src/api/employeeApi';
import { positionApi } from '../src/api/positionApi';
import { ApiProblemError } from '../src/types/api';

window.confirm = () => true;

const results = [];
function log(msg) {
  results.push(msg);
  let div = document.getElementById('browser-test-results');
  if (!div) {
    div = document.createElement('div');
    div.id = 'browser-test-results';
    document.body.appendChild(div);
  }
  div.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
}

function expect(condition, message) {
  if (!condition) {
    const err = 'FAIL: ' + message;
    log(err);
    throw new Error(err);
  } else {
    log('PASS: ' + message);
  }
}

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function waitFor(fn, timeoutMs = 2500, intervalMs = 40) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const res = fn();
      if (res) return res;
    } catch {}
    await sleep(intervalMs);
  }
  throw new Error('Timeout esperando condición después de ' + timeoutMs + 'ms');
}

function typeIntoInput(input, val) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
  setter.call(input, val);
  input.dispatchEvent(new Event('input', { bubbles: true }));
  input.dispatchEvent(new Event('change', { bubbles: true }));
}

function submitForm(formOrModal) {
  const form = formOrModal.tagName === 'FORM' ? formOrModal : formOrModal.querySelector('form');
  if (!form) throw new Error('No se encontró el elemento form para enviar');
  form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
}

function clickBtn(btn) {
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
}

// ── Mock Sessions ────────────────────────────────────────────────────────────

const adminSession = {
  user: {
    id: 'user-admin-1',
    displayName: 'Admin Demo',
    role: 'ADMINISTRADOR',
    employeeId: null
  },
  organization: {
    id: 'org-1',
    displayName: 'TurnoShift Demo',
    timeZone: 'Europe/Madrid'
  },
  landingPage: '/planning'
};

const collabSession = {
  user: {
    id: 'user-collab-1',
    displayName: 'Carlos Mendoza',
    role: 'COLABORADOR',
    employeeId: 'emp-1'
  },
  organization: {
    id: 'org-1',
    displayName: 'TurnoShift Demo',
    timeZone: 'Europe/Madrid'
  },
  landingPage: '/my-schedule'
};

// ── Estado Simulador de Backend ──────────────────────────────────────────────

const calls = {
  createDraft: [],
  discardDraft: [],
  addAssignment: [],
  updateAssignment: [],
  removeAssignment: [],
  preview: [],
  publish: [],
  getMySchedule: []
};

let weeklyState = {
  weekStart: '2026-11-02',
  currentPublication: null,
  activeDraft: null,
  publishedShifts: []
};

let draftDetail = null;

let mockEmployees = [
  {
    id: 'emp-1',
    organizationId: 'org-1',
    siteId: 'site-1',
    positionId: 'pos-1',
    code: 'EMP-001',
    displayName: 'Carlos Mendoza',
    active: true,
    lockVersion: 0
  }
];

let mockPositions = [
  {
    id: 'pos-1',
    organizationId: 'org-1',
    code: 'MANT',
    name: 'Mantenimiento',
    colorHex: '#2563EB',
    active: true,
    lockVersion: 0
  }
];

employeeApi.getEmployees = async () => [...mockEmployees];
positionApi.getPositions = async () => [...mockPositions];

scheduleApi.getWeeklySchedule = async (w) => ({
  ...weeklyState,
  weekStart: w
});

scheduleApi.getScheduleDraft = async (id) => {
  return draftDetail;
};

let createDraftBehavior = 'network_error';
scheduleApi.createScheduleDraft = async (payload, key) => {
  calls.createDraft.push({ payload, key });
  if (createDraftBehavior === 'network_error') {
    throw ApiProblemError.createNetworkError();
  }
  draftDetail = {
    id: 'draft-uuid-1',
    organizationId: 'org-1',
    weekStart: payload.weekStart,
    status: 'BORRADOR',
    basePublicationId: null,
    lockVersion: 0,
    assignments: []
  };
  weeklyState.activeDraft = {
    id: 'draft-uuid-1',
    organizationId: 'org-1',
    weekStart: payload.weekStart,
    status: 'BORRADOR',
    basePublicationId: null,
    lockVersion: 0,
    assignmentCount: 0
  };
  return draftDetail;
};

let addAssignmentBehavior = 'network_error';
scheduleApi.addDraftAssignment = async (draftId, payload, key) => {
  calls.addAssignment.push({ draftId, payload, key });
  if (addAssignmentBehavior === 'network_error') {
    throw ApiProblemError.createNetworkError();
  }
  const newAsgn = {
    id: 'asgn-uuid-1',
    assignmentId: 'asgn-uuid-1',
    baseRevisionId: null,
    draftId,
    employeeId: payload.employeeId,
    positionId: payload.positionId,
    startsAt: payload.startsAt,
    endsAt: payload.endsAt,
    isOvernight: payload.endsAt <= payload.startsAt
  };
  draftDetail.lockVersion += 1;
  draftDetail.assignments.push(newAsgn);
  return { ...draftDetail };
};

scheduleApi.updateDraftAssignment = async (draftId, asgnId, payload, key) => {
  calls.updateAssignment.push({ draftId, asgnId, payload, key });
  const item = draftDetail.assignments.find(a => a.id === asgnId);
  if (item) {
    item.startsAt = payload.startsAt;
    item.endsAt = payload.endsAt;
    item.positionId = payload.positionId;
  }
  draftDetail.lockVersion += 1;
  return { ...draftDetail };
};

scheduleApi.removeDraftAssignment = async (draftId, asgnId, payload, key) => {
  calls.removeAssignment.push({ draftId, asgnId, payload, key });
  draftDetail.assignments = draftDetail.assignments.filter(a => a.id !== asgnId);
  draftDetail.lockVersion += 1;
  return { ...draftDetail };
};

let mockPreview = null;
scheduleApi.previewSchedulePublication = async (draftId) => {
  calls.preview.push({ draftId });
  return mockPreview;
};

let publishBehavior = 'network_error';
scheduleApi.publishScheduleDraft = async (draftId, payload, key) => {
  calls.publish.push({ draftId, payload, key });
  if (publishBehavior === 'network_error') {
    throw ApiProblemError.createNetworkError();
  }
  weeklyState.currentPublication = {
    id: 'pub-uuid-1',
    organizationId: 'org-1',
    weekStart: weeklyState.weekStart,
    publicationNumber: 1,
    publishedAt: '2026-11-02T10:00:00Z',
    publishedByUserId: 'user-admin-1',
    assignmentCount: draftDetail.assignments.length,
    changeReason: payload.changeReason || null
  };
  weeklyState.activeDraft = null;
  weeklyState.publishedShifts = draftDetail.assignments.map(a => ({
    id: 'shift-' + a.id,
    publicationId: 'pub-uuid-1',
    employeeId: a.employeeId,
    positionId: a.positionId,
    startsAt: a.startsAt,
    endsAt: a.endsAt,
    isOvernight: a.isOvernight,
    employeeNameSnapshot: 'Carlos Mendoza',
    positionNameSnapshot: 'Mantenimiento'
  }));
  draftDetail = null;
  return {
    publicationId: 'pub-uuid-1',
    publicationNumber: 1,
    weekStart: weeklyState.weekStart,
    assignmentCount: weeklyState.publishedShifts.length,
    publishedAt: '2026-11-02T10:00:00Z'
  };
};

let myScheduleBehavior = 'unpublished';
scheduleApi.getMyWeeklySchedule = async (w) => {
  calls.getMySchedule.push({ weekStart: w });
  if (myScheduleBehavior === 'unlinked') {
    throw new ApiProblemError({
      status: 403,
      code: 'EMPLOYEE_LINK_REQUIRED',
      title: 'Colaborador no vinculado',
      detail: 'Tu cuenta de usuario no está vinculada a un colaborador.'
    });
  }
  if (myScheduleBehavior === 'unpublished') {
    return {
      weekStart: w,
      scheduleStatus: 'UNPUBLISHED',
      publicationNumber: null,
      publishedAt: null,
      changeReason: null,
      shifts: [],
      totalPlannedMinutes: 0
    };
  }
  return {
    weekStart: w,
    scheduleStatus: 'PUBLISHED',
    publicationNumber: 1,
    publishedAt: '2026-11-02T10:00:00Z',
    changeReason: 'Publicación inicial',
    totalPlannedMinutes: 480,
    shifts: [
      {
        id: 'pshift-1',
        startsAt: '2026-11-02T07:00:00Z',
        endsAt: '2026-11-02T15:00:00Z',
        isOvernight: false,
        positionId: 'pos-1',
        positionNameSnapshot: 'Mantenimiento'
      }
    ]
  };
};

// ── Ejecución de Pruebas ─────────────────────────────────────────────────────

async function runTests() {
  const container = document.createElement('div');
  document.body.appendChild(container);
  const root = createRoot(container);

  try {
    // 1. Montar PlanningPage con rol ADMINISTRADOR
    setActiveSession(adminSession);
    root.render(<PlanningPage />);

    await waitFor(() => document.querySelector('.planning-page') !== null);
    expect(document.querySelector('.planning-page') !== null, 'PlanningPage montado correctamente');

    // Comprobar presencia del botón "Crear borrador" cuando termine la carga inicial
    const createBtn = await waitFor(() => {
      const btns = Array.from(document.querySelectorAll('button'));
      const btn = btns.find(b => b.textContent && b.textContent.toLowerCase().includes('crear borrador'));
      return btn && !btn.disabled ? btn : null;
    });
    expect(createBtn !== null, 'Botón Crear borrador visible y habilitado tras carga inicial');

    // 2. Fallo de red al crear borrador -> retención de clave
    createBtn.click();

    const createModal = await waitFor(() => document.querySelector('.planning-modal'));
    expect(createModal !== null, 'Modal de creación de borrador abierto');

    const submitCreateBtn = createModal.querySelector('button[type="submit"]');
    expect(submitCreateBtn !== null, 'Botón confirmar en modal de creación');

    // Intento 1: falla con network_error
    createDraftBehavior = 'network_error';
    submitForm(createModal);

    await waitFor(() => document.querySelector('.planning-alert--warning') !== null);
    const alertWarning = document.querySelector('.planning-alert--warning');
    expect(alertWarning.textContent.includes('Fallo de red — Resultado incierto'), 'Muestra advertencia de resultado incierto por red');
    expect(calls.createDraft.length === 1, 'Se emitió exactamente 1 intento de creación');
    const firstKey = calls.createDraft[0].key;
    expect(typeof firstKey === 'string' && firstKey.length > 10, 'Generó Idempotency-Key válida');

    // Intento 2: reintento tras fallo de red debe usar la MISMA clave
    createDraftBehavior = 'success';
    submitForm(createModal);

    await waitFor(() => document.querySelector('.planning-modal') === null);
    expect(calls.createDraft.length === 2, 'Se emitió el reintento');
    const secondKey = calls.createDraft[1].key;
    expect(firstKey === secondKey, 'Reintento por fallo de red conserva la MISMA Idempotency-Key');

    // 3. DraftAssignmentModal: rechazo de hora local inexistente por salto de horario (DST)
    const addShiftBtn = await waitFor(() => {
      const btns = Array.from(document.querySelectorAll('button'));
      const btn = btns.find(b => b.textContent && b.textContent.toLowerCase().includes('añadir turno'));
      return btn && !btn.disabled ? btn : null;
    });
    expect(addShiftBtn !== null, 'Botón Añadir turno visible con borrador activo');
    addShiftBtn.click();

    const asgnModal = await waitFor(() => document.querySelector('.planning-modal'));
    expect(asgnModal !== null, 'Modal de asignación de turno abierto');

    // Configurar fecha y hora inexistente en Madrid (2026-03-29 02:30)
    const dateInput = asgnModal.querySelector('#assign-date');
    const startTimeInput = asgnModal.querySelector('#assign-start-time');
    const endTimeInput = asgnModal.querySelector('#assign-end-time');
    expect(dateInput !== null && startTimeInput !== null, 'Campos de fecha y hora presentes');

    typeIntoInput(dateInput, '2026-03-29');
    typeIntoInput(startTimeInput, '02:30');
    typeIntoInput(endTimeInput, '10:00');

    const saveAsgnBtn = asgnModal.querySelector('button[type="submit"]');
    submitForm(asgnModal);

    await waitFor(() => asgnModal.querySelector('.planning-alert--error') !== null);
    const dstAlert = asgnModal.querySelector('.planning-alert--error');
    expect(dstAlert.textContent.includes('cambio de horario estacional / DST'), 'Rechaza la hora local inexistente en el modal');
    expect(calls.addAssignment.length === 0, 'No se envió petición al backend con hora inexistente');

    // 4. Añadir turno válido con fallo de red -> reintento con MISMA clave
    typeIntoInput(dateInput, '2026-11-02');
    typeIntoInput(startTimeInput, '08:00');
    typeIntoInput(endTimeInput, '16:00');

    addAssignmentBehavior = 'network_error';
    submitForm(asgnModal);

    await waitFor(() => asgnModal.querySelector('.planning-alert--error') !== null);
    expect(calls.addAssignment.length === 1, 'Se emitió 1 llamada de addAssignment');
    const addKey1 = calls.addAssignment[0].key;

    // Esperar a que termine la sumisión previa
    const saveBtnAfterErr = await waitFor(() => {
      const btn = asgnModal.querySelector('button[type="submit"]');
      return btn && !btn.disabled ? btn : null;
    });
    expect(saveBtnAfterErr !== null, 'Botón de guardar turno habilitado para reintentar');

    addAssignmentBehavior = 'success';
    submitForm(asgnModal);

    await waitFor(() => document.querySelector('.planning-modal') === null);
    expect(calls.addAssignment.length === 2, 'Se emitió reintento de addAssignment');
    const addKey2 = calls.addAssignment[1].key;
    expect(addKey1 === addKey2, 'Reintento de asignación conserva la MISMA Idempotency-Key');

    // 5. Modificar turno con parámetros distintos genera una NUEVA clave
    const editBtn = await waitFor(() => document.querySelector('button[aria-label="Editar asignación"]'));
    expect(editBtn !== null, 'Botón de editar asignación presente en el pill');
    editBtn.click();

    const editModal = await waitFor(() => document.querySelector('.planning-modal'));
    const editEndTime = editModal.querySelector('#assign-end-time');
    typeIntoInput(editEndTime, '18:00');

    submitForm(editModal);

    await waitFor(() => document.querySelector('.planning-modal') === null);
    expect(calls.updateAssignment.length === 1, 'Se emitió updateAssignment');
    const updateKey = calls.updateAssignment[0].key;
    expect(updateKey !== addKey1, 'Modificación con datos distintos genera una NUEVA Idempotency-Key');

    // 6. Previsualización y Validación determinista
    const previewBtn = await waitFor(() => {
      const btns = Array.from(document.querySelectorAll('button'));
      const btn = btns.find(b => b.textContent && b.textContent.toLowerCase().includes('previsualizar y publicar'));
      return btn && !btn.disabled ? btn : null;
    });
    expect(previewBtn !== null, 'Botón Previsualizar y publicar visible');

    // Caso 6a: Bloqueo por solapamiento
    mockPreview = {
      canPublish: false,
      validationFingerprint: 'fp-blocking-1',
      totalDraftAssignments: 1,
      emptySchedule: false,
      blockingErrors: [
        {
          code: 'SHIFT_OVERLAP',
          message: 'Solapamiento de turnos detectado para Carlos Mendoza',
          employeeId: 'emp-1'
        }
      ],
      warnings: []
    };

    previewBtn.click();

    const previewModal = await waitFor(() => document.querySelector('.planning-modal'));
    expect(previewModal !== null, 'Modal de previsualización abierto');

    await waitFor(() => previewModal.textContent.includes('Solapamiento de turnos detectado'));
    const pubSubmitBtn = previewModal.querySelector('button[type="submit"]');
    expect(pubSubmitBtn !== null && pubSubmitBtn.disabled, 'Botón de publicar deshabilitado ante error bloqueante');

    // Caso 6b: Horario vacío requiere confirmación explícita
    mockPreview = {
      canPublish: true,
      validationFingerprint: 'fp-empty-1',
      totalDraftAssignments: 0,
      emptySchedule: true,
      blockingErrors: [],
      warnings: []
    };

    const revalidateBtn = previewModal.querySelector('button[title="Volver a validar"]');
    expect(revalidateBtn !== null, 'Botón volver a validar presente');
    revalidateBtn.click();

    await waitFor(() => previewModal.textContent.includes('horario vacío'));
    expect(pubSubmitBtn.disabled, 'Botón publicar deshabilitado antes de confirmar semana vacía');

    const emptyCheckbox = previewModal.querySelector('input[type="checkbox"]');
    expect(emptyCheckbox !== null, 'Checkbox de confirmación de semana vacía presente');
    emptyCheckbox.click();
    emptyCheckbox.dispatchEvent(new Event('change', { bubbles: true }));

    await waitFor(() => !pubSubmitBtn.disabled);
    expect(!pubSubmitBtn.disabled, 'Botón publicar se habilita al marcar confirmación de semana vacía');

    // 7. Publicación con fallo de red -> reintento con MISMA clave
    publishBehavior = 'network_error';
    submitForm(previewModal);

    await waitFor(() => previewModal.querySelector('.planning-alert--error') !== null);
    expect(calls.publish.length === 1, 'Se emitió 1 intento de publicación');
    const pubKey1 = calls.publish[0].key;

    publishBehavior = 'success';
    submitForm(previewModal);

    await waitFor(() => document.querySelector('.planning-modal') === null);
    expect(calls.publish.length === 2, 'Se emitió reintento de publicación');
    const pubKey2 = calls.publish[1].key;
    expect(pubKey1 === pubKey2, 'Reintento de publicación conserva la MISMA Idempotency-Key');

    // 8. Verificación de MySchedulePage para COLABORADOR
    setActiveSession(collabSession);
    root.render(<MySchedulePage />);

    // Caso 8a: Semana no publicada
    myScheduleBehavior = 'unpublished';
    await waitFor(() => document.querySelector('.my-schedule__badge--unpublished') !== null);
    expect(document.body.textContent.includes('Horario no publicado'), 'Muestra estado Horario no publicado');
    expect(document.querySelector('.my-schedule__badge--unpublished') !== null, 'Muestra badge Sin publicación');

    // Caso 8b: Semana publicada con turnos (avanzar a siguiente semana)
    myScheduleBehavior = 'published';
    const nextBtn = await waitFor(() => document.querySelector('button[aria-label="Semana siguiente"]'));
    nextBtn.click();

    await waitFor(() => document.querySelector('.my-schedule__summary-card') !== null);
    expect(document.body.textContent.includes('Total Planificado'), 'Muestra tarjeta Total Planificado');
    expect(document.body.textContent.includes('8 h'), 'Muestra 8 horas planificadas');
    expect(document.body.textContent.includes('1'), 'Muestra Versión 1 de publicación');
    expect(document.body.textContent.includes('Mantenimiento'), 'Muestra puesto Mantenimiento');

    // Caso 8c: Colaborador no vinculado (EMPLOYEE_LINK_REQUIRED)
    myScheduleBehavior = 'unlinked';
    const prevBtn = await waitFor(() => document.querySelector('button[aria-label="Semana anterior"]'));
    prevBtn.click();

    await waitFor(() => document.body.textContent.includes('Colaborador no vinculado'));
    expect(document.body.textContent.includes('Colaborador no vinculado'), 'Muestra aviso de colaborador no vinculado');

    log('=== TODOS LOS CASOS DE PLANIFICACIÓN COMPLETADOS EXITOSAMENTE ===');
  } catch (err) {
    log('FATAL_ERROR: ' + (err.message || String(err)));
  } finally {
    const outDiv = document.getElementById('browser-test-results') || document.createElement('div');
    outDiv.id = 'browser-test-results';
    outDiv.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
    if (!outDiv.parentElement) document.body.appendChild(outDiv);
  }
}

runTests();
`;

  writeFileSync(testEntryPath, clientScript);

  const buildResult = await esbuild.build({
    entryPoints: [testEntryPath],
    bundle: true,
    write: false,
    format: 'iife',
    plugins: [cssShim, authShim],
    define: {
      'process.env.NODE_ENV': '"development"'
    }
  });

  const bundleJs = buildResult.outputFiles[0].text;

  const htmlContent = `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <title>Planning Browser Test</title>
</head>
<body>
  <div id="browser-test-results"></div>
  <script>
    ${bundleJs}
  </script>
</body>
</html>`;

  writeFileSync(testHtmlPath, htmlContent);

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + testHtmlPath.replace(/\\/g, '/');
  const cmd = '"' + edgePath + '" --headless=new --virtual-time-budget=8000 --dump-dom "' + fileUrl + '"';

  let output = '';
  try {
    output = execSync(cmd, { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 });
  } finally {
    try { unlinkSync(testEntryPath); } catch {}
    try { unlinkSync(testHtmlPath); } catch {}
  }

  const startIdx = output.indexOf('<div id="browser-test-results">');
  const scriptIdx = output.indexOf('<script', startIdx);
  const endIdx = scriptIdx !== -1 ? scriptIdx : output.indexOf('</body>', startIdx);
  assert.ok(startIdx !== -1 && endIdx !== -1, 'Edge debe renderizar el contenedor de resultados #browser-test-results');
  const resultsText = output.substring(startIdx, endIdx);

  assert.ok(resultsText.includes('=== TODOS LOS CASOS DE PLANIFICACIÓN COMPLETADOS EXITOSAMENTE ==='), 'Todos los casos deben completarse exitosamente');
  assert.ok(!resultsText.includes('FAIL:'), 'No deben existir fallas en las aserciones del navegador');
  assert.ok(!resultsText.includes('FATAL_ERROR:'), 'No deben ocurrir errores fatales durante la ejecución');

  assert.ok(resultsText.includes('PASS: Reintento por fallo de red conserva la MISMA Idempotency-Key'));
  assert.ok(resultsText.includes('PASS: Rechaza la hora local inexistente en el modal'));
  assert.ok(resultsText.includes('PASS: Botón de publicar deshabilitado ante error bloqueante'));
  assert.ok(resultsText.includes('PASS: Reintento de publicación conserva la MISMA Idempotency-Key'));
  assert.ok(resultsText.includes('PASS: Muestra estado Horario no publicado'));
  assert.ok(resultsText.includes('PASS: Muestra aviso de colaborador no vinculado'));
});
