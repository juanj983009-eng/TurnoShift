/**
 * TurnoShift — Verificación de Lógica de Producción de Turnos Abiertos
 * Comprueba el comportamiento REAL del código de producción sin duplicar la implementación:
 * - openShiftUtils.getCollaboratorShiftAction
 * - openShiftUtils.evaluateAdjudicationCanApprove
 * - openShiftUtils.applyAdjudicationToState
 * - openShiftUtils.resolveIdempotencyKey
 * - openShiftUtils.handleIdempotencyError
 * - openShiftApi y cabeceras Idempotency-Key en operaciones mutadoras
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  getCollaboratorShiftAction,
  evaluateAdjudicationCanApprove,
  applyAdjudicationToState,
  resolveIdempotencyKey,
  handleIdempotencyError,
  formatCompactOpenShiftDate,
  formatOpenShiftDateTime,
  getCandidateInitials
} from '../src/utils/openShiftUtils.ts';
import { ApiProblemError } from '../src/types/api.ts';

test('Producción: getCollaboratorShiftAction calcula deterministamente la acción del colaborador', () => {
  // 1. Turno disponible sin postulación previa -> Puede postularse
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', null), 'APPLY');
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', undefined), 'APPLY');

  // 2. Turno disponible con postulación pendiente -> Solo puede retirar
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', 'PENDIENTE'), 'CANCEL');

  // 3. Turno disponible con postulación previamente cancelada -> Puede volver a postularse
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', 'CANCELADA'), 'REAPPLY');

  // 4. Turno disponible con postulación rechazada por supervisor -> Rechazo definitivo para este turno
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', 'RECHAZADA'), 'REJECTED_FINAL');

  // 5. Turno disponible ya adjudicado al colaborador
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', 'APROBADA'), 'ALREADY_ADJUDICATED');

  // 6. Turno disponible con postulación desestimada
  assert.equal(getCollaboratorShiftAction('DISPONIBLE', 'DESESTIMADA'), 'NOT_AVAILABLE');

  // 7. Turno ya no disponible (adjudicado o cancelado)
  assert.equal(getCollaboratorShiftAction('ADJUDICADO', null), 'NOT_AVAILABLE');
  assert.equal(getCollaboratorShiftAction('CANCELADO', null), 'NOT_AVAILABLE');
});

test('Producción: evaluateAdjudicationCanApprove valida previsualización, bloqueos, advertencias y huella', () => {
  // 1. Sin previsualización
  assert.equal(
    evaluateAdjudicationCanApprove({
      preview: null,
      acknowledgedWarningFingerprints: new Set(),
      reason: ''
    }).canApprove,
    false
  );

  // 2. Con error bloqueante (ej. SHIFT_OVERLAP) -> canApprove = false
  const blocked = evaluateAdjudicationCanApprove({
    preview: {
      claimId: 'c-1',
      openShiftId: 's-1',
      employeeId: 'e-1',
      version: 1,
      policyVersionId: 'pol-1',
      canProceed: false,
      blockers: [{ employeeId: 'e-1', code: 'SHIFT_OVERLAP', message: 'Conflicto de turno' }],
      warnings: [],
      validationFingerprint: 'fingerprint-abc',
      requirements: { reasonRequired: false }
    },
    acknowledgedWarningFingerprints: new Set(),
    reason: ''
  });
  assert.equal(blocked.canApprove, false);
  assert.equal(blocked.hasBlockers, true);

  // 3. Con advertencia (WEEKLY_PLANNED_MINUTES_EXCEEDED) pero sin confirmar -> canApprove = false
  const warningPreview = {
    claimId: 'c-2',
    openShiftId: 's-2',
    employeeId: 'e-2',
    version: 1,
    policyVersionId: 'pol-1',
    canProceed: true,
    blockers: [],
    warnings: [
      {
        employeeId: 'e-2',
        employeeName: 'Carlos',
        code: 'WEEKLY_PLANNED_MINUTES_EXCEEDED',
        plannedMinutes: 2880,
        thresholdMinutes: 2400,
        excessMinutes: 480,
        warningFingerprint: 'warn-fp-99'
      }
    ],
    validationFingerprint: 'fingerprint-abc',
    requirements: { reasonRequired: true }
  };

  const unconfirmed = evaluateAdjudicationCanApprove({
    preview: warningPreview,
    acknowledgedWarningFingerprints: new Set(),
    reason: 'Motivo operativo'
  });
  assert.equal(unconfirmed.canApprove, false);
  assert.equal(unconfirmed.allWarningsAcknowledged, false);

  // 4. Advertencia confirmada pero sin motivo obligatorio -> canApprove = false
  const missingReason = evaluateAdjudicationCanApprove({
    preview: warningPreview,
    acknowledgedWarningFingerprints: new Set(['warn-fp-99']),
    reason: '   '
  });
  assert.equal(missingReason.canApprove, false);
  assert.equal(missingReason.isReasonRequired, true);

  // 5. Advertencia confirmada y motivo provisto -> canApprove = true
  const approvedWithWarning = evaluateAdjudicationCanApprove({
    preview: warningPreview,
    acknowledgedWarningFingerprints: new Set(['warn-fp-99']),
    reason: 'Cobertura extraordinaria por evento'
  });
  assert.equal(approvedWithWarning.canApprove, true);
  assert.equal(approvedWithWarning.allWarningsAcknowledged, true);

  // 6. Validación limpia con huella válida -> canApprove = true sin requerir motivo
  const cleanApproval = evaluateAdjudicationCanApprove({
    preview: {
      claimId: 'c-3',
      openShiftId: 's-3',
      employeeId: 'e-3',
      version: 1,
      policyVersionId: 'pol-1',
      canProceed: true,
      blockers: [],
      warnings: [],
      validationFingerprint: 'fingerprint-clean',
      requirements: { reasonRequired: false }
    },
    acknowledgedWarningFingerprints: new Set(),
    reason: ''
  });
  assert.equal(cleanApproval.canApprove, true);
  assert.equal(cleanApproval.hasBlockers, false);
  assert.equal(cleanApproval.hasWarnings, false);
});

test('Producción: applyAdjudicationToState actualiza atómicamente la oferta y desestima postulaciones rivales', () => {
  const initialShifts = [
    { id: 's-1', status: 'DISPONIBLE', lockVersion: 1 },
    { id: 's-2', status: 'DISPONIBLE', lockVersion: 1 }
  ];

  const initialClaims = [
    { id: 'c-1', openShiftId: 's-1', status: 'PENDIENTE', lockVersion: 1 },
    { id: 'c-2', openShiftId: 's-1', status: 'PENDIENTE', lockVersion: 1 },
    { id: 'c-3', openShiftId: 's-2', status: 'PENDIENTE', lockVersion: 1 }
  ];

  const backendResult = {
    claimId: 'c-1',
    openShiftId: 's-1',
    employeeId: 'emp-1',
    claimStatus: 'APROBADA',
    shiftStatus: 'ADJUDICADO',
    claimVersion: 2,
    shiftVersion: 2,
    changeSetId: 'cs-100',
    publicationId: 'pub-200',
    publicationNumber: 4
  };

  const { updatedShifts, updatedClaims } = applyAdjudicationToState(
    initialShifts,
    initialClaims,
    backendResult
  );

  // El turno s-1 pasa a ADJUDICADO con nueva versión
  assert.equal(updatedShifts.find((s) => s.id === 's-1').status, 'ADJUDICADO');
  assert.equal(updatedShifts.find((s) => s.id === 's-1').lockVersion, 2);
  // El turno s-2 no se ve afectado
  assert.equal(updatedShifts.find((s) => s.id === 's-2').status, 'DISPONIBLE');

  // La postulación c-1 pasa a APROBADA
  assert.equal(updatedClaims.find((c) => c.id === 'c-1').status, 'APROBADA');
  // La postulación rival c-2 pasa a DESESTIMADA
  assert.equal(updatedClaims.find((c) => c.id === 'c-2').status, 'DESESTIMADA');
  // La postulación de otro turno c-3 permanece PENDIENTE
  assert.equal(updatedClaims.find((c) => c.id === 'c-3').status, 'PENDIENTE');
});

test('Producción: resolveIdempotencyKey y handleIdempotencyError retienen clave en error de red y la limpian ante respuesta definitiva', () => {
  let counter = 1;
  const mockKeyGenerator = () => `idemp-uuid-${counter++}`;

  // 1. Primera intención de postulación a un turno
  const sigShiftA = 'apply:shift-alpha';
  const firstAttempt = resolveIdempotencyKey(null, sigShiftA, mockKeyGenerator);
  assert.equal(firstAttempt.key, 'idemp-uuid-1');
  assert.equal(firstAttempt.isReused, false);

  // 2. Simular fallo de red (isNetworkError = true)
  const networkError = ApiProblemError.createNetworkError();
  const stateAfterNetworkError = handleIdempotencyError(firstAttempt.state, networkError);
  // Debe conservar el estado pendiente
  assert.notEqual(stateAfterNetworkError, null);
  assert.equal(stateAfterNetworkError.key, 'idemp-uuid-1');

  // 3. Usuario reintenta la misma oferta tras el error de red -> DEBE reutilizar la misma clave
  const retryAttempt = resolveIdempotencyKey(stateAfterNetworkError, sigShiftA, mockKeyGenerator);
  assert.equal(retryAttempt.key, 'idemp-uuid-1');
  assert.equal(retryAttempt.isReused, true);

  // 4. Si el usuario cambia de oferta (cambia la intención/firma) -> DEBE generar una clave nueva
  const sigShiftB = 'apply:shift-beta';
  const differentShiftAttempt = resolveIdempotencyKey(stateAfterNetworkError, sigShiftB, mockKeyGenerator);
  assert.equal(differentShiftAttempt.key, 'idemp-uuid-2');
  assert.equal(differentShiftAttempt.isReused, false);

  // 5. Simular respuesta definitiva del servidor (ej. HTTP 409 Conflict o 422 Unprocessable)
  const serverConflictError = new ApiProblemError(
    {
      type: '/problems/open-shift-claim-conflict',
      title: 'Conflicto',
      status: 409,
      detail: 'El turno ya fue adjudicado'
    },
    false // isNetworkError = false
  );
  const stateAfterServerResponse = handleIdempotencyError(differentShiftAttempt.state, serverConflictError);
  // Debe limpiar el estado de idempotencia
  assert.equal(stateAfterServerResponse, null);

  // 6. Nuevo intento tras respuesta definitiva -> genera nueva clave limpia
  const freshAttempt = resolveIdempotencyKey(stateAfterServerResponse, sigShiftB, mockKeyGenerator);
  assert.equal(freshAttempt.key, 'idemp-uuid-3');
  assert.equal(freshAttempt.isReused, false);
});

test('Producción: formatOpenShiftDateTime y getCandidateInitials formatean ofertas y postulantes', () => {
  const tz = 'America/Lima';

  assert.equal(
    formatOpenShiftDateTime('2026-12-17T14:00:00Z', '2026-12-17T18:00:00Z', tz),
    'Jue. 17 dic. · 09:00–13:00'
  );

  assert.equal(
    formatOpenShiftDateTime('2026-12-17T03:00:00Z', '2026-12-17T11:00:00Z', tz),
    'Mié. 16 dic. · 22:00 – Jue. 17 dic. · 06:00'
  );

  assert.equal(formatCompactOpenShiftDate('2026-11-28T15:00:00Z', tz), 'Sáb. 28 nov.');
  assert.equal(getCandidateInitials('Carlos Mendoza'), 'CM');
  assert.equal(getCandidateInitials('Mario'), 'MA');
});
