/**
 * TurnoShift — Coordinador de Carga Asíncrona para Planificación Mensual
 * Garantiza:
 * 1. Identificación secuencial única por solicitud para descartar respuestas desfasadas.
 * 2. Carga atómica de todas las semanas que cubren el mes seleccionado (incluidos borradores activos y catálogos).
 * 3. Determinación fiel del estado de cada semana (EMPTY, INITIAL_DRAFT, PUBLISHED, REVISION_DRAFT).
 * 4. Protección contra respuestas desfasadas (race condition).
 */

import type {
  WeeklyScheduleStateResponse,
  ScheduleDraftDetailResponse
} from '../types/schedule';
import type { EmployeeResponse } from '../types/employee';
import type { PositionResponse } from '../types/position';
import {
  getMonthWeeks,
  addDays,
  getISOWeekNumber
} from './dateUtils.ts';

export type ScheduleWorkflowState =
  | 'EMPTY'
  | 'INITIAL_DRAFT'
  | 'PUBLISHED'
  | 'REVISION_DRAFT';

export interface MonthWeekData {
  readonly weekStart: string;
  readonly weekEnd: string;
  readonly weekNumber: number;
  readonly scheduleState: WeeklyScheduleStateResponse;
  readonly draftDetail: ScheduleDraftDetailResponse | null;
  readonly workflowState: ScheduleWorkflowState;
}

export interface PlanningMonthDataResult {
  readonly yearMonth: string;
  readonly weeks: MonthWeekData[];
  readonly employees: EmployeeResponse[];
  readonly positions: PositionResponse[];
}

export interface PlanningMonthApiDependencies {
  getWeeklySchedule(weekStart: string): Promise<WeeklyScheduleStateResponse>;
  getScheduleDraft(draftId: string): Promise<ScheduleDraftDetailResponse>;
  getEmployees?(activeOnly: boolean): Promise<EmployeeResponse[]>;
  getPositions?(activeOnly: boolean): Promise<PositionResponse[]>;
}

/**
 * Carga de forma atómica y consistente todos los datos de las semanas que componen un mes.
 * Si la solicitud queda obsoleta por una navegación posterior, retorna null.
 */
export async function fetchPlanningMonthData(
  yearMonth: string,
  timeZone: string,
  requestId: number,
  isLatest: (id: number) => boolean,
  deps: PlanningMonthApiDependencies
): Promise<PlanningMonthDataResult | null> {
  const weekStarts = getMonthWeeks(yearMonth, timeZone);

  // 1. Cargar catálogos y todas las semanas del mes en paralelo
  const [employees, positions, ...weeklyStates] = await Promise.all([
    deps.getEmployees ? deps.getEmployees(true) : Promise.resolve([]),
    deps.getPositions ? deps.getPositions(true) : Promise.resolve([]),
    ...weekStarts.map((ws) => deps.getWeeklySchedule(ws))
  ]);

  if (!isLatest(requestId)) {
    return null;
  }

  // 2. Para semanas con borrador activo, consultar el detalle del borrador en paralelo
  const draftPromises = weeklyStates.map((ws) => {
    if (ws.activeDraft) {
      return deps.getScheduleDraft(ws.activeDraft.id);
    }
    return Promise.resolve(null);
  });

  const draftDetails = await Promise.all(draftPromises);

  if (!isLatest(requestId)) {
    return null;
  }

  // 3. Ensamblar los datos de cada semana con su estado fiel
  const weeks: MonthWeekData[] = weekStarts.map((weekStart, idx) => {
    const scheduleState = weeklyStates[idx];
    const draftDetail = draftDetails[idx];
    const weekEnd = addDays(weekStart, 6);
    const weekNumber = getISOWeekNumber(weekStart);

    let workflowState: ScheduleWorkflowState = 'EMPTY';
    const hasActiveDraft = draftDetail !== null && draftDetail.status === 'BORRADOR';

    if (hasActiveDraft) {
      if (draftDetail?.basePublicationId || scheduleState.currentPublication) {
        workflowState = 'REVISION_DRAFT';
      } else {
        workflowState = 'INITIAL_DRAFT';
      }
    } else if (scheduleState.currentPublication) {
      workflowState = 'PUBLISHED';
    }

    return {
      weekStart,
      weekEnd,
      weekNumber,
      scheduleState,
      draftDetail,
      workflowState
    };
  });

  return {
    yearMonth,
    weeks,
    employees,
    positions
  };
}
