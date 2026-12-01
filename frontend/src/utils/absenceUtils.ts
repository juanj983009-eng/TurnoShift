/**
 * TurnoShift — Utilidades para Solicitudes de Ausencia
 */

import { generateIdempotencyKey } from './idempotency.ts';
import { addDays, formatTime, getLocalDateString } from './dateUtils.ts';
import { ApiProblemError } from '../types/api.ts';
import type { AbsenceRequestResponse, AbsenceRequestStatus } from '../types/absence.ts';

export interface IdempotentRequestState {
  readonly signature: string;
  readonly key: string;
}

export function resolveIdempotencyKey(
  pending: IdempotentRequestState | null,
  newSignature: string,
  keyGenerator: () => string = generateIdempotencyKey
): { state: IdempotentRequestState; key: string; isReused: boolean } {
  if (pending && pending.signature === newSignature) {
    return { state: pending, key: pending.key, isReused: true };
  }
  const key = keyGenerator();
  const state: IdempotentRequestState = { signature: newSignature, key };
  return { state, key, isReused: false };
}

export function handleIdempotencyError(
  pending: IdempotentRequestState | null,
  error: unknown
): IdempotentRequestState | null {
  const isNetwork =
    (error instanceof ApiProblemError && error.isNetworkError) ||
    !(error instanceof ApiProblemError);

  if (isNetwork) {
    return pending;
  }
  return null;
}

export function getAbsenceStatusBadge(status: AbsenceRequestStatus): {
  label: string;
  className: string;
} {
  switch (status) {
    case 'PENDIENTE':
      return {
        label: 'Pendiente',
        className: 'badge-warning'
      };
    case 'APROBADA':
      return {
        label: 'Aprobada',
        className: 'badge-success'
      };
    case 'RECHAZADA':
      return {
        label: 'Rechazada',
        className: 'badge-error'
      };
    case 'CANCELADA':
      return {
        label: 'Retirada',
        className: 'badge-neutral'
      };
    default:
      return {
        label: status,
        className: 'badge-neutral'
      };
  }
}

/**
 * Formatea una fecha como "Martes 8 de diciembre" en la zona horaria indicada.
 */
export function formatAbsenceDate(isoUtcOrDate: string, timeZone: string): string {
  try {
    const d = isoUtcOrDate.includes('T')
      ? new Date(isoUtcOrDate)
      : new Date(`${isoUtcOrDate}T12:00:00Z`);
    const raw = new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'long',
      day: 'numeric',
      month: 'long'
    })
      .format(d)
      .replace(',', '');
    return raw.charAt(0).toUpperCase() + raw.slice(1);
  } catch {
    return isoUtcOrDate.slice(0, 10);
  }
}

/**
 * Formatea la fecha de solicitud como "28 de noviembre" en la zona horaria indicada.
 */
export function formatAbsenceRequestedDate(isoUtc: string, timeZone: string): string {
  try {
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      day: 'numeric',
      month: 'long'
    }).format(new Date(isoUtc));
  } catch {
    return isoUtc.slice(0, 10);
  }
}

/**
 * Formatea el período de una solicitud de ausencia según los datos del permiso:
 * - Día completo (solo cuando los datos del permiso lo indican, p. ej. VACACIONES o desglose de vacaciones;
 *   no interpreta automáticamente "00:00–00:00" como día completo):
 *   "Martes 8 de diciembre · Todo el día" o "Martes 8 de diciembre – Jueves 10 de diciembre · Todo el día".
 * - Por horas en el mismo día: "Martes 8 de diciembre · 09:00 – 13:00".
 * - Por horas terminando otro día: "Martes 8 de diciembre, 22:00 – Miércoles 9 de diciembre, 06:00".
 */
export function formatAbsencePeriod(
  req: Pick<AbsenceRequestResponse, 'startsAt' | 'endsAt' | 'reasonCode' | 'vacationBreakdown'>,
  timeZone: string
): string {
  const startDateStr = getLocalDateString(new Date(req.startsAt), timeZone);
  const endDateStr = getLocalDateString(new Date(req.endsAt), timeZone);
  const startTimeStr = formatTime(req.startsAt, timeZone);
  const endTimeStr = formatTime(req.endsAt, timeZone);

  const isFullDayPermission =
    req.reasonCode === 'VACACIONES' ||
    (Array.isArray(req.vacationBreakdown) && req.vacationBreakdown.length > 0);

  if (isFullDayPermission) {
    const inclusiveEndDateStr =
      startTimeStr === '00:00' && endTimeStr === '00:00' && endDateStr > startDateStr
        ? addDays(endDateStr, -1)
        : endDateStr;

    if (inclusiveEndDateStr <= startDateStr) {
      return `${formatAbsenceDate(startDateStr, timeZone)} · Todo el día`;
    }
    return `${formatAbsenceDate(startDateStr, timeZone)} – ${formatAbsenceDate(inclusiveEndDateStr, timeZone)} · Todo el día`;
  }

  if (startDateStr === endDateStr) {
    return `${formatAbsenceDate(req.startsAt, timeZone)} · ${startTimeStr} – ${endTimeStr}`;
  }

  return `${formatAbsenceDate(req.startsAt, timeZone)}, ${startTimeStr} – ${formatAbsenceDate(req.endsAt, timeZone)}, ${endTimeStr}`;
}
