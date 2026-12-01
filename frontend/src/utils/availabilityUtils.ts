import type { WeeklyAvailabilitySlot } from '../types/availability';
import { addDays } from './dateUtils.ts';

export const DAY_NAMES = ['', 'Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];

export interface AvailabilityNotice {
  status: 'LOADING' | 'ERROR' | 'UNREGISTERED' | 'MATCH' | 'OUTSIDE' | 'OVERNIGHT';
  message: string;
}

export interface EvaluateNoticeParams {
  employeeId: string;
  date: string;
  startTime: string;
  endTime: string;
  employeeSlots: WeeklyAvailabilitySlot[];
  timeZone?: string;
  isLoading?: boolean;
  hasError?: boolean;
}

export function getIsoDayOfWeek(dateStr: string): number {
  if (!dateStr || !dateStr.includes('-')) return 1;
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  const day = dt.getUTCDay();
  return day === 0 ? 7 : day;
}

/**
 * Convierte un string de hora HH:mm a minutos desde medianoche (0..1440).
 * "00:00" -> 0, "23:59" -> 1439, "24:00" -> 1440.
 * NO redondea automáticamente 23:59 a 1440 para respetar la exactitud de los intervalos.
 */
export function timeToMinutes(t: string): number {
  if (!t) return 0;
  if (t === '24:00') return 1440;
  const [h, m] = t.split(':').map(Number);
  return h * 60 + m;
}

/**
 * Comprueba si un intervalo [reqStartStr, reqEndStr] dentro de un mismo día
 * está completamente cubierto por una o más franjas de disponibilidad habitual sin huecos.
 * Respeta la duración exacta sin redondear 23:59 a 24:00.
 */
export function checkIntervalCoverage(
  slots: { startTime: string; endTime: string }[],
  reqStartStr: string,
  reqEndStr: string
): { isCovered: boolean; matchingSlots: { startTime: string; endTime: string }[] } {
  if (!slots || slots.length === 0) {
    return { isCovered: false, matchingSlots: [] };
  }

  const reqStart = timeToMinutes(reqStartStr);
  const reqEnd = timeToMinutes(reqEndStr);

  if (reqStart >= reqEnd) {
    return { isCovered: false, matchingSlots: [] };
  }

  // Filtrar franjas que solapen el intervalo requerido
  const overlapping = slots
    .map((slot) => ({
      slot,
      start: timeToMinutes(slot.startTime),
      end: timeToMinutes(slot.endTime)
    }))
    .filter((s) => s.end > reqStart && s.start < reqEnd)
    .sort((a, b) => a.start - b.start);

  if (overlapping.length === 0) {
    return { isCovered: false, matchingSlots: [] };
  }

  // La primera franja debe comenzar a más tardar en el inicio requerido
  if (overlapping[0].start > reqStart) {
    return { isCovered: false, matchingSlots: [] };
  }

  let currentCoveredEnd = overlapping[0].end;
  const usedSlots = [overlapping[0].slot];

  for (let i = 1; i < overlapping.length; i++) {
    if (currentCoveredEnd >= reqEnd) break;
    const next = overlapping[i];
    if (next.start > currentCoveredEnd) {
      // Hay un hueco sin cobertura entre franjas
      return { isCovered: false, matchingSlots: [] };
    }
    currentCoveredEnd = Math.max(currentCoveredEnd, next.end);
    usedSlots.push(next.slot);
  }

  const isCovered = currentCoveredEnd >= reqEnd;
  return {
    isCovered,
    matchingSlots: isCovered ? usedSlots : []
  };
}

export function evaluateAvailabilityNotice({
  employeeId,
  date,
  startTime,
  endTime,
  employeeSlots,
  isLoading = false,
  hasError = false
}: EvaluateNoticeParams): AvailabilityNotice | null {
  if (!employeeId || !date) return null;

  if (isLoading) {
    return {
      status: 'LOADING',
      message: 'Consultando disponibilidad habitual del colaborador...'
    };
  }

  if (hasError) {
    return {
      status: 'ERROR',
      message: 'No se pudo consultar la disponibilidad habitual del colaborador. Puede continuar con la asignación bajo criterio operativo.'
    };
  }

  if (!startTime || !endTime) return null;

  const isoDay1 = getIsoDayOfWeek(date);
  const day1Name = DAY_NAMES[isoDay1];

  const day1Slots = employeeSlots
    .filter((s) => s.dayOfWeek === isoDay1)
    .sort((a, b) => a.startTime.localeCompare(b.startTime));

  // Caso 1: Turno que termina exactamente a las 00:00 (medianoche del mismo día).
  // No exige franja del día siguiente; se evalúa exclusivamente contra el Día 1 hasta las 24:00.
  if (endTime === '00:00' && startTime !== '00:00') {
    if (day1Slots.length === 0) {
      return {
        status: 'UNREGISTERED',
        message: `ℹ El colaborador no tiene disponibilidad habitual registrada para los ${day1Name}. Se permite asignar bajo criterio operativo.`
      };
    }

    const coverage = checkIntervalCoverage(day1Slots, startTime, '24:00');
    if (coverage.isCovered) {
      const formattedMatching = coverage.matchingSlots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
      return {
        status: 'MATCH',
        message: `✓ Dentro de la disponibilidad habitual de ${day1Name} (${formattedMatching}).`
      };
    }

    const formattedSlots = day1Slots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
    return {
      status: 'OUTSIDE',
      message: day1Slots.length === 1
        ? `⚠ Fuera de la disponibilidad habitual declarada para ${day1Name} (${formattedSlots}). Puede asignarse bajo criterio operativo.`
        : `⚠ Fuera de las franjas habituales declaradas para ${day1Name} (${formattedSlots}). Puede asignarse bajo criterio operativo.`
    };
  }

  // Caso 2: Turno nocturno que cruza medianoche y continúa en el día siguiente (endTime <= startTime y endTime !== '00:00')
  const isOvernight = (endTime < startTime && endTime !== '00:00') || (endTime === startTime && startTime !== '00:00');

  if (isOvernight) {
    const nextDate = addDays(date, 1);
    const isoDay2 = getIsoDayOfWeek(nextDate);
    const day2Name = DAY_NAMES[isoDay2];

    const day2Slots = employeeSlots
      .filter((s) => s.dayOfWeek === isoDay2)
      .sort((a, b) => a.startTime.localeCompare(b.startTime));

    // Si ambos días carecen de franjas registradas
    if (day1Slots.length === 0 && day2Slots.length === 0) {
      return {
        status: 'UNREGISTERED',
        message: `ℹ El colaborador no tiene disponibilidad habitual registrada para los ${day1Name} ni para los ${day2Name}. Se permite asignar bajo criterio operativo.`
      };
    }

    // Intervalo Día 1: desde startTime hasta medianoche exacta (24:00)
    // Intervalo Día 2: desde medianoche (00:00) hasta endTime
    const day1Coverage = day1Slots.length > 0 ? checkIntervalCoverage(day1Slots, startTime, '24:00') : null;
    const day2Coverage = day2Slots.length > 0 ? checkIntervalCoverage(day2Slots, '00:00', endTime) : null;

    // Caso 2a: Cobertura completa en ambos días
    if (day1Coverage?.isCovered && day2Coverage?.isCovered) {
      const day1MatchStr = day1Coverage.matchingSlots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
      const day2MatchStr = day2Coverage.matchingSlots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
      return {
        status: 'MATCH',
        message: `✓ Dentro de la disponibilidad habitual para el turno nocturno (${day1Name} ${day1MatchStr} y ${day2Name} ${day2MatchStr}).`
      };
    }

    // Caso 2b: Falta de franjas registradas en uno de los dos días (y el otro no queda fuera)
    if (day1Slots.length === 0 && day2Coverage?.isCovered) {
      return {
        status: 'UNREGISTERED',
        message: `ℹ El colaborador no tiene disponibilidad habitual registrada para los ${day1Name} (turno nocturno ${day1Name} a ${day2Name}). Se permite asignar bajo criterio operativo.`
      };
    }

    if (day2Slots.length === 0 && day1Coverage?.isCovered) {
      return {
        status: 'UNREGISTERED',
        message: `ℹ El colaborador no tiene disponibilidad habitual registrada para los ${day2Name} (turno nocturno ${day1Name} a ${day2Name}). Se permite asignar bajo criterio operativo.`
      };
    }

    // Caso 2c: Parte del turno o todo queda fuera de las franjas declaradas
    const formattedDay1 = day1Slots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
    const formattedDay2 = day2Slots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');

    if (!day1Coverage?.isCovered && !day2Coverage?.isCovered) {
      if (day1Slots.length === 0) {
        return {
          status: 'OUTSIDE',
          message: `⚠ Fuera de la disponibilidad habitual declarada para ${day2Name} (${formattedDay2}). Puede asignarse bajo criterio operativo.`
        };
      }
      if (day2Slots.length === 0) {
        return {
          status: 'OUTSIDE',
          message: `⚠ Fuera de la disponibilidad habitual declarada para ${day1Name} (${formattedDay1}). Puede asignarse bajo criterio operativo.`
        };
      }
      return {
        status: 'OUTSIDE',
        message: `⚠ Fuera de las franjas habituales declaradas para el turno nocturno (${day1Name}: ${formattedDay1}; ${day2Name}: ${formattedDay2}). Puede asignarse bajo criterio operativo.`
      };
    }

    if (!day1Coverage?.isCovered) {
      return {
        status: 'OUTSIDE',
        message: `⚠ Fuera de la disponibilidad habitual declarada para ${day1Name} (${formattedDay1}). Puede asignarse bajo criterio operativo.`
      };
    }

    return {
      status: 'OUTSIDE',
      message: `⚠ Fuera de la disponibilidad habitual declarada para ${day2Name} (${formattedDay2}). Puede asignarse bajo criterio operativo.`
    };
  }

  // Caso 3: Turnos diurnos estándar (mismo día, startTime < endTime)
  if (day1Slots.length === 0) {
    return {
      status: 'UNREGISTERED',
      message: `ℹ El colaborador no tiene disponibilidad habitual registrada para los ${day1Name}. Se permite asignar bajo criterio operativo.`
    };
  }

  const coverage = checkIntervalCoverage(day1Slots, startTime, endTime);

  if (coverage.isCovered) {
    const formatted = coverage.matchingSlots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
    return {
      status: 'MATCH',
      message: `✓ Dentro de la disponibilidad habitual de ${day1Name} (${formatted}).`
    };
  }

  const formattedSlots = day1Slots.map((s) => `${s.startTime} a ${s.endTime}`).join(', ');
  return {
    status: 'OUTSIDE',
    message: day1Slots.length === 1
      ? `⚠ Fuera de la disponibilidad habitual declarada para ${day1Name} (${formattedSlots}). Puede asignarse bajo criterio operativo.`
      : `⚠ Fuera de las franjas habituales declaradas para ${day1Name} (${formattedSlots}). Puede asignarse bajo criterio operativo.`
  };
}

export function validateDaySlots(
  dayName: string,
  slots: { startTime: string; endTime: string }[]
): string | null {
  for (let i = 0; i < slots.length; i++) {
    const slot = slots[i];
    if (!slot.startTime || !slot.endTime) {
      return `En el ${dayName}, debes especificar la hora de inicio y fin para la franja #${i + 1}.`;
    }
    if (slot.startTime >= slot.endTime) {
      return `En el ${dayName} (franja #${i + 1}), la hora de inicio (${slot.startTime}) debe ser anterior a la hora de fin (${slot.endTime}).`;
    }
  }

  const sortedSlots = [...slots].sort((a, b) => a.startTime.localeCompare(b.startTime));
  for (let i = 0; i < sortedSlots.length - 1; i++) {
    const current = sortedSlots[i];
    const next = sortedSlots[i + 1];
    if (next.startTime < current.endTime) {
      return `En el ${dayName}, las franjas horarias (${current.startTime}-${current.endTime} y ${next.startTime}-${next.endTime}) se solapan. Deben ser intervalos independientes.`;
    }
  }

  return null;
}
