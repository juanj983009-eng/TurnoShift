/**
 * TurnoShift — Utilidades y lógica de producción para Turnos Abiertos
 * Centraliza la gestión de idempotencia, validación de adjudicación y cálculo
 * de acciones del colaborador para garantizar coherencia en UI y pruebas.
 */

import { formatTime, getLocalDateString } from './dateUtils.ts';
import type {
  OpenShiftStatus,
  OpenShiftClaimStatus,
  OpenShiftResponse,
  OpenShiftClaimResponse,
  AdjudicationPreviewResponse,
  AdjudicationResultResponse
} from '../types/openShift.ts';
import { ApiProblemError } from '../types/api.ts';
import { generateIdempotencyKey } from './idempotency.ts';

/**
 * Estado del gestor de idempotencia para una operación en curso.
 */
export interface IdempotentRequestState {
  readonly signature: string;
  readonly key: string;
}

/**
 * Resuelve la clave de idempotencia:
 * - Reutiliza la misma clave si la intención (firma) es idéntica a la que estaba pendiente.
 * - Genera una nueva clave si cambia la intención o no había clave pendiente.
 */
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

/**
 * Maneja el estado de idempotencia tras una excepción:
 * - Conserva la clave si fue un error de red o timeout (isNetworkError = true) para permitir reintentar con la misma clave.
 * - Limpia la clave (retorna null) ante respuestas definitivas del servidor (errores HTTP 4xx / 5xx).
 */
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

/**
 * Acciones disponibles para un colaborador ante una oferta de turno abierto.
 */
export type CollaboratorShiftAction =
  | 'APPLY'
  | 'CANCEL'
  | 'REAPPLY'
  | 'REJECTED_FINAL'
  | 'ALREADY_ADJUDICATED'
  | 'NOT_AVAILABLE';

/**
 * Calcula la acción disponible para un colaborador según el estado del turno y su postulación previa.
 */
export function getCollaboratorShiftAction(
  shiftStatus: OpenShiftStatus,
  claimStatus?: OpenShiftClaimStatus | null
): CollaboratorShiftAction {
  if (shiftStatus !== 'DISPONIBLE') {
    return 'NOT_AVAILABLE';
  }

  if (!claimStatus) {
    return 'APPLY';
  }

  switch (claimStatus) {
    case 'PENDIENTE':
      return 'CANCEL';
    case 'CANCELADA':
      return 'REAPPLY';
    case 'RECHAZADA':
      // El rechazo por supervisor es definitivo para ese turno
      return 'REJECTED_FINAL';
    case 'APROBADA':
      return 'ALREADY_ADJUDICATED';
    case 'DESESTIMADA':
      return 'NOT_AVAILABLE';
    default:
      return 'NOT_AVAILABLE';
  }
}

/**
 * Parámetros para evaluar si una adjudicación puede proceder a aprobación.
 */
export interface EvaluateAdjudicationParams {
  readonly preview: AdjudicationPreviewResponse | null;
  readonly acknowledgedWarningFingerprints: ReadonlySet<string>;
  readonly reason: string;
}

/**
 * Resultado estructurado de la evaluación de adjudicación.
 */
export interface AdjudicationEvaluationResult {
  readonly canApprove: boolean;
  readonly hasBlockers: boolean;
  readonly hasWarnings: boolean;
  readonly allWarningsAcknowledged: boolean;
  readonly isReasonRequired: boolean;
}

/**
 * Evalúa deterministamente si la adjudicación de una postulación puede aprobarse:
 * 1. La previsualización debe existir y canProceed ser true.
 * 2. No debe haber errores bloqueantes (blockers vacíos).
 * 3. Todas las advertencias deben tener su huella confirmada en acknowledgedWarningFingerprints.
 * 4. Si hay advertencias o requirements.reasonRequired es true, el motivo no puede estar vacío.
 * 5. La huella de validación (validationFingerprint) debe estar presente y no vacía.
 */
export function evaluateAdjudicationCanApprove({
  preview,
  acknowledgedWarningFingerprints,
  reason
}: EvaluateAdjudicationParams): AdjudicationEvaluationResult {
  if (!preview) {
    return {
      canApprove: false,
      hasBlockers: false,
      hasWarnings: false,
      allWarningsAcknowledged: false,
      isReasonRequired: false
    };
  }

  const hasBlockers = Boolean(preview.blockers && preview.blockers.length > 0);
  const hasWarnings = Boolean(preview.warnings && preview.warnings.length > 0);

  const allWarningsAcknowledged =
    !hasWarnings ||
    preview.warnings.every((w) => acknowledgedWarningFingerprints.has(w.warningFingerprint));

  const isReasonRequired = Boolean(
    preview.requirements?.reasonRequired || (hasWarnings && (preview.warnings?.length ?? 0) > 0)
  );

  const trimmedReason = reason.trim();
  const reasonSatisfied = !isReasonRequired || trimmedReason.length > 0;
  const hasFingerprint = Boolean(
    preview.validationFingerprint && preview.validationFingerprint.trim().length > 0
  );

  const canApprove =
    Boolean(preview.canProceed) &&
    !hasBlockers &&
    allWarningsAcknowledged &&
    reasonSatisfied &&
    hasFingerprint;

  return {
    canApprove,
    hasBlockers,
    hasWarnings,
    allWarningsAcknowledged,
    isReasonRequired
  };
}

/**
 * Actualiza atómicamente las ofertas y postulaciones en memoria tras una adjudicación exitosa.
 */
export function applyAdjudicationToState(
  shifts: readonly OpenShiftResponse[],
  claims: readonly OpenShiftClaimResponse[],
  result: AdjudicationResultResponse
): {
  updatedShifts: OpenShiftResponse[];
  updatedClaims: OpenShiftClaimResponse[];
} {
  const updatedShifts = shifts.map((s) =>
    s.id === result.openShiftId
      ? { ...s, status: result.shiftStatus, lockVersion: result.shiftVersion }
      : s
  );

  const updatedClaims = claims.map((c) => {
    if (c.id === result.claimId) {
      return { ...c, status: result.claimStatus, lockVersion: result.claimVersion };
    } else if (c.openShiftId === result.openShiftId && c.status === 'PENDIENTE') {
      return { ...c, status: 'DESESTIMADA' as OpenShiftClaimStatus };
    }
    return c;
  });

  return { updatedShifts, updatedClaims };
}

/**
 * Formatea una fecha corta para tarjetas de turnos abiertos: "Jue. 17 dic."
 */
export function formatCompactOpenShiftDate(isoUtc: string, timeZone: string): string {
  try {
    const date = new Date(isoUtc);
    const parts = new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'short',
      day: 'numeric',
      month: 'short'
    }).formatToParts(date);

    const rawWeekday = parts.find((p) => p.type === 'weekday')?.value.replace(/\.$/, '') || '';
    const day = parts.find((p) => p.type === 'day')?.value || '';
    const rawMonth = parts.find((p) => p.type === 'month')?.value.replace(/\.$/, '') || '';

    const weekday = rawWeekday ? `${rawWeekday.charAt(0).toUpperCase()}${rawWeekday.slice(1)}.` : '';
    const month = rawMonth ? `${rawMonth.toLowerCase()}.` : '';
    return [weekday, day, month].filter(Boolean).join(' ');
  } catch {
    return isoUtc.slice(0, 10);
  }
}

/**
 * Formatea fecha y horario compacto de una oferta:
 * - Mismo día: "Jue. 17 dic. · 09:00–13:00"
 * - Distinto día: "Jue. 17 dic. · 22:00 – Vie. 18 dic. · 06:00"
 */
export function formatOpenShiftDateTime(
  startsAt: string,
  endsAt: string,
  timeZone: string
): string {
  const startDateStr = getLocalDateString(new Date(startsAt), timeZone);
  const endDateStr = getLocalDateString(new Date(endsAt), timeZone);
  const startTime = formatTime(startsAt, timeZone);
  const endTime = formatTime(endsAt, timeZone);
  const startDateLabel = formatCompactOpenShiftDate(startsAt, timeZone);

  if (startDateStr === endDateStr) {
    return `${startDateLabel} · ${startTime}–${endTime}`;
  }

  const endDateLabel = formatCompactOpenShiftDate(endsAt, timeZone);
  return `${startDateLabel} · ${startTime} – ${endDateLabel} · ${endTime}`;
}

/**
 * Formatea únicamente el rango horario de una oferta: "09:00–13:00".
 */
export function formatOpenShiftTimeOnly(
  startsAt: string,
  endsAt: string,
  timeZone: string
): string {
  return `${formatTime(startsAt, timeZone)}–${formatTime(endsAt, timeZone)}`;
}

/**
 * Formatea la fecha corta (o rango de fechas si cruza medianoche): "Jue. 17 dic." o "Mié. 16 dic. – Jue. 17 dic.".
 */
export function formatOpenShiftDateSummary(
  startsAt: string,
  endsAt: string,
  timeZone: string
): string {
  const startDateStr = getLocalDateString(new Date(startsAt), timeZone);
  const endDateStr = getLocalDateString(new Date(endsAt), timeZone);
  const startLabel = formatCompactOpenShiftDate(startsAt, timeZone);
  if (startDateStr === endDateStr) {
    return startLabel;
  }
  return `${startLabel} – ${formatCompactOpenShiftDate(endsAt, timeZone)}`;
}

/**
 * Extrae hasta 2 iniciales del nombre de un colaborador para el avatar de fila.
 */
export function getCandidateInitials(name: string): string {
  const parts = name
    .trim()
    .split(/\s+/)
    .filter(Boolean);
  if (parts.length === 0) return 'CO';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}
