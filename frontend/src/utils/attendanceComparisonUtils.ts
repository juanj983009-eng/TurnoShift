/**
 * TurnoShift — Attendance Comparison Utilities
 * Lógica pura para la comparativa entre turnos planificados (publicados) y registros reales de asistencia.
 * Manejo de zonas horarias institucionales, cálculo de semanas de cobertura y cruce de medianoche.
 *
 * Principio de neutralidad y desacoplamiento:
 * No asocia forzadamente jornadas con turnos ni marca tardanzas, ausencias, horas extra o incumplimientos.
 */

import type { PublishedShiftItemResponse } from '../types/schedule';
import type { AttendanceRecordWithEmployee } from '../types/attendance';
import type { EmployeeResponse } from '../types/employee';
import {
  getMonday,
  addDays,
  isoToLocalDateTimeParts,
  formatDateReadable
} from './dateUtils.ts';

export type PlannedColumnStatus =
  | 'PUBLISHED_WITH_SHIFTS'
  | 'PUBLISHED_NO_SHIFTS'
  | 'UNPUBLISHED_WEEK';

/**
 * Resuelve el estado de visualización de la columna planificada distinguiendo:
 * 1. Semana sin publicación oficial: "Horario no publicado"
 * 2. Semana publicada sin turnos para el colaborador: "Sin turno planificado"
 * 3. Semana publicada con turnos: muestra los turnos reales
 */
export function resolvePlannedColumnStatus(
  plannedShifts: PublishedShiftItemResponse[],
  isWeekPublished: boolean
): {
  status: PlannedColumnStatus;
  displayText: string;
} {
  if (plannedShifts && plannedShifts.length > 0) {
    return {
      status: 'PUBLISHED_WITH_SHIFTS',
      displayText: `${plannedShifts.length} ${plannedShifts.length === 1 ? 'turno' : 'turnos'}`
    };
  }
  if (!isWeekPublished) {
    return {
      status: 'UNPUBLISHED_WEEK',
      displayText: 'Horario no publicado'
    };
  }
  return {
    status: 'PUBLISHED_NO_SHIFTS',
    displayText: 'Sin turno planificado'
  };
}

export interface DayEmployeeComparisonItem {
  readonly employeeId: string;
  readonly employeeName: string;
  readonly employeeCode: string;
  readonly plannedShifts: PublishedShiftItemResponse[];
  readonly attendanceRecords: AttendanceRecordWithEmployee[];
  readonly isWeekPublished: boolean;
  readonly plannedStatus: PlannedColumnStatus;
  readonly plannedStatusText: string;
}

export interface DayComparisonGroup {
  readonly date: string; // YYYY-MM-DD local
  readonly dayLabel: string; // Formateado legible (ej: "Lunes, 2 de noviembre")
  readonly isWeekPublished: boolean;
  readonly items: DayEmployeeComparisonItem[];
}

export interface ComparisonSummary {
  readonly totalPlannedShifts: number;
  readonly totalAttendanceRecords: number;
  readonly openAttendanceCount: number;
  readonly closedAttendanceCount: number;
}

export interface AttendanceComparisonDataResult {
  readonly days: DayComparisonGroup[];
  readonly summary: ComparisonSummary;
}

/**
 * Calcula la lista de lunes (YYYY-MM-DD) correspondientes a las semanas de planificación
 * que cubren el rango de fechas [fromDate, toDate] en la zona horaria institucional.
 */
export function getCoveringMondays(
  fromDate: string,
  toDate: string,
  timeZone: string = 'UTC',
  maxWeeks: number = 16
): string[] {
  if (!fromDate || !toDate || fromDate > toDate) {
    return [];
  }

  const startMonday = getMonday(fromDate, timeZone);
  const endMonday = getMonday(toDate, timeZone);

  const mondays: string[] = [];
  let current = startMonday;
  let count = 0;

  while (current <= endMonday && count < maxWeeks) {
    mondays.push(current);
    current = addDays(current, 7);
    count++;
  }

  return mondays;
}

/**
 * Determina si un turno publicado cruza la medianoche en la zona horaria institucional.
 */
export function isShiftOvernight(
  startsAt: string,
  endsAt: string,
  timeZone: string
): boolean {
  if (!startsAt || !endsAt) return false;
  const startLocal = isoToLocalDateTimeParts(startsAt, timeZone);
  const endLocal = isoToLocalDateTimeParts(endsAt, timeZone);
  return startLocal.date !== endLocal.date;
}

/**
 * Agrupa los turnos publicados y registros reales de asistencia por día y colaborador,
 * manteniendo ambos flujos estrictamente separados sin forzar coincidencias heurísticas.
 */
export function groupComparisonByDay(params: {
  publishedShifts: PublishedShiftItemResponse[];
  attendanceRecords: AttendanceRecordWithEmployee[];
  fromDate: string;
  toDate: string;
  timeZone: string;
  selectedEmployeeId?: string;
  employees?: EmployeeResponse[];
  publishedWeekStarts?: Set<string> | string[];
}): AttendanceComparisonDataResult {
  const {
    publishedShifts,
    attendanceRecords,
    fromDate,
    toDate,
    timeZone,
    selectedEmployeeId,
    employees = [],
    publishedWeekStarts
  } = params;

  const publishedWeeksSet = publishedWeekStarts
    ? new Set(publishedWeekStarts)
    : null;

  // Mapa de nombres y códigos de empleados conocidos
  const employeeDetailsMap = new Map<string, { name: string; code: string }>();
  employees.forEach((emp) => {
    employeeDetailsMap.set(emp.id, {
      name: emp.displayName,
      code: emp.code
    });
  });

  // Indexar turnos publicados por [fechaInicioLocal][employeeId]
  const shiftsByDateAndEmp = new Map<string, Map<string, PublishedShiftItemResponse[]>>();
  let totalPlannedShifts = 0;

  publishedShifts.forEach((shift) => {
    if (selectedEmployeeId && shift.employeeId !== selectedEmployeeId) {
      return;
    }
    const localStart = isoToLocalDateTimeParts(shift.startsAt, timeZone);
    const dateKey = localStart.date;

    // Solo considerar si la fecha de inicio cae dentro del rango consultado
    if (dateKey < fromDate || dateKey > toDate) {
      return;
    }

    if (!shiftsByDateAndEmp.has(dateKey)) {
      shiftsByDateAndEmp.set(dateKey, new Map());
    }
    const empMap = shiftsByDateAndEmp.get(dateKey)!;
    if (!empMap.has(shift.employeeId)) {
      empMap.set(shift.employeeId, []);
    }
    empMap.get(shift.employeeId)!.push(shift);
    totalPlannedShifts++;

    if (!employeeDetailsMap.has(shift.employeeId)) {
      employeeDetailsMap.set(shift.employeeId, {
        name: shift.employeeNameSnapshot || 'Colaborador',
        code: ''
      });
    }
  });

  // Indexar registros de asistencia por [fechaEntradaLocal][employeeId]
  const attendanceByDateAndEmp = new Map<string, Map<string, AttendanceRecordWithEmployee[]>>();
  let totalAttendanceRecords = 0;
  let openAttendanceCount = 0;
  let closedAttendanceCount = 0;

  attendanceRecords.forEach((record) => {
    if (selectedEmployeeId && record.employeeId !== selectedEmployeeId) {
      return;
    }
    const localIn = isoToLocalDateTimeParts(record.clockInAt, timeZone);
    const dateKey = localIn.date;

    if (dateKey < fromDate || dateKey > toDate) {
      return;
    }

    if (!attendanceByDateAndEmp.has(dateKey)) {
      attendanceByDateAndEmp.set(dateKey, new Map());
    }
    const empMap = attendanceByDateAndEmp.get(dateKey)!;
    if (!empMap.has(record.employeeId)) {
      empMap.set(record.employeeId, []);
    }
    empMap.get(record.employeeId)!.push(record);
    totalAttendanceRecords++;

    if (record.status === 'ABIERTA') {
      openAttendanceCount++;
    } else {
      closedAttendanceCount++;
    }

    if (!employeeDetailsMap.has(record.employeeId)) {
      employeeDetailsMap.set(record.employeeId, {
        name: record.employeeDisplayName || 'Colaborador',
        code: record.employeeCode || ''
      });
    }
  });

  // Construir todos los días del intervalo solicitado
  const dayGroups: DayComparisonGroup[] = [];
  let currentDate = fromDate;

  while (currentDate <= toDate) {
    const monday = getMonday(currentDate, timeZone);
    const isWeekPublished = publishedWeeksSet ? publishedWeeksSet.has(monday) : true;

    const shiftEmpMap = shiftsByDateAndEmp.get(currentDate) || new Map();
    const attEmpMap = attendanceByDateAndEmp.get(currentDate) || new Map();

    // Conjunto de empleados con actividad (turno o marcación) en esta fecha
    const involvedEmployees = new Set<string>();

    if (selectedEmployeeId) {
      // Si se filtra por un empleado concreto, siempre incluirlo para ver días sin actividad
      involvedEmployees.add(selectedEmployeeId);
    } else {
      shiftEmpMap.forEach((_, empId) => involvedEmployees.add(empId));
      attEmpMap.forEach((_, empId) => involvedEmployees.add(empId));
    }

    const items: DayEmployeeComparisonItem[] = [];

    involvedEmployees.forEach((empId) => {
      const planned = shiftEmpMap.get(empId) || [];
      const recorded = attEmpMap.get(empId) || [];

      // Si no se filtra por empleado específico y no hay ni turno ni marcación para este emp, omitir
      if (!selectedEmployeeId && planned.length === 0 && recorded.length === 0) {
        return;
      }

      const empInfo = employeeDetailsMap.get(empId) || {
        name: 'Colaborador',
        code: ''
      };

      // Ordenar turnos planificados por hora de inicio
      const sortedPlanned = [...planned].sort((a, b) => a.startsAt.localeCompare(b.startsAt));
      // Ordenar jornadas registradas por hora de entrada
      const sortedRecorded = [...recorded].sort((a, b) => a.clockInAt.localeCompare(b.clockInAt));

      const plannedInfo = resolvePlannedColumnStatus(sortedPlanned, isWeekPublished);

      items.push({
        employeeId: empId,
        employeeName: empInfo.name,
        employeeCode: empInfo.code,
        plannedShifts: sortedPlanned,
        attendanceRecords: sortedRecorded,
        isWeekPublished,
        plannedStatus: plannedInfo.status,
        plannedStatusText: plannedInfo.displayText
      });
    });

    // Ordenar colaboradores alfabéticamente por nombre
    items.sort((a, b) => a.employeeName.localeCompare(b.employeeName));

    // Agregar todos los días del período para permitir navegación día a día incluso en fechas sin actividad
    dayGroups.push({
      date: currentDate,
      dayLabel: formatDateReadable(currentDate, timeZone),
      isWeekPublished,
      items
    });

    currentDate = addDays(currentDate, 1);
  }

  return {
    days: dayGroups,
    summary: {
      totalPlannedShifts,
      totalAttendanceRecords,
      openAttendanceCount,
      closedAttendanceCount
    }
  };
}
