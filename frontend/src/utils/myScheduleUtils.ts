import type { MyPublishedShiftItemResponse, PlannedBreakDto } from '../types/schedule';

export interface ShiftBreakSummary {
  grossMinutes: number;
  nonComputableBreakMinutes: number;
  computableBreakMinutes: number;
  netMinutes: number;
}

export interface WeeklyHoursSummary extends ShiftBreakSummary {
  hasPositionRenames: boolean;
}

export interface ShiftPositionDisplay {
  displayName: string;
  historicalSnapshotName: string | null;
  isRenamed: boolean;
}

function getBreakDurationMinutes(b: PlannedBreakDto): number {
  const start = Date.parse(b.breakStart);
  const end = Date.parse(b.breakEnd);
  if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) {
    return 0;
  }
  return Math.round((end - start) / 60000);
}

/**
 * Calcula la duración bruta, pausas computables/no computables y duración neta de un turno publicado.
 */
export function calculateShiftBreakSummary(shift: MyPublishedShiftItemResponse): ShiftBreakSummary {
  const grossMinutes = Math.max(0, shift.durationMinutes);
  let nonComputableBreakMinutes = 0;
  let computableBreakMinutes = 0;

  for (const b of shift.plannedBreaks ?? []) {
    const mins = getBreakDurationMinutes(b);
    if (b.isComputable === false) {
      nonComputableBreakMinutes += mins;
    } else {
      computableBreakMinutes += mins;
    }
  }

  return {
    grossMinutes,
    nonComputableBreakMinutes,
    computableBreakMinutes,
    netMinutes: Math.max(0, grossMinutes - nonComputableBreakMinutes)
  };
}

/**
 * Calcula el resumen semanal de horas a partir de los turnos publicados reales y sus pausas.
 */
export function calculateWeeklyHoursSummary(
  shifts: readonly MyPublishedShiftItemResponse[],
  apiTotalPlannedMinutes: number
): WeeklyHoursSummary {
  let nonComputableBreakMinutes = 0;
  let computableBreakMinutes = 0;
  let hasPositionRenames = false;

  for (const shift of shifts) {
    const summary = calculateShiftBreakSummary(shift);
    nonComputableBreakMinutes += summary.nonComputableBreakMinutes;
    computableBreakMinutes += summary.computableBreakMinutes;
    if (resolveShiftPositionDisplay(shift).isRenamed) {
      hasPositionRenames = true;
    }
  }

  const grossMinutes = Math.max(0, apiTotalPlannedMinutes);
  return {
    grossMinutes,
    nonComputableBreakMinutes,
    computableBreakMinutes,
    netMinutes: Math.max(0, grossMinutes - nonComputableBreakMinutes),
    hasPositionRenames
  };
}

/**
 * Resuelve el nombre del puesto a mostrar, priorizando el nombre actual del catálogo si difiere
 * y conservando el snapshot histórico de la publicación para trazabilidad.
 */
export function resolveShiftPositionDisplay(shift: MyPublishedShiftItemResponse): ShiftPositionDisplay {
  const snapshot = (shift.positionName ?? '').trim();
  const current = (shift.currentPositionName ?? '').trim();
  if (current && current !== snapshot) {
    return {
      displayName: current,
      historicalSnapshotName: snapshot || null,
      isRenamed: true
    };
  }
  return {
    displayName: snapshot || current || 'Puesto sin especificar',
    historicalSnapshotName: null,
    isRenamed: false
  };
}

/**
 * Capitaliza únicamente la primera letra de una cadena (evita "30 De Noviembre").
 */
export function capitalizeFirst(text: string): string {
  if (!text) return text;
  return text.charAt(0).toUpperCase() + text.slice(1);
}
