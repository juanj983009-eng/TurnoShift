/**
 * TurnoShift — Tipos y esquemas para Bolsas de Vacaciones y Libro Mayor (Bloque 4)
 */

export interface VacationBalanceResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly employeeId: string;
  readonly periodYear: number;
  readonly totalDaysAllocated: number;
  readonly daysUsed: number;
  readonly daysPendingApproval: number;
  readonly availableDays: number;
  readonly notes?: string | null;
  readonly lockVersion: number;
  readonly updatedAt: string;
}

export type VacationMutationAction = 'ASSIGN' | 'ADJUST';

export interface ManageVacationBalanceRequest {
  readonly action?: VacationMutationAction;
  readonly periodYear: number;
  readonly totalDays: number;
  readonly reason?: string | null;
  readonly notes?: string | null;
}

export type VacationTransactionType =
  | 'ASIGNACION_INICIAL'
  | 'AJUSTE_ADMINISTRATIVO'
  | 'RESERVA_SOLICITUD'
  | 'LIBERACION_RECHAZO'
  | 'LIBERACION_CANCELACION'
  | 'CONSUMO_APROBACION'
  | 'REVERSION_CONSUMO';

export interface VacationTransactionResponse {
  readonly id: string;
  readonly vacationBalanceId: string;
  readonly employeeId: string;
  readonly periodYear: number;
  readonly absenceRequestId?: string | null;
  readonly transactionType: VacationTransactionType | string;
  readonly amount: number;
  readonly balanceAfterAllocated: number;
  readonly balanceAfterUsed: number;
  readonly balanceAfterPending: number;
  readonly balanceAfterAvailable: number;
  readonly notes?: string | null;
  readonly createdByUserId: string;
  readonly createdAt: string;
}
