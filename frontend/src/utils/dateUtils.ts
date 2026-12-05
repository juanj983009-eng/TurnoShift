/**
 * TurnoShift — Date and Time Utilities
 * Manejo de semanas ISO (inician en lunes), formateo en zona horaria IANA
 * y conversión exacta entre horario local y UTC ISO sin dependencias externas.
 */

const SPANISH_DAY_NAMES = [
  'Lunes',
  'Martes',
  'Miércoles',
  'Jueves',
  'Viernes',
  'Sábado',
  'Domingo'
];

const SPANISH_DAY_SHORT = ['Lun', 'Mar', 'Mié', 'Jue', 'Vie', 'Sáb', 'Dom'];

/**
 * Extrae la fecha YYYY-MM-DD en la zona horaria indicada a partir de un objeto Date o instante actual.
 */
export function getLocalDateString(input: Date = new Date(), timeZone: string = 'UTC'): string {
  try {
    const formatter = new Intl.DateTimeFormat('en-CA', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit'
    });
    return formatter.format(input);
  } catch {
    return input.toISOString().slice(0, 10);
  }
}

/**
 * Obtiene la fecha (YYYY-MM-DD) del lunes correspondiente a la semana de la fecha dada,
 * calculada a partir de la fecha local en la zona horaria de la organización.
 */
export function getMonday(input?: Date | string, timeZone: string = 'UTC'): string {
  let targetDateStr: string;

  if (!input) {
    targetDateStr = getLocalDateString(new Date(), timeZone);
  } else if (input instanceof Date) {
    targetDateStr = getLocalDateString(input, timeZone);
  } else if (typeof input === 'string') {
    targetDateStr = input.slice(0, 10);
    if (!/^\d{4}-\d{2}-\d{2}$/.test(targetDateStr)) {
      targetDateStr = getLocalDateString(new Date(), timeZone);
    }
  } else {
    targetDateStr = getLocalDateString(new Date(), timeZone);
  }

  const parts = targetDateStr.split('-');
  const y = Number(parts[0]);
  const m = Number(parts[1]);
  const d = Number(parts[2]);

  if (isNaN(y) || isNaN(m) || isNaN(d)) {
    targetDateStr = getLocalDateString(new Date(), timeZone);
    const fallbackParts = targetDateStr.split('-');
    const fy = Number(fallbackParts[0]);
    const fm = Number(fallbackParts[1]);
    const fd = Number(fallbackParts[2]);
    const fallbackUtc = new Date(Date.UTC(fy, fm - 1, fd, 12, 0, 0));
    const fallbackDow = fallbackUtc.getUTCDay();
    const fallbackDiff = fallbackDow === 0 ? -6 : 1 - fallbackDow;
    fallbackUtc.setUTCDate(fallbackUtc.getUTCDate() + fallbackDiff);
    return fallbackUtc.toISOString().slice(0, 10);
  }

  // Usar mediodía UTC con el YYYY-MM-DD local para determinar el día de la semana sin desviaciones horarias
  const dateUtc = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  const dayOfWeek = dateUtc.getUTCDay(); // 0 es Domingo, 1 es Lunes...
  const diffToMonday = dayOfWeek === 0 ? -6 : 1 - dayOfWeek;
  dateUtc.setUTCDate(dateUtc.getUTCDate() + diffToMonday);
  return dateUtc.toISOString().slice(0, 10);
}

/**
 * Añade o sustrae N días a una fecha en formato YYYY-MM-DD.
 */
export function addDays(dateStr: string, days: number): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1, d + days, 12, 0, 0));
  return date.toISOString().slice(0, 10);
}

/**
 * Devuelve los 7 días de la semana a partir del lunes dado.
 */
export function getWeekDays(mondayStr: string): Array<{
  date: string;
  dayName: string;
  dayShort: string;
  dayNumber: string;
  dayIndex: number;
}> {
  return Array.from({ length: 7 }, (_, i) => {
    const date = addDays(mondayStr, i);
    const dayNumber = date.slice(8, 10);
    return {
      date,
      dayName: SPANISH_DAY_NAMES[i],
      dayShort: SPANISH_DAY_SHORT[i],
      dayNumber,
      dayIndex: i
    };
  });
}

/**
 * Formatea una hora en formato HH:mm según la zona horaria indicada.
 */
export function formatTime(isoUtc: string, timeZone: string): string {
  try {
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      hour: '2-digit',
      minute: '2-digit',
      hour12: false
    }).format(new Date(isoUtc));
  } catch {
    return isoUtc.slice(11, 16);
  }
}

/**
 * Formatea un rango de horas (ej: "08:00 – 16:00") en la zona horaria indicada.
 */
export function formatTimeRange(startsAt: string, endsAt: string, timeZone: string): string {
  return `${formatTime(startsAt, timeZone)} – ${formatTime(endsAt, timeZone)}`;
}

/**
 * Formatea una fecha de forma legible (ej: "Lunes, 2 de noviembre").
 */
export function formatDateReadable(isoUtcOrDate: string, timeZone: string): string {
  try {
    const d = isoUtcOrDate.includes('T')
      ? new Date(isoUtcOrDate)
      : new Date(`${isoUtcOrDate}T12:00:00Z`);
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'long',
      day: 'numeric',
      month: 'long'
    }).format(d);
  } catch {
    return isoUtcOrDate.slice(0, 10);
  }
}

/**
 * Formatea una fecha completa incluyendo el año (ej: "lunes, 30 de noviembre de 2026").
 */
export function formatDateWithYearReadable(isoUtcOrDate: string, timeZone: string): string {
  try {
    const d = isoUtcOrDate.includes('T')
      ? new Date(isoUtcOrDate)
      : new Date(`${isoUtcOrDate}T12:00:00Z`);
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'long',
      day: 'numeric',
      month: 'long',
      year: 'numeric'
    }).format(d);
  } catch {
    return isoUtcOrDate.slice(0, 10);
  }
}

/**
 * Formatea una duración en minutos a formato legible (ej: 480 -> "8 h", 450 -> "7 h 30 m").
 */
export function formatDurationMinutes(minutes: number): string {
  if (minutes <= 0) return '0 h';
  const hours = Math.floor(minutes / 60);
  const remainingMinutes = minutes % 60;
  if (remainingMinutes === 0) {
    return `${hours} h`;
  }
  return `${hours} h ${remainingMinutes} m`;
}

/**
 * Formatea minutos de descanso mínimo en formato horas y minutos exacto (ej: 660 -> "11 h", 675 -> "11 h 15 min").
 */
export function formatRestMinutesReadable(minutes: number): string {
  if (!minutes || minutes <= 0) return '0 h';
  const hours = Math.floor(minutes / 60);
  const remainingMinutes = minutes % 60;
  if (remainingMinutes === 0) {
    return `${hours} h`;
  }
  return `${hours} h ${remainingMinutes} min`;
}

/**
 * Devuelve el número de semana ISO (1..53) para una fecha YYYY-MM-DD.
 */
export function getISOWeekNumber(dateStr: string): number {
  const [y, m, d] = dateStr.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  const day = (date.getUTCDay() + 6) % 7; // 0 para lunes, 6 para domingo
  date.setUTCDate(date.getUTCDate() - day + 3); // Jueves de esa semana
  const firstThursday = new Date(Date.UTC(date.getUTCFullYear(), 0, 4));
  const diffMs = date.getTime() - firstThursday.getTime();
  return 1 + Math.round(diffMs / (7 * 86400000));
}

const SPANISH_MONTHS = [
  'enero',
  'febrero',
  'marzo',
  'abril',
  'mayo',
  'junio',
  'julio',
  'agosto',
  'septiembre',
  'octubre',
  'noviembre',
  'diciembre'
];

/**
 * Formatea un rango semanal en formato compacto, legible y completo con año y semana (ej: "Semana 6 · 2 al 8 de febrero de 2026").
 */
export function formatWeekRangeReadable(mondayStr: string, sundayStr: string): string {
  try {
    const [sy, sm, sd] = mondayStr.split('-').map(Number);
    const [ey, em, ed] = sundayStr.split('-').map(Number);
    const weekNum = getISOWeekNumber(mondayStr);

    const startMonth = SPANISH_MONTHS[sm - 1] ?? '';
    const endMonth = SPANISH_MONTHS[em - 1] ?? '';

    // Mismo mes y mismo año: "Semana 6 · 2 al 8 de febrero de 2026"
    if (sy === ey && sm === em) {
      return `Semana ${weekNum} · ${sd} al ${ed} de ${endMonth} de ${ey}`;
    }

    // Diferente mes, mismo año: "Semana 5 · 26 de enero al 1 de febrero de 2026"
    if (sy === ey) {
      return `Semana ${weekNum} · ${sd} de ${startMonth} al ${ed} de ${endMonth} de ${ey}`;
    }

    // Diferente año: "Semana 52 · 29 de dic de 2025 al 4 de ene de 2026"
    return `Semana ${weekNum} · ${sd} de ${startMonth.slice(0, 3)} de ${sy} al ${ed} de ${endMonth.slice(0, 3)} de ${ey}`;
  } catch {
    return `Semana ${mondayStr} al ${sundayStr}`;
  }
}

/**
 * Extrae la fecha YYYY-MM-DD local y la hora HH:mm local desde un ISO UTC en la zona horaria dada.
 */
export function isoToLocalDateTimeParts(
  isoUtc: string,
  timeZone: string
): { date: string; time: string } {
  try {
    const formatter = new Intl.DateTimeFormat('en-CA', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false
    });
    const parts = formatter.formatToParts(new Date(isoUtc));
    const year = parts.find((p) => p.type === 'year')?.value ?? '2026';
    const month = parts.find((p) => p.type === 'month')?.value ?? '01';
    const day = parts.find((p) => p.type === 'day')?.value ?? '01';
    const hour = parts.find((p) => p.type === 'hour')?.value ?? '00';
    const minute = parts.find((p) => p.type === 'minute')?.value ?? '00';
    return {
      date: `${year}-${month}-${day}`,
      time: `${hour}:${minute}`
    };
  } catch {
    return {
      date: isoUtc.slice(0, 10),
      time: isoUtc.slice(11, 16)
    };
  }
}

/**
 * Obtiene el desplazamiento en milisegundos (offset) de una zona horaria respecto a UTC para un instante dado.
 * offsetMs = horaLocal - horaUtc.
 */
function getTimeZoneOffsetMs(date: Date, timeZone: string): number {
  try {
    const fmt = new Intl.DateTimeFormat('en-CA', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false
    });
    const parts = fmt.formatToParts(date);
    const y = Number(parts.find((p) => p.type === 'year')?.value);
    const m = Number(parts.find((p) => p.type === 'month')?.value);
    const d = Number(parts.find((p) => p.type === 'day')?.value);
    const h = Number(parts.find((p) => p.type === 'hour')?.value);
    const min = Number(parts.find((p) => p.type === 'minute')?.value);
    const s = Number(parts.find((p) => p.type === 'second')?.value);
    const asLocal = Date.UTC(y, m - 1, d, h, min, s);
    return asLocal - date.getTime();
  } catch {
    return 0;
  }
}

/**
 * Convierte una fecha YYYY-MM-DD y hora HH:mm en la zona horaria dada a un string ISO UTC.
 * Detecta y rechaza tanto horas inexistentes (adelanto por DST) como horas ambiguas (retraso por DST).
 * En caso de hora ambigua, informa al usuario y exige seleccionar otra hora para evitar discrepancias.
 */
export function localDateTimeToUtcIso(dateStr: string, timeStr: string, timeZone: string): string {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) {
    throw new Error(`Formato de fecha inválido: '${dateStr}'. Se requiere YYYY-MM-DD.`);
  }
  if (!/^\d{2}:\d{2}$/.test(timeStr)) {
    throw new Error(`Formato de hora inválido: '${timeStr}'. Se requiere HH:mm.`);
  }

  const naiveUtc = new Date(`${dateStr}T${timeStr}:00Z`);
  if (isNaN(naiveUtc.getTime())) {
    throw new Error(`Fecha u hora inválida: '${dateStr} ${timeStr}'.`);
  }

  // Muestrear desplazamientos a lo largo del día y adyacencias para capturar posibles cambios de huso (DST)
  const sampleHours = [-24, -18, -12, -6, 0, 6, 12, 18, 24];
  const uniqueOffsets = new Set<number>();
  for (const h of sampleHours) {
    const sampleDate = new Date(naiveUtc.getTime() + h * 3600 * 1000);
    uniqueOffsets.add(getTimeZoneOffsetMs(sampleDate, timeZone));
  }

  const matchingTimestamps = new Set<number>();
  for (const offsetMs of uniqueOffsets) {
    const candidateUtc = new Date(naiveUtc.getTime() - offsetMs);
    const roundtrip = isoToLocalDateTimeParts(candidateUtc.toISOString(), timeZone);
    if (roundtrip.date === dateStr && roundtrip.time === timeStr) {
      matchingTimestamps.add(candidateUtc.getTime());
    }
  }

  if (matchingTimestamps.size === 0) {
    throw new Error(
      `La hora local '${timeStr}' en la fecha '${dateStr}' no existe en la zona horaria '${timeZone}' (adelanto de hora por cambio de horario estacional / DST). Por favor, elige otra hora.`
    );
  }

  if (matchingTimestamps.size > 1) {
    throw new Error(
      `La hora local '${timeStr}' en la fecha '${dateStr}' es ambigua en la zona horaria '${timeZone}' (retraso de hora por cambio de horario estacional / DST; ocurre dos veces). Por favor, elige otra hora para evitar discrepancias.`
    );
  }

  const exactUtcMs = Array.from(matchingTimestamps)[0];
  return new Date(exactUtcMs).toISOString();
}

/**
 * Convierte un turno definido por fecha, hora inicio y hora fin a su intervalo UTC ISO.
 * Soporta cruce de medianoche (turnos nocturnos donde hora fin <= hora inicio).
 */
export function convertShiftToUtcInterval(
  dateStr: string,
  startTime: string,
  endTime: string,
  timeZone: string
): { startsAt: string; endsAt: string; isOvernight: boolean } {
  const isOvernight = endTime <= startTime;
  const endDateStr = isOvernight ? addDays(dateStr, 1) : dateStr;

  const startsAt = localDateTimeToUtcIso(dateStr, startTime, timeZone);
  const endsAt = localDateTimeToUtcIso(endDateStr, endTime, timeZone);

  const startMs = new Date(startsAt).getTime();
  const endMs = new Date(endsAt).getTime();

  if (endMs <= startMs) {
    throw new Error('La hora de fin debe ser posterior a la hora de inicio en el tiempo real.');
  }

  return { startsAt, endsAt, isOvernight };
}

/**
 * Devuelve el año y mes YYYY-MM en la zona horaria indicada.
 */
export function getLocalMonthString(input: Date = new Date(), timeZone: string = 'UTC'): string {
  const localDate = getLocalDateString(input, timeZone);
  return localDate.slice(0, 7);
}

/**
 * Añade o sustrae N meses a un string en formato YYYY-MM.
 */
export function addMonths(yearMonth: string, months: number): string {
  const [y, m] = yearMonth.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1 + months, 1, 12, 0, 0));
  const ry = date.getUTCFullYear();
  const rm = String(date.getUTCMonth() + 1).padStart(2, '0');
  return `${ry}-${rm}`;
}

/**
 * Formatea un mes en formato legible en español (ej: "2026-11" -> "Noviembre de 2026").
 */
export function formatMonthReadable(yearMonth: string): string {
  try {
    const [y, m] = yearMonth.split('-').map(Number);
    const monthName = SPANISH_MONTHS[m - 1] ?? '';
    const capitalized = monthName.charAt(0).toUpperCase() + monthName.slice(1);
    return `${capitalized} de ${y}`;
  } catch {
    return yearMonth;
  }
}

/**
 * Obtiene la lista de lunes (YYYY-MM-DD) de todas las semanas que cubren los días del mes indicado.
 * Contempla correctamente meses que inician o terminan a mitad de semana.
 */
export function getMonthWeeks(yearMonth: string, timeZone: string = 'UTC'): string[] {
  const [y, m] = yearMonth.split('-').map(Number);
  const firstDayStr = `${yearMonth}-01`;
  const nextMonthZero = new Date(Date.UTC(y, m, 0, 12, 0, 0));
  const lastDay = nextMonthZero.getUTCDate();
  const lastDayStr = `${yearMonth}-${String(lastDay).padStart(2, '0')}`;

  const firstMonday = getMonday(firstDayStr, timeZone);
  const lastMonday = getMonday(lastDayStr, timeZone);

  const weeks: string[] = [];
  let curr = firstMonday;
  while (curr <= lastMonday) {
    weeks.push(curr);
    curr = addDays(curr, 7);
  }
  return weeks;
}

/**
 * Determina si una fecha YYYY-MM-DD pertenece al mes YYYY-MM.
 */
export function isDateInMonth(dateStr: string, yearMonth: string): boolean {
  return dateStr.startsWith(yearMonth);
}

/**
 * Determina si un turno es nocturno (cruza medianoche a un día posterior).
 * Un turno que termina exactamente a las 00:00 NO exige ni pertenece al día siguiente.
 */
export function isNightShift(startsAt: string, endsAt: string, timeZone: string): boolean {
  const startParts = isoToLocalDateTimeParts(startsAt, timeZone);
  const endParts = isoToLocalDateTimeParts(endsAt, timeZone);
  return startParts.date !== endParts.date && endParts.time !== '00:00';
}
