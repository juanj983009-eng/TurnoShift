/**
 * TurnoShift — Attendance Utilities
 * Formateo de instantes UTC en la zona horaria institucional y cómputo de duraciones reales.
 * Gestión de idempotencia y reintentos para entradas y salidas con intenciones separadas.
 */

import { generateIdempotencyKey } from './idempotency.ts';
import { ApiProblemError } from '../types/api.ts';

export type AttendanceActionType = 'CLOCK_IN' | 'CLOCK_OUT' | 'BREAK_IN' | 'BREAK_OUT';

export interface AttendanceIdempotentState {
  readonly action: AttendanceActionType;
  readonly signature: string;
  readonly key: string;
  readonly employeeId: string;
  readonly attendanceRecordId?: string | null;
  readonly attendanceBreakId?: string | null;
  readonly breakType?: string | null;
}

/**
 * Resuelve la clave de idempotencia conservando la clave previa si la acción e intención son idénticas.
 * Para CLOCK_OUT incluye explícitamente el attendanceRecordId en la intención.
 * Para BREAK_IN incluye attendanceRecordId y breakType; para BREAK_OUT incluye attendanceBreakId.
 * Genera una clave nueva si la acción o la jornada objetivo cambian, o si no hay clave pendiente.
 */
export function resolveAttendanceIdempotencyKey(
  pending: AttendanceIdempotentState | null,
  action: AttendanceActionType,
  employeeId?: string,
  attendanceRecordIdOrGenerator?: string | null | (() => string),
  extraDataOrKeyGenerator?: string | null | (() => string),
  keyGenerator?: () => string
): { state: AttendanceIdempotentState; key: string; isReused: boolean } {
  let targetRecordId: string | undefined = undefined;
  let targetBreakId: string | undefined = undefined;
  let targetBreakType: string | undefined = undefined;
  let generator: () => string = generateIdempotencyKey;

  if (typeof attendanceRecordIdOrGenerator === 'function') {
    generator = attendanceRecordIdOrGenerator;
  } else {
    targetRecordId = attendanceRecordIdOrGenerator || undefined;
    if (typeof extraDataOrKeyGenerator === 'function') {
      generator = extraDataOrKeyGenerator;
    } else if (typeof extraDataOrKeyGenerator === 'string') {
      if (action === 'BREAK_IN') {
        targetBreakType = extraDataOrKeyGenerator;
      } else if (action === 'BREAK_OUT') {
        targetBreakId = extraDataOrKeyGenerator;
      }
      if (typeof keyGenerator === 'function') {
        generator = keyGenerator;
      }
    }
  }

  let signature = `${action}|${employeeId || ''}`;
  if (action === 'CLOCK_OUT' && targetRecordId) {
    signature = `${action}|${employeeId || ''}|${targetRecordId}`;
  } else if (action === 'BREAK_IN') {
    signature = `${action}|${employeeId || ''}|${targetRecordId || ''}|${targetBreakType || ''}`;
  } else if (action === 'BREAK_OUT') {
    signature = `${action}|${employeeId || ''}|${targetRecordId || ''}|${targetBreakId || ''}`;
  }

  if (pending && pending.action === action && pending.signature === signature) {
    return { state: pending, key: pending.key, isReused: true };
  }
  const key = generator();
  const state: AttendanceIdempotentState = {
    action,
    signature,
    key,
    employeeId: employeeId || '',
    attendanceRecordId: targetRecordId,
    attendanceBreakId: targetBreakId,
    breakType: targetBreakType
  };
  return { state, key, isReused: false };
}

const ATTENDANCE_PENDING_STORAGE_KEY = 'turnoshift_pending_attendance_attempt';

/**
 * Almacena en sessionStorage el intento de marcación pendiente para recuperarlo tras recargar la pantalla.
 */
export function savePendingAttendanceAttempt(state: AttendanceIdempotentState | null): void {
  if (typeof window === 'undefined' || !window.sessionStorage) return;
  if (!state) {
    window.sessionStorage.removeItem(ATTENDANCE_PENDING_STORAGE_KEY);
  } else {
    try {
      window.sessionStorage.setItem(ATTENDANCE_PENDING_STORAGE_KEY, JSON.stringify(state));
    } catch {
    }
  }
}

/**
 * Recupera el intento de marcación pendiente guardado tras recargar la página.
 */
export function loadPendingAttendanceAttempt(): AttendanceIdempotentState | null {
  if (typeof window === 'undefined' || !window.sessionStorage) return null;
  try {
    const raw = window.sessionStorage.getItem(ATTENDANCE_PENDING_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (parsed && parsed.action && parsed.key && parsed.signature) {
      return parsed as AttendanceIdempotentState;
    }
  } catch {
  }
  return null;
}

/**
 * Limpia el intento de marcación pendiente tras confirmación definitiva.
 */
export function clearPendingAttendanceAttempt(): void {
  if (typeof window === 'undefined' || !window.sessionStorage) return;
  try {
    window.sessionStorage.removeItem(ATTENDANCE_PENDING_STORAGE_KEY);
  } catch {
  }
}

/**
 * Evalúa si un error es de red o resultado incierto, conservando la clave pendiente para reintentos.
 * Si es un error definitivo del servidor (4xx), descarta la clave para no reintentar a ciegas.
 */
export function handleAttendanceIdempotencyError(
  pending: AttendanceIdempotentState | null,
  error: unknown
): { pendingState: AttendanceIdempotentState | null; isUncertain: boolean } {
  const isNetwork =
    (error instanceof ApiProblemError && (error.isNetworkError || error.status === 0 || error.status >= 500)) ||
    (error instanceof TypeError) ||
    (!(error instanceof ApiProblemError) && error instanceof Error);

  if (isNetwork) {
    return { pendingState: pending, isUncertain: true };
  }
  return { pendingState: null, isUncertain: false };
}

/**
 * Evalúa el estado observado del servidor frente a un intento de marcación previo incierto.
 *
 * Invariante de seguridad y neutralidad:
 * Dado que el contrato GET /my/status solo expone el estado global ('ABIERTA' | 'SIN_JORNADA')
 * sin correlación con Idempotency-Key ni trazabilidad de la solicitud específica:
 * - Observar 'ABIERTA' o 'SIN_JORNADA' NUNCA confirma el éxito de una marcación concreta.
 * - NUNCA descarta la clave pendiente ni asume que el resultado está resuelto.
 * - Retorna un mensaje neutral y conserva el estado para permitir el reintento seguro con la misma clave.
 */
export function evaluateServerStatusForUncertainAttempt(
  pending: AttendanceIdempotentState | null,
  observedStatus: 'ABIERTA' | 'SIN_JORNADA'
): {
  isResolved: false;
  pendingState: AttendanceIdempotentState | null;
  observedStatusLabel: string;
  neutralMessage: string;
} {
  const statusLabel = observedStatus === 'ABIERTA' ? 'Jornada abierta' : 'Sin jornada activa';
  let actionLabel = 'marcación';
  if (pending?.action === 'CLOCK_IN') actionLabel = 'entrada';
  else if (pending?.action === 'CLOCK_OUT') actionLabel = 'salida';
  else if (pending?.action === 'BREAK_IN') actionLabel = 'inicio de pausa';
  else if (pending?.action === 'BREAK_OUT') actionLabel = 'fin de pausa';

  return {
    isResolved: false,
    pendingState: pending,
    observedStatusLabel: statusLabel,
    neutralMessage: `Estado observado en el servidor: ${statusLabel}. Esta consulta general no confirma si tu solicitud de ${actionLabel} fue procesada ni permite descartar su clave. Reintenta la operación con la misma clave para que el servidor confirme el resultado de forma segura.`
  };
}

/**
 * Valida si es seguro iniciar una nueva acción de marcación frente al estado actual de idempotencia.
 * Evita que un intento incierto descartado o desincronizado provoque:
 * - Marcaciones duplicadas (ej. segunda entrada con clave nueva mientras la primera sigue en proceso).
 * - Cierre de una jornada distinta (ej. registrar entrada mientras hay una salida incierta que podría llegar tarde y cerrar la nueva jornada).
 */
export function canSafelyInitiateAttendanceAction(
  pending: AttendanceIdempotentState | null,
  isUncertain: boolean,
  targetAction: AttendanceActionType
): { allowed: boolean; warning?: string } {
  if (!isUncertain || !pending) {
    return { allowed: true };
  }

  if (pending.action !== targetAction) {
    if (pending.action === 'CLOCK_OUT' && targetAction === 'CLOCK_IN') {
      return {
        allowed: false,
        warning: 'Hay una marcación de salida en estado incierto. No es seguro iniciar una nueva entrada sin antes reintentar la salida con su clave original, ya que una respuesta tardía de la salida podría cerrar la nueva jornada.'
      };
    }
    if (pending.action === 'CLOCK_IN' && targetAction === 'CLOCK_OUT') {
      return {
        allowed: false,
        warning: 'Hay una marcación de entrada en estado incierto. No es seguro marcar salida sin antes reintentar y confirmar la entrada con su clave original.'
      };
    }
    if (pending.action === 'BREAK_IN' && targetAction === 'BREAK_OUT') {
      return {
        allowed: false,
        warning: 'Hay un inicio de pausa en estado incierto. Debe confirmarse el inicio con su clave original antes de finalizar la pausa.'
      };
    }
    if (pending.action === 'BREAK_OUT' && targetAction === 'BREAK_IN') {
      return {
        allowed: false,
        warning: 'Hay un fin de pausa en estado incierto. Debe confirmarse el fin de la pausa previa antes de iniciar otra.'
      };
    }
    if (pending.action === 'BREAK_IN' && targetAction === 'CLOCK_OUT') {
      return {
        allowed: false,
        warning: 'Hay un inicio de pausa en estado incierto. Debe confirmarse la pausa antes de marcar la salida.'
      };
    }
  }

  return { allowed: true };
}

/**
 * Formatea un instante UTC en fecha y hora legible en la zona horaria indicada.
 * Ejemplo: "07/11/2026 08:30:15"
 */
export function formatAttendanceDateTime(isoUtc: string | null | undefined, timeZone: string = 'UTC'): string {
  if (!isoUtc) return '—';
  try {
    const date = new Date(isoUtc);
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false
    }).format(date);
  } catch {
    return isoUtc;
  }
}

/**
 * Formatea solo la fecha (día/mes/año) en la zona horaria indicada.
 * Ejemplo: "07/11/2026"
 */
export function formatAttendanceDate(isoUtc: string | null | undefined, timeZone: string = 'UTC'): string {
  if (!isoUtc) return '—';
  try {
    const date = new Date(isoUtc);
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit'
    }).format(date);
  } catch {
    return isoUtc.slice(0, 10);
  }
}

/**
 * Formatea solo la hora (hora:minutos) en la zona horaria indicada.
 * Ejemplo: "08:30"
 */
export function formatAttendanceTime(isoUtc: string | null | undefined, timeZone: string = 'UTC'): string {
  if (!isoUtc) return '—';
  try {
    const date = new Date(isoUtc);
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      hour: '2-digit',
      minute: '2-digit',
      hour12: false
    }).format(date);
  } catch {
    return '—';
  }
}

/**
 * Calcula la duración entre la entrada y la salida en formato "Xh Ym".
 * Si la salida es nula, devuelve "En curso".
 */
export function calculateAttendanceDuration(
  clockInAt: string,
  clockOutAt: string | null | undefined
): string {
  if (!clockOutAt) {
    return 'En curso';
  }
  const startMs = new Date(clockInAt).getTime();
  const endMs = new Date(clockOutAt).getTime();
  const diffMs = Math.max(0, endMs - startMs);

  const totalMinutes = Math.floor(diffMs / (1000 * 60));
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;

  if (hours === 0) {
    return `${minutes}m`;
  }
  return minutes > 0 ? `${hours}h ${minutes}m` : `${hours}h`;
}

/**
 * Devuelve si una jornada cruzó medianoche en la zona horaria de la organización.
 */
export function isAttendanceOvernight(
  clockInAt: string,
  clockOutAt: string | null | undefined,
  timeZone: string = 'UTC'
): boolean {
  if (!clockOutAt) return false;
  const inDate = formatAttendanceDate(clockInAt, timeZone);
  const outDate = formatAttendanceDate(clockOutAt, timeZone);
  return inDate !== outDate;
}
