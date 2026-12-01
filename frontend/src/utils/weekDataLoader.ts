/**
 * TurnoShift — Coordinador de Carga Asíncrona de Semanas (Planificación y Mi Horario)
 * Garantiza:
 * 1. Identificación única y secuencial por solicitud para descartar respuestas desfasadas (A -> B -> A).
 * 2. Carga atómica de planificación (weeklyState + draftDetail + catálogos) sin combinar estados
 *    ni permitir que el fallo de la segunda consulta deje un borrador desfasado asociado a otra semana.
 * 3. Protección de concurrencia y limpieza de estados mientras se carga o ante fallos.
 */

import type {
  WeeklyScheduleStateResponse,
  ScheduleDraftDetailResponse,
  MyWeeklyScheduleResponse
} from '../types/schedule';
import type { EmployeeResponse } from '../types/employee';
import type { PositionResponse } from '../types/position';

export interface AsyncRequestTracker {
  nextRequestId(): number;
  isLatest(requestId: number): boolean;
  cancelAll(): void;
  getCurrentId(): number;
}

export function createAsyncRequestTracker(): AsyncRequestTracker {
  let currentId = 0;
  return {
    nextRequestId: () => ++currentId,
    isLatest: (requestId: number) => requestId === currentId,
    cancelAll: () => {
      currentId++;
    },
    getCurrentId: () => currentId
  };
}

export interface PlanningWeekDataResult {
  readonly scheduleState: WeeklyScheduleStateResponse;
  readonly draftDetail: ScheduleDraftDetailResponse | null;
  readonly employees: EmployeeResponse[];
  readonly positions: PositionResponse[];
}

export interface PlanningApiDependencies {
  getWeeklySchedule(weekStart: string): Promise<WeeklyScheduleStateResponse>;
  getScheduleDraft(draftId: string): Promise<ScheduleDraftDetailResponse>;
  getEmployees?(activeOnly: boolean): Promise<EmployeeResponse[]>;
  getPositions?(activeOnly: boolean): Promise<PositionResponse[]>;
}

/**
 * Carga de forma atómica y consistente todos los datos de planificación de una semana.
 * Si se detecta una solicitud más reciente en cualquier paso, retorna null para descartar la respuesta.
 * Si falla la consulta del detalle del borrador (segunda consulta), la promesa falla completamente
 * evitando combinar el estado de la semana con un borrador anterior o dejar datos inconsistentes.
 */
export async function fetchPlanningWeekData(
  weekStart: string,
  requestId: number,
  isLatest: (id: number) => boolean,
  deps: PlanningApiDependencies
): Promise<PlanningWeekDataResult | null> {
  // 1. Cargar estado de la semana y catálogos en paralelo
  const [weeklyState, employees, positions] = await Promise.all([
    deps.getWeeklySchedule(weekStart),
    deps.getEmployees ? deps.getEmployees(true) : Promise.resolve([]),
    deps.getPositions ? deps.getPositions(true) : Promise.resolve([])
  ]);

  if (!isLatest(requestId)) {
    return null;
  }

  // 2. Si existe un borrador activo en la semana, cargar su detalle con asignaciones
  let draftDetail: ScheduleDraftDetailResponse | null = null;
  if (weeklyState.activeDraft) {
    draftDetail = await deps.getScheduleDraft(weeklyState.activeDraft.id);
    if (!isLatest(requestId)) {
      return null;
    }
  }

  return {
    scheduleState: weeklyState,
    draftDetail,
    employees,
    positions
  };
}

export interface MyScheduleApiDependencies {
  getMyWeeklySchedule(weekStart: string): Promise<MyWeeklyScheduleResponse>;
}

/**
 * Carga el horario personal de la semana para el colaborador autenticado.
 * Si la solicitud quedó obsoleta (ej. A -> B -> A), retorna null para descartar la respuesta.
 */
export async function fetchMyScheduleWeekData(
  weekStart: string,
  requestId: number,
  isLatest: (id: number) => boolean,
  deps: MyScheduleApiDependencies
): Promise<MyWeeklyScheduleResponse | null> {
  const data = await deps.getMyWeeklySchedule(weekStart);
  if (!isLatest(requestId)) {
    return null;
  }
  return data;
}
