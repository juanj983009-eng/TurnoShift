/**
 * TurnoShift — Vacation Utilities (Bloque 4)
 * Utilidades para cálculo de días calendario, desglose multi-anual en zona horaria,
 * formateo de transacciones del libro mayor y etiquetas descriptivas.
 */

import type { VacationBreakdownDto } from '../types/absence';
import type { VacationTransactionType } from '../types/vacation';

export interface VacationDaysCalculation {
  readonly isValid: boolean;
  readonly errorMessage?: string;
  readonly totalDays: number;
  readonly daysByYear: VacationBreakdownDto[];
}

/**
 * Calcula los días calendario completos entre startDateStr y endDateStr (ambos YYYY-MM-DD inclusive)
 * y genera el desglose de días por año calendario.
 */
export function calculateVacationDays(
  startDateStr: string,
  endDateStr: string
): VacationDaysCalculation {
  if (!startDateStr || !endDateStr) {
    return {
      isValid: false,
      totalDays: 0,
      daysByYear: []
    };
  }

  if (!/^\d{4}-\d{2}-\d{2}$/.test(startDateStr) || !/^\d{4}-\d{2}-\d{2}$/.test(endDateStr)) {
    return {
      isValid: false,
      errorMessage: 'Formato de fecha inválido. Se requiere YYYY-MM-DD.',
      totalDays: 0,
      daysByYear: []
    };
  }

  if (endDateStr < startDateStr) {
    return {
      isValid: false,
      errorMessage: 'La fecha de fin debe ser igual o posterior a la fecha de inicio.',
      totalDays: 0,
      daysByYear: []
    };
  }

  const [sy, sm, sd] = startDateStr.split('-').map(Number);
  const [ey, em, ed] = endDateStr.split('-').map(Number);

  // Iterar fecha por fecha en UTC mediodía para evitar desviaciones horarias
  const cur = new Date(Date.UTC(sy, sm - 1, sd, 12, 0, 0));
  const end = new Date(Date.UTC(ey, em - 1, ed, 12, 0, 0));

  const yearCounts = new Map<number, number>();
  let total = 0;

  while (cur <= end) {
    const year = cur.getUTCFullYear();
    yearCounts.set(year, (yearCounts.get(year) ?? 0) + 1);
    total++;
    // Avanzar 1 día
    cur.setUTCDate(cur.getUTCDate() + 1);
  }

  const daysByYear: VacationBreakdownDto[] = Array.from(yearCounts.entries())
    .sort(([y1], [y2]) => y1 - y2)
    .map(([periodYear, daysRequested]) => ({
      periodYear,
      daysRequested
    }));

  return {
    isValid: true,
    totalDays: total,
    daysByYear
  };
}

/**
 * Formatea un número de días en español ('1 día', '5 días', '0.5 días').
 */
export function formatVacationDays(days: number): string {
  const rounded = Number(days.toFixed(2));
  if (rounded === 1) {
    return '1 día';
  }
  return `${rounded} días`;
}

/**
 * Diccionario de tipos de transacción del libro mayor a etiquetas legibles en español.
 */
export const VACATION_TRANSACTION_TYPE_LABELS: Record<string, string> = {
  ASIGNACION_INICIAL: 'Asignación inicial',
  AJUSTE_ADMINISTRATIVO: 'Ajuste administrativo',
  RESERVA_SOLICITUD: 'Reserva por solicitud',
  LIBERACION_RECHAZO: 'Liberación por rechazo',
  LIBERACION_CANCELACION: 'Liberación por cancelación',
  CONSUMO_APROBACION: 'Cargo por aprobación',
  REVERSION_CONSUMO: 'Reversión de consumo'
};

/**
 * Estilos y colores semánticos para los tipos de transacción del ledger.
 */
export function getVacationTransactionBadge(type: VacationTransactionType | string): {
  label: string;
  badgeClass: string;
  deltaClass: string;
} {
  const label = VACATION_TRANSACTION_TYPE_LABELS[type] || type;

  switch (type) {
    case 'ASIGNACION_INICIAL':
    case 'AJUSTE_ADMINISTRATIVO':
      return {
        label,
        badgeClass: 'vacation-badge--primary',
        deltaClass: 'vacation-delta--positive'
      };
    case 'RESERVA_SOLICITUD':
      return {
        label,
        badgeClass: 'vacation-badge--warning',
        deltaClass: 'vacation-delta--neutral'
      };
    case 'CONSUMO_APROBACION':
      return {
        label,
        badgeClass: 'vacation-badge--info',
        deltaClass: 'vacation-delta--negative'
      };
    case 'LIBERACION_RECHAZO':
    case 'LIBERACION_CANCELACION':
    case 'REVERSION_CONSUMO':
      return {
        label,
        badgeClass: 'vacation-badge--neutral',
        deltaClass: 'vacation-delta--positive'
      };
    default:
      return {
        label,
        badgeClass: 'vacation-badge--neutral',
        deltaClass: 'vacation-delta--neutral'
      };
  }
}
