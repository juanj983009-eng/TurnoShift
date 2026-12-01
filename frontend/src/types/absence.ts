/**
 * TurnoShift — Tipos y esquemas para Solicitudes de Ausencia
 */

export type AbsenceRequestStatus = 'PENDIENTE' | 'APROBADA' | 'RECHAZADA' | 'CANCELADA';

export type AbsenceReasonCode = 'VACACIONES' | 'PERMISO_PERSONAL' | 'MEDICO' | 'FORMACION' | 'OTRO';

export const ABSENCE_REASON_LABELS: Record<string, string> = {
  VACACIONES: 'Vacaciones',
  PERMISO_PERSONAL: 'Permiso personal',
  MEDICO: 'Médico',
  FORMACION: 'Formación',
  OTRO: 'Otro motivo'
};

export interface VacationBreakdownDto {
  readonly periodYear: number;
  readonly daysRequested: number;
}

export interface ConflictingShiftDto {
  readonly shiftId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly siteId?: string | null;
  readonly siteName?: string | null;
  readonly positionName?: string | null;
}

export interface PublishedAssignmentConflictProblem {
  readonly type: string;
  readonly title: string;
  readonly status: 409;
  readonly detail: string;
  readonly code: 'PUBLISHED_ASSIGNMENT_CONFLICT';
  readonly instance?: string;
  readonly requestId?: string;
  readonly conflictingShifts?: ConflictingShiftDto[];
  readonly hasExternalConflicts?: boolean;
}

export interface AbsenceRequestResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly employeeId: string;
  readonly employeeCode?: string | null;
  readonly employeeDisplayName?: string | null;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly reasonCode: AbsenceReasonCode | string;
  readonly explanation?: string | null;
  readonly status: AbsenceRequestStatus;
  readonly unavailabilityId?: string | null;
  readonly reviewedByUserId?: string | null;
  readonly reviewedAt?: string | null;
  readonly reviewComment?: string | null;
  readonly cancelledAt?: string | null;
  readonly createdByUserId: string;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly lockVersion: number;
  readonly vacationBreakdown?: VacationBreakdownDto[];
}

export interface CreateAbsenceRequestDto {
  readonly startsAt: string;
  readonly endsAt: string;
  readonly reasonCode: AbsenceReasonCode | string;
  readonly explanation?: string | null;
}

export interface ReviewAbsenceRequestDto {
  readonly comment?: string | null;
}
