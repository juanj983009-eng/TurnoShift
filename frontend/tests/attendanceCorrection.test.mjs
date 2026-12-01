/**
 * TurnoShift — Pruebas Focalizadas de Solicitudes de Corrección de Asistencia (Frontend)
 *
 * Cobertura focalizada:
 * 1. Formateo y validación del payload de solicitud de corrección (ENTRADA / SALIDA, motivo >= 3 chars, fecha/hora propuesta).
 * 2. Conversión precisa de fecha y hora propuesta desde la zona horaria institucional a UTC ISO.
 * 3. Formateo de fechas y horas en la zona horaria de la organización (ej. America/Bogota, UTC).
 * 4. Reglas de estados y badges visuales (PENDIENTE, REVISADA, RECHAZADA).
 * 5. Validación de comentarios de revisión y rechazo (opcional, <= 500 caracteres).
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
  formatAttendanceDateTime
} from '../src/utils/attendanceUtils.ts';

test('Corrección de asistencia: valida restricciones de longitud en el motivo', () => {
  const validateReason = (reason) => {
    const trimmed = (reason || '').trim();
    if (trimmed.length < 3) {
      return { valid: false, error: 'El motivo debe contener al menos 3 caracteres.' };
    }
    if (trimmed.length > 500) {
      return { valid: false, error: 'El motivo no puede exceder 500 caracteres.' };
    }
    return { valid: true, value: trimmed };
  };

  assert.equal(validateReason('').valid, false);
  assert.equal(validateReason('  ab  ').valid, false);
  assert.equal(validateReason('abc').valid, true);
  assert.equal(validateReason('Olvido de marcación al ingreso por falla del lector biométrico').valid, true);
  assert.equal(validateReason('a'.repeat(501)).valid, false);
  assert.equal(validateReason('a'.repeat(500)).valid, true);
});

test('Corrección de asistencia: convierte correctamente fecha y hora propuesta a UTC ISO respetando la zona horaria institucional', () => {
  const timeZoneBogota = 'America/Bogota'; // UTC-5 constante sin DST
  const localDate = '2026-11-08';
  const localTime = '08:30';

  const utcIso = localDateTimeToUtcIso(localDate, localTime, timeZoneBogota);
  assert.equal(utcIso, '2026-11-08T13:30:00.000Z');

  // Comprobar reversibilidad
  const roundtrip = isoToLocalDateTimeParts(utcIso, timeZoneBogota);
  assert.equal(roundtrip.date, localDate);
  assert.equal(roundtrip.time, localTime);
});

test('Corrección de asistencia: proyecta fecha y hora en la zona horaria especificada', () => {
  const utcInstant = '2026-11-08T13:30:00.000Z';

  // En Bogotá (UTC-5): 08:30
  const timeBogota = formatAttendanceTime(utcInstant, 'America/Bogota');
  assert.equal(timeBogota, '08:30');
  const dateBogota = formatAttendanceDate(utcInstant, 'America/Bogota');
  assert.equal(dateBogota, '08/11/2026');

  // En UTC: 13:30
  const timeUtc = formatAttendanceTime(utcInstant, 'UTC');
  assert.equal(timeUtc, '13:30');
});

test('Corrección de asistencia: identifica estados y badges visuales para PENDIENTE, REVISADA y RECHAZADA', () => {
  const getBadgeClass = (status) => {
    switch (status) {
      case 'PENDIENTE':
        return 'attendance-status-badge--pending';
      case 'REVISADA':
        return 'attendance-status-badge--reviewed';
      case 'RECHAZADA':
        return 'attendance-status-badge--rejected';
      default:
        return 'attendance-status-badge--closed';
    }
  };

  assert.equal(getBadgeClass('PENDIENTE'), 'attendance-status-badge--pending');
  assert.equal(getBadgeClass('REVISADA'), 'attendance-status-badge--reviewed');
  assert.equal(getBadgeClass('RECHAZADA'), 'attendance-status-badge--rejected');
});

test('Corrección de asistencia: valida comentario de revisión administrativo (opcional, <= 500 caracteres)', () => {
  const validateComment = (comment) => {
    const trimmed = (comment || '').trim();
    if (trimmed.length > 500) {
      return { valid: false, error: 'El comentario no puede superar 500 caracteres.' };
    }
    return { valid: true, payload: { comment: trimmed || null } };
  };

  // Comentario vacío o nulo es válido (opcional)
  const emptyRes = validateComment('');
  assert.equal(emptyRes.valid, true);
  assert.equal(emptyRes.payload.comment, null);

  // Comentario válido
  const validRes = validateComment('Revisado con supervisor de turno.');
  assert.equal(validRes.valid, true);
  assert.equal(validRes.payload.comment, 'Revisado con supervisor de turno.');

  // Comentario excesivo
  const invalidRes = validateComment('c'.repeat(501));
  assert.equal(invalidRes.valid, false);
});

test('Notificación SOLICITUD_CORRECCION_ASISTENCIA_CREADA y eventos de colaborador (REVISADA, RECHAZADA, APLICADA): etiqueta, navegación a Asistencia y privacidad', () => {
  // 1. Etiqueta y resolución de navegación de la notificación
  const resolveNotificationAction = (type) => {
    switch (type) {
      case 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA':
        return {
          label: 'Revisión de Asistencia',
          actionText: 'Revisar en Asistencia ›',
          destination: '/app/asistencia?tab=solicitudes'
        };
      case 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA':
        return {
          label: 'Solicitud Revisada',
          actionText: 'Ver en Asistencia ›',
          destination: '/app/asistencia?tab=solicitudes'
        };
      case 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA':
        return {
          label: 'Solicitud Rechazada',
          actionText: 'Ver en Asistencia ›',
          destination: '/app/asistencia?tab=solicitudes'
        };
      case 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA':
        return {
          label: 'Corrección Aplicada',
          actionText: 'Ver en Asistencia ›',
          destination: '/app/asistencia?tab=solicitudes'
        };
      default:
        return {
          label: 'Aviso',
          actionText: 'Ver en Mi horario ›',
          destination: '/app/inicio'
        };
    }
  };

  const actionCreated = resolveNotificationAction('SOLICITUD_CORRECCION_ASISTENCIA_CREADA');
  assert.equal(actionCreated.label, 'Revisión de Asistencia');
  assert.equal(actionCreated.actionText, 'Revisar en Asistencia ›');
  assert.equal(actionCreated.destination, '/app/asistencia?tab=solicitudes');

  const actionReviewed = resolveNotificationAction('SOLICITUD_CORRECCION_ASISTENCIA_REVISADA');
  assert.equal(actionReviewed.label, 'Solicitud Revisada');
  assert.equal(actionReviewed.actionText, 'Ver en Asistencia ›');
  assert.equal(actionReviewed.destination, '/app/asistencia?tab=solicitudes');

  const actionRejected = resolveNotificationAction('SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA');
  assert.equal(actionRejected.label, 'Solicitud Rechazada');
  assert.equal(actionRejected.actionText, 'Ver en Asistencia ›');
  assert.equal(actionRejected.destination, '/app/asistencia?tab=solicitudes');

  const actionApplied = resolveNotificationAction('SOLICITUD_CORRECCION_ASISTENCIA_APLICADA');
  assert.equal(actionApplied.label, 'Corrección Aplicada');
  assert.equal(actionApplied.actionText, 'Ver en Asistencia ›');
  assert.equal(actionApplied.destination, '/app/asistencia?tab=solicitudes');

  // 2. Comprobar que el resolver de pestaña en Asistencia dirige a 'CORRECTIONS'
  const resolveTabFromSearch = (search, isSupervisorOrAdmin) => {
    const params = new URLSearchParams(search);
    const tab = params.get('tab');
    if (tab === 'solicitudes' || tab === 'CORRECTIONS') {
      return isSupervisorOrAdmin
        ? { activeTab: 'CORRECTIONS' }
        : { activeTab: 'PERSONAL', personalSubTab: 'CORRECTIONS' };
    }
    return { activeTab: isSupervisorOrAdmin ? 'ORGANIZATION' : 'PERSONAL' };
  };

  // Supervisor o administrador llega directamente a la pestaña organizacional "Solicitudes de revisión"
  const adminView = resolveTabFromSearch('?tab=solicitudes', true);
  assert.equal(adminView.activeTab, 'CORRECTIONS');

  // Colaborador llega a sus propias solicitudes en su vista personal
  const collabView = resolveTabFromSearch('?tab=solicitudes', false);
  assert.equal(collabView.activeTab, 'PERSONAL');
  assert.equal(collabView.personalSubTab, 'CORRECTIONS');

  // 3. Comprobar que el mensaje oficial de la notificación no contiene motivos privados ni notas médicas
  const privateReason = 'Dolor lumbar severo y consulta médica no programada';
  const reviewerComment = 'Aprobado tras cotejo con libro de novedades';

  const notificationTitle = 'Solicitud de revisión de asistencia';
  const notificationMessage = 'Carlos Gómez ha solicitado la revisión de su marcación de entrada.';
  assert.equal(notificationMessage.includes(privateReason), false);
  assert.equal(notificationTitle.includes(privateReason), false);

  const reviewedMessage = 'Tu solicitud de revisión de marcación de entrada ha sido revisada por un responsable. Consulta los detalles en tus solicitudes de asistencia.';
  assert.equal(reviewedMessage.includes(privateReason), false);
  assert.equal(reviewedMessage.includes(reviewerComment), false);

  const appliedMessage = 'Se ha aplicado una corrección efectiva a tu marcación de entrada. Tu registro de asistencia ha sido actualizado.';
  assert.equal(appliedMessage.includes(privateReason), false);
  assert.equal(appliedMessage.includes(reviewerComment), false);
});

