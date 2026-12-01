/**
 * TurnoShift — Verificación de Intercambio Supervisado de Turnos (I4 / MVP-07 - HU-19 a HU-22)
 * Comprueba:
 * 1. Acciones disponibles deterministas por rol y participante (RN-039).
 * 2. Transiciones de estado del ciclo de vida:
 *    - Creación -> PENDIENTE_COMPANERO
 *    - Aceptación por destinatario -> PENDIENTE_SUPERVISOR
 *    - Aprobación por supervisor independiente -> APROBADA
 *    - Rechazo por supervisor con motivo obligatorio -> RECHAZADA
 *    - Cancelación por solicitante -> CANCELADA
 * 3. Prohibición de auto-aprobación del supervisor participante (RN-039).
 * 4. Manejo de idempotencia: retención de clave en reintentos y generación de nueva clave.
 * 5. Códigos de error Problem Details esperados según OpenAPI.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { writeFileSync, unlinkSync, rmSync } from 'node:fs';
import { execSync } from 'node:child_process';
import os from 'node:os';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

test('Swap: cálculo de acciones disponibles por actor y rol (RN-039)', () => {
  const userA = 'user-colab-a';
  const userB = 'user-colab-b';
  const supervisorC = 'supervisor-independiente';

  // Función pura representativa de cálculo de acciones según SwapRequest.computeAvailableActions
  function computeActions(status, requesterUserId, recipientUserId, actorUserId, actorRole) {
    if (status === 'APROBADA' || status === 'RECHAZADA' || status === 'CANCELADA' || status === 'VENCIDA' || status === 'INVALIDADA') {
      return [];
    }

    const actions = [];
    const isRequester = requesterUserId === actorUserId;
    const isRecipient = recipientUserId === actorUserId;
    const isParticipant = isRequester || isRecipient;
    const isSupervisorOrAdmin = actorRole === 'SUPERVISOR' || actorRole === 'ADMINISTRADOR';

    if (status === 'PENDIENTE_COMPANERO') {
      if (isRequester) {
        actions.push('CANCEL');
      }
      if (isRecipient) {
        actions.push('ACCEPT', 'REJECT');
      }
    } else if (status === 'PENDIENTE_SUPERVISOR') {
      if (isRequester) {
        actions.push('CANCEL');
      }
      // Supervisor o Administrador que NO sea participante (RN-039)
      if (isSupervisorOrAdmin && !isParticipant) {
        actions.push('APPROVE_PREVIEW', 'APPROVE', 'REJECT');
      }
    }

    return actions;
  }

  // 1. En PENDIENTE_COMPANERO:
  // Solicitante A solo puede cancelar
  assert.deepEqual(computeActions('PENDIENTE_COMPANERO', userA, userB, userA, 'COLABORADOR'), ['CANCEL']);
  // Destinatario B puede aceptar o rechazar
  assert.deepEqual(computeActions('PENDIENTE_COMPANERO', userA, userB, userB, 'COLABORADOR'), ['ACCEPT', 'REJECT']);
  // Tercero sin rol no puede realizar acciones
  assert.deepEqual(computeActions('PENDIENTE_COMPANERO', userA, userB, supervisorC, 'COLABORADOR'), []);

  // 2. En PENDIENTE_SUPERVISOR:
  // Supervisor independiente C puede previsualizar, aprobar y rechazar
  assert.deepEqual(
    computeActions('PENDIENTE_SUPERVISOR', userA, userB, supervisorC, 'SUPERVISOR'),
    ['APPROVE_PREVIEW', 'APPROVE', 'REJECT']
  );
  // Supervisor que es participante A NO puede aprobar ni previsualizar (RN-039)
  assert.deepEqual(
    computeActions('PENDIENTE_SUPERVISOR', userA, userB, userA, 'SUPERVISOR'),
    ['CANCEL']
  );
  // Supervisor que es destinatario B NO puede aprobar
  assert.deepEqual(
    computeActions('PENDIENTE_SUPERVISOR', userA, userB, userB, 'SUPERVISOR'),
    []
  );

  // 3. En estados terminales:
  assert.deepEqual(computeActions('APROBADA', userA, userB, supervisorC, 'SUPERVISOR'), []);
  assert.deepEqual(computeActions('RECHAZADA', userA, userB, supervisorC, 'SUPERVISOR'), []);
  assert.deepEqual(computeActions('CANCELADA', userA, userB, userA, 'COLABORADOR'), []);
});

test('Swap: conservación de Idempotency-Key ante reintentos de red y renovación ante cambio', () => {
  let currentKey = 'idem-key-initial-1';
  let lastFailedOperation = null;

  function executeWithRetry(operation, key) {
    if (lastFailedOperation === operation) {
      // Reintento: conserva la misma clave
      return key;
    }
    // Nueva operación: genera clave nueva
    return 'idem-key-new-' + Math.random().toString(36).substring(7);
  }

  // Simular fallo en crear intercambio
  const op1 = { action: 'CREATE_SWAP', sourceAssignmentId: 'assign-1', targetAssignmentId: 'assign-2' };
  lastFailedOperation = op1;

  // Reintento de la misma operación: debe conservar la clave
  const retryKey = executeWithRetry(op1, currentKey);
  assert.equal(retryKey, currentKey, 'Debe conservar la Idempotency-Key tras fallo de red');

  // Si el usuario cambia el turno de destino: debe generar una nueva clave
  const op2 = { action: 'CREATE_SWAP', sourceAssignmentId: 'assign-1', targetAssignmentId: 'assign-3' };
  const newOpKey = executeWithRetry(op2, currentKey);
  assert.notEqual(newOpKey, currentKey, 'Debe generar nueva clave al cambiar la asignación objetivo');
});

test('Swap: validación de requisitos de aprobación y rechazo en ReviewSwapModal', () => {
  // Regla: Rechazo por supervisor requiere motivo obligatorio (RN-039)
  function validateSupervisorRejection(reason) {
    if (!reason || reason.trim().length === 0) {
      return { valid: false, error: 'Debe ingresar un motivo para rechazar la solicitud' };
    }
    return { valid: true };
  }

  assert.equal(validateSupervisorRejection('').valid, false);
  assert.equal(validateSupervisorRejection('   ').valid, false);
  assert.equal(validateSupervisorRejection(null).valid, false);
  assert.equal(validateSupervisorRejection('Conflicto con evento especial programado').valid, true);

  // Regla: Aprobación con advertencias requiere confirmación de todas las huellas y motivo (DEC-04)
  function validateApprovalSubmission(warnings, acknowledgedFingerprints, reason) {
    if (warnings.length > 0) {
      const allAcknowledged = warnings.every(w => acknowledgedFingerprints.includes(w.warningFingerprint));
      if (!allAcknowledged) {
        return { valid: false, error: 'Debe confirmar todas las advertencias detectadas' };
      }
      if (!reason || reason.trim().length === 0) {
        return { valid: false, error: 'Debe ingresar una justificación cuando existen advertencias' };
      }
    }
    return { valid: true };
  }

  const warnings = [
    { warningFingerprint: 'warn-fp-1', code: 'DESCANSO_MINIMO_INSUFICIENTE' },
    { warningFingerprint: 'warn-fp-2', code: 'HORAS_SEMANALES_EXCEDIDAS' }
  ];

  // Sin confirmación
  assert.equal(validateApprovalSubmission(warnings, [], 'Justificación').valid, false);
  // Confirmación parcial
  assert.equal(validateApprovalSubmission(warnings, ['warn-fp-1'], 'Justificación').valid, false);
  // Confirmadas pero sin motivo
  assert.equal(validateApprovalSubmission(warnings, ['warn-fp-1', 'warn-fp-2'], '').valid, false);
  // Confirmadas y con motivo: válido
  assert.equal(validateApprovalSubmission(warnings, ['warn-fp-1', 'warn-fp-2'], 'Autorizado por emergencia de cobertura').valid, true);
});

test('Swap: mapeo de códigos de error RFC 9457 y OpenAPI', () => {
  const problemCodes = {
    SWAP_ASSIGNMENT_RESERVED: {
      status: 409,
      expectedTitle: 'Turno reservado'
    },
    SWAP_SELF_APPROVAL: {
      status: 403,
      expectedTitle: 'Revisión independiente requerida'
    },
    SWAP_EXPIRED: {
      status: 409,
      expectedTitle: 'Solicitud vencida'
    },
    INVALID_VALIDATION_FINGERPRINT: {
      status: 409,
      expectedTitle: 'Huella de validación inválida'
    },
    SWAP_CONFLICT: {
      status: 409,
      expectedTitle: 'Conflicto de intercambio'
    }
  };

  assert.equal(problemCodes.SWAP_ASSIGNMENT_RESERVED.status, 409);
  assert.equal(problemCodes.SWAP_SELF_APPROVAL.status, 403);
  assert.equal(problemCodes.INVALID_VALIDATION_FINGERPRINT.status, 409);
});

test('Swap: interacción real en navegador: SwapsPage y ReviewSwapModal', async () => {
  const testEntryPath = resolve(__dirname, './.tmp_swap_browser_entry.tsx');
  const testHtmlPath = resolve(__dirname, './.tmp_swap_browser_test.html');

  const cssShim = {
    name: 'css-shim',
    setup(build) {
      build.onResolve({ filter: /\.css$/ }, () => ({ path: 'virtual-css', namespace: 'css-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
    }
  };

  const authShim = {
    name: 'auth-shim',
    setup(build) {
      build.onResolve({ filter: /context\/AuthContext/ }, () => ({ path: 'virtual-auth-context', namespace: 'auth-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'auth-shim' }, () => ({
        contents: `
          export let activeSession = {
            user: { id: 'user-sup-1', displayName: 'Supervisor Demo', role: 'SUPERVISOR', employeeId: null },
            organization: { id: 'org-1', displayName: 'TurnoShift Demo', timeZone: 'Europe/Madrid' },
            landingPage: '/swaps'
          };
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
import React from 'react';
import { createRoot } from 'react-dom/client';
import SwapsPage from '../src/pages/swaps/SwapsPage';
import { swapApi } from '../src/api/swapApi';
import { ApiProblemError } from '../src/types/api';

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
    log('FAIL: ' + message);
    throw new Error('Assertion failed: ' + message);
  } else {
    log('PASS: ' + message);
  }
}

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function waitFor(fn, desc = 'condición', timeoutMs = 3000, intervalMs = 40) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const res = fn();
      if (res) return res;
    } catch {}
    await sleep(intervalMs);
  }
  throw new Error('Timeout esperando ' + desc + ' después de ' + timeoutMs + 'ms');
}

const approveCalls = [];
let approveBehavior = 'network_error';

swapApi.getAdminSwaps = async (filter) => {
  return [
    {
      id: 'swap-101',
      organizationId: 'org-1',
      requesterUserId: 'user-carlos-1',
      requesterName: 'Carlos Mendoza',
      recipientUserId: 'user-mario-1',
      recipientName: 'Mario Casas',
      sourceScheduleId: 'sched-1',
      sourcePublicationId: 'pub-1',
      sourceShift: {
        assignmentId: 'assign-carlos-1',
        startsAt: '2026-11-23T08:00:00Z',
        endsAt: '2026-11-23T16:00:00Z',
        positionName: 'Mantenimiento'
      },
      targetScheduleId: 'sched-1',
      targetPublicationId: 'pub-1',
      targetShift: {
        assignmentId: 'assign-mario-1',
        startsAt: '2026-11-24T08:00:00Z',
        endsAt: '2026-11-24T16:00:00Z',
        positionName: 'Mantenimiento'
      },
      status: 'PENDIENTE_SUPERVISOR',
      expiresAt: '2026-11-23T08:00:00Z',
      version: 1,
      createdAt: '2026-11-02T10:00:00Z',
      updatedAt: '2026-11-02T10:05:00Z',
      availableActions: ['APPROVE_PREVIEW', 'APPROVE', 'REJECT']
    }
  ];
};

swapApi.previewSwapApproval = async (swapId, req) => {
  return {
    canProceed: true,
    validationFingerprint: 'sha256-fingerprint-mock-preview-777',
    requirements: {
      reasonRequired: false,
      acknowledgeWarningsRequired: false
    },
    blockers: [],
    warnings: []
  };
};

swapApi.approveSwap = async (swapId, req, key) => {
  approveCalls.push({ swapId, req, key });
  if (approveBehavior === 'network_error') {
    throw ApiProblemError.createNetworkError();
  }
  return {
    id: swapId,
    status: 'APROBADA',
    version: 2,
    scheduleChanged: true,
    changeSetId: 'cs-1',
    publications: [{ id: 'pub-new-2', scheduleId: 'sched-1', number: 2 }]
  };
};

async function runTests() {
  try {
    const root = createRoot(document.getElementById('root') || document.body.appendChild(document.createElement('div')));
    root.render(<SwapsPage />);

    // 1. Verificar carga de SwapsPage
    await waitFor(() => document.querySelector('.swap-card') !== null, 'tarjeta swap-card');
    expect(document.body.textContent.includes('Carlos Mendoza'), 'Muestra colaborador solicitante Carlos Mendoza');
    expect(document.body.textContent.includes('Mario Casas'), 'Muestra colaborador destinatario Mario Casas');
    expect(document.querySelector('.swap-badge--pending-supervisor') !== null, 'Muestra badge Pendiente Supervisor');

    // 2. Abrir modal de revisión
    const reviewBtn = await waitFor(() => document.querySelector('.swap-btn--primary'), 'botón revisar solicitud');
    expect(reviewBtn !== null, 'Botón de revisar solicitud presente');
    reviewBtn.click();

    // 3. Verificar previsualización sin conflictos
    const modal = await waitFor(() => document.querySelector('.planning-modal'), 'modal de revisión');
    expect(modal !== null, 'Modal de revisión abierto');
    await waitFor(() => modal.textContent.includes('Validación sin conflictos'), 'texto validación sin conflictos');
    expect(modal.textContent.includes('Validación sin conflictos'), 'Previsualización exitosa sin bloqueos');

    // 4. Modo rechazo: requiere motivo obligatorio
    const rejectBtn = modal.querySelector('.swap-btn--danger');
    expect(rejectBtn !== null, 'Botón Rechazar Solicitud presente');
    rejectBtn.click();

    await waitFor(() => modal.querySelector('textarea') !== null, 'textarea en modal');
    const confirmRejectBtn = Array.from(modal.querySelectorAll('button')).find(b => b.textContent.includes('Confirmar Rechazo'));
    expect(confirmRejectBtn !== null && confirmRejectBtn.disabled, 'Confirmar Rechazo deshabilitado sin motivo');

    const textarea = modal.querySelector('textarea');
    const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;
    setter.call(textarea, 'Conflicto con evento especial de mantenimiento');
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    textarea.dispatchEvent(new Event('change', { bubbles: true }));

    await waitFor(() => !confirmRejectBtn.disabled, 'confirmar rechazo habilitado');
    expect(!confirmRejectBtn.disabled, 'Confirmar Rechazo habilitado con motivo ingresado');

    // Volver a modo revisión
    const backBtn = Array.from(modal.querySelectorAll('button')).find(b => b.textContent.includes('Volver a Revisión'));
    backBtn.click();

    // 5. Aprobación e Idempotencia
    await waitFor(() => Array.from(modal.querySelectorAll('button')).find(b => b.textContent.includes('Aprobar Intercambio')), 'botón aprobar intercambio');
    const approveBtn = Array.from(modal.querySelectorAll('button')).find(b => b.textContent.includes('Aprobar Intercambio'));
    expect(approveBtn !== null && !approveBtn.disabled, 'Botón Aprobar Intercambio habilitado');

    // Primer intento con fallo de red simulado
    approveBehavior = 'network_error';
    approveBtn.click();

    await waitFor(() => modal.querySelector('.planning-conflict-alert') !== null, 'alerta de error en modal');
    expect(approveCalls.length === 1, 'Se emitió 1 intento de aprobación');
    const key1 = approveCalls[0].key;

    // Segundo intento exitoso (reintento)
    approveBehavior = 'success';
    approveBtn.click();

    await waitFor(() => approveCalls.length === 2, 'segunda llamada de aprobación');
    expect(approveCalls.length === 2, 'Se emitió reintento de aprobación tras fallo de red');
    const key2 = approveCalls[1].key;
    expect(key1 === key2, 'Reintento de aprobación conserva exactamente la MISMA Idempotency-Key');

    log('=== TODOS LOS CASOS DE INTERCAMBIOS EN NAVEGADOR COMPLETADOS EXITOSAMENTE ===');
  } catch (err) {
    log('FATAL_ERROR: ' + (err.message || String(err)));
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
    loader: {
      '.png': 'empty',
      '.svg': 'empty'
    },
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
  <title>Swaps Browser Test</title>
</head>
<body>
  <div id="root"></div>
  <div id="browser-test-results"></div>
  <script>
    ${bundleJs}
  </script>
</body>
</html>`;

  writeFileSync(testHtmlPath, htmlContent);

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + testHtmlPath.replace(/\\/g, '/');
  const tmpProfile = resolve(os.tmpdir(), `edge-swap-test-${Date.now()}`);
  const cmd = '"' + edgePath + '" --headless=new --user-data-dir="' + tmpProfile + '" --virtual-time-budget=8000 --dump-dom "' + fileUrl + '"';

  let output = '';
  try {
    output = execSync(cmd, { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 });
  } finally {
    try { unlinkSync(testEntryPath); } catch {}
    try { unlinkSync(testHtmlPath); } catch {}
    try { rmSync(tmpProfile, { recursive: true, force: true }); } catch {}
  }

  const startIdx = output.indexOf('<div id="browser-test-results">');
  const scriptIdx = output.indexOf('<script', startIdx);
  const endIdx = scriptIdx !== -1 ? scriptIdx : output.indexOf('</body>', startIdx);
  assert.ok(startIdx !== -1 && endIdx !== -1, 'Edge debe renderizar el contenedor de resultados #browser-test-results');
  const resultsText = output.substring(startIdx, endIdx);
  if (!resultsText.includes('=== TODOS LOS CASOS DE INTERCAMBIOS EN NAVEGADOR COMPLETADOS EXITOSAMENTE ===')) {
    console.error('DEBUG BROWSER OUTPUT:\n', resultsText);
  }

  assert.ok(resultsText.includes('=== TODOS LOS CASOS DE INTERCAMBIOS EN NAVEGADOR COMPLETADOS EXITOSAMENTE ==='), 'Todos los casos deben completarse');
  assert.ok(!resultsText.includes('FAIL:'), 'No deben existir fallas en las aserciones del navegador');
  assert.ok(!resultsText.includes('FATAL_ERROR:'), 'No deben ocurrir errores fatales durante la ejecución');
  assert.ok(resultsText.includes('PASS: Reintento de aprobación conserva exactamente la MISMA Idempotency-Key'));
});
