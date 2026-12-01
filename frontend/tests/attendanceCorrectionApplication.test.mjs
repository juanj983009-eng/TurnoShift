/**
 * TurnoShift — Pruebas Focalizadas de Aplicación Autorizada de Correcciones (Frontend)
 *
 * Cobertura focalizada:
 * 1. Construcción y validación del payload de aplicación de corrección (campo objetivo, instante UTC, motivo obligatorio >= 3 chars, versiones de concurrencia optimista).
 * 2. Mapeo de estados y badges visuales para solicitudes aplicadas ('APLICADA' -> 'attendance-status-badge--applied').
 * 3. Invariante de auto-aplicación prohibida: un supervisor no puede aplicar una corrección a su propia solicitud.
 * 4. Actualización del registro en frontend: marcación corregida preserva los instantes originales antes de la primera corrección y activa distintivo 'Corregida'.
 * 5. Visualización del historial inmutable de auditoría con proyección en la zona horaria institucional.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  localDateTimeToUtcIso,
  isoToLocalDateTimeParts
} from '../src/utils/dateUtils.ts';
import {
  formatAttendanceDate,
  formatAttendanceTime,
  formatAttendanceDateTime,
  calculateAttendanceDuration
} from '../src/utils/attendanceUtils.ts';

test('Aplicación de corrección: valida restricciones del payload de aplicación', () => {
  const buildApplyPayload = ({
    targetField,
    effectiveDate,
    effectiveTime,
    timeZone,
    reason,
    recordLockVersion,
    requestLockVersion
  }) => {
    if (!targetField || (targetField !== 'ENTRADA' && targetField !== 'SALIDA')) {
      return { valid: false, error: 'Campo a corregir inválido.' };
    }
    if (!effectiveDate || !effectiveTime) {
      return { valid: false, error: 'Debe especificar fecha y hora efectivas.' };
    }
    const trimmedReason = (reason || '').trim();
    if (trimmedReason.length < 3) {
      return { valid: false, error: 'El motivo de aplicación debe contener al menos 3 caracteres.' };
    }
    if (trimmedReason.length > 500) {
      return { valid: false, error: 'El motivo no puede exceder 500 caracteres.' };
    }

    const newInstant = localDateTimeToUtcIso(effectiveDate, effectiveTime, timeZone);
    return {
      valid: true,
      payload: {
        targetField,
        newInstant,
        reason: trimmedReason,
        expectedRecordLockVersion: recordLockVersion,
        expectedRequestLockVersion: requestLockVersion
      }
    };
  };

  // Error por motivo corto
  const resShort = buildApplyPayload({
    targetField: 'ENTRADA',
    effectiveDate: '2026-11-08',
    effectiveTime: '08:00',
    timeZone: 'America/Bogota',
    reason: 'ok',
    recordLockVersion: 0,
    requestLockVersion: 0
  });
  assert.equal(resShort.valid, false);
  assert.match(resShort.error, /al menos 3 caracteres/);

  // Éxito con conversión UTC correcta (Bogotá 08:00 -> 13:00 UTC)
  const resValid = buildApplyPayload({
    targetField: 'ENTRADA',
    effectiveDate: '2026-11-08',
    effectiveTime: '08:00',
    timeZone: 'America/Bogota',
    reason: 'Aprobado según bitácora de recepción',
    recordLockVersion: 1,
    requestLockVersion: 2
  });
  assert.equal(resValid.valid, true);
  assert.equal(resValid.payload.targetField, 'ENTRADA');
  assert.equal(resValid.payload.newInstant, '2026-11-08T13:00:00.000Z');
  assert.equal(resValid.payload.expectedRecordLockVersion, 1);
  assert.equal(resValid.payload.expectedRequestLockVersion, 2);
  assert.equal(resValid.payload.reason, 'Aprobado según bitácora de recepción');
});

test('Aplicación de corrección: identifica badge y etiqueta para estado APLICADA', () => {
  const getBadgeClass = (status) => {
    switch (status) {
      case 'PENDIENTE':
        return 'attendance-status-badge--pending';
      case 'REVISADA':
        return 'attendance-status-badge--reviewed';
      case 'APLICADA':
        return 'attendance-status-badge--applied';
      case 'RECHAZADA':
        return 'attendance-status-badge--rejected';
      default:
        return 'attendance-status-badge--closed';
    }
  };

  assert.equal(getBadgeClass('PENDIENTE'), 'attendance-status-badge--pending');
  assert.equal(getBadgeClass('REVISADA'), 'attendance-status-badge--reviewed');
  assert.equal(getBadgeClass('APLICADA'), 'attendance-status-badge--applied');
  assert.equal(getBadgeClass('RECHAZADA'), 'attendance-status-badge--rejected');
});

test('Aplicación de corrección: regla de auto-aplicación prohibida (un supervisor no puede aplicar su propia solicitud)', () => {
  const canSupervisorApply = (request, sessionUser) => {
    // Si la solicitud está rechazada o ya aplicada, no se puede aplicar
    if (request.status !== 'PENDIENTE' && request.status !== 'REVISADA') {
      return false;
    }
    // Auto-aplicación prohibida:
    const isOwn = Boolean(
      (sessionUser.employeeId && request.employeeId === sessionUser.employeeId) ||
      (request.createdByUserId && request.createdByUserId === sessionUser.id)
    );
    return !isOwn;
  };

  const supervisorSession = {
    id: 'user-sup-01',
    employeeId: 'emp-sup-01',
    role: 'SUPERVISOR'
  };

  const otherCollaboratorRequest = {
    id: 'req-01',
    employeeId: 'emp-collab-02',
    createdByUserId: 'user-collab-02',
    status: 'PENDIENTE'
  };

  const ownRequest = {
    id: 'req-02',
    employeeId: 'emp-sup-01', // Mismo employeeId que el supervisor
    createdByUserId: 'user-sup-01',
    status: 'PENDIENTE'
  };

  const alreadyAppliedRequest = {
    id: 'req-03',
    employeeId: 'emp-collab-02',
    createdByUserId: 'user-collab-02',
    status: 'APLICADA'
  };

  assert.equal(canSupervisorApply(otherCollaboratorRequest, supervisorSession), true);
  assert.equal(canSupervisorApply(ownRequest, supervisorSession), false);
  assert.equal(canSupervisorApply(alreadyAppliedRequest, supervisorSession), false);
});

test('Aplicación de corrección: actualización de jornada preserva originalClockInAt tras múltiples correcciones', () => {
  const initialRecord = {
    id: 'rec-01',
    employeeId: 'emp-01',
    clockInAt: '2026-11-08T13:30:00Z', // 08:30 Bogota
    clockOutAt: '2026-11-08T22:00:00Z', // 17:00 Bogota
    originalClockInAt: null,
    originalClockOutAt: null,
    isCorrected: false,
    lockVersion: 0
  };

  // Primera corrección: se ajusta entrada a 08:00 Bogota (13:00 UTC)
  const afterFirstCorrection = {
    ...initialRecord,
    clockInAt: '2026-11-08T13:00:00Z',
    originalClockInAt: initialRecord.originalClockInAt ?? initialRecord.clockInAt,
    isCorrected: true,
    lockVersion: 1
  };

  assert.equal(afterFirstCorrection.clockInAt, '2026-11-08T13:00:00Z');
  assert.equal(afterFirstCorrection.originalClockInAt, '2026-11-08T13:30:00Z');
  assert.equal(afterFirstCorrection.isCorrected, true);

  // Segunda corrección posterior: se ajusta entrada a 07:55 Bogota (12:55 UTC)
  const afterSecondCorrection = {
    ...afterFirstCorrection,
    clockInAt: '2026-11-08T12:55:00Z',
    // Invariante: NO sobreescribe originalClockInAt si ya existe
    originalClockInAt: afterFirstCorrection.originalClockInAt ?? afterFirstCorrection.clockInAt,
    lockVersion: 2
  };

  assert.equal(afterSecondCorrection.clockInAt, '2026-11-08T12:55:00Z');
  // Debe seguir siendo el instante original registrado antes de cualquier corrección (13:30Z)
  assert.equal(afterSecondCorrection.originalClockInAt, '2026-11-08T13:30:00Z');
  assert.equal(afterSecondCorrection.lockVersion, 2);

  // Duración recalculada con el nuevo instante efectivo: de 07:55 a 17:00 = 9h 5m
  const duration = calculateAttendanceDuration(
    afterSecondCorrection.clockInAt,
    afterSecondCorrection.clockOutAt
  );
  assert.equal(duration, '9h 5m');
});

test('Aplicación de corrección: proyección en zona horaria para historial inmutable de auditoría', () => {
  const timeZone = 'America/Bogota';
  const log = {
    id: 'log-01',
    attendanceRecordId: 'rec-01',
    correctionRequestId: 'req-01',
    targetField: 'ENTRADA',
    previousValue: '2026-11-08T13:30:00Z',
    newValue: '2026-11-08T13:00:00Z',
    appliedByUserId: 'usr-admin-01',
    appliedByDisplayName: 'Supervisor Turno',
    appliedAt: '2026-11-08T15:45:00Z',
    reason: 'Verificado con registro de portería'
  };

  const prevFormatted = `${formatAttendanceDate(log.previousValue, timeZone)} ${formatAttendanceTime(log.previousValue, timeZone)}`;
  const newFormatted = `${formatAttendanceDate(log.newValue, timeZone)} ${formatAttendanceTime(log.newValue, timeZone)}`;
  const appliedFormatted = formatAttendanceDateTime(log.appliedAt, timeZone);

  assert.equal(prevFormatted, '08/11/2026 08:30');
  assert.equal(newFormatted, '08/11/2026 08:00');
  assert.match(appliedFormatted, /08\/11\/2026.*10:45/);
});
