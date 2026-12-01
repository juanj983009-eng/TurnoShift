/**
 * TurnoShift — Shift Drop Domain Types (Bloque 5 / V41)
 * Tipos para la Cesión Unilateral de Turnos, Bolsa de Cobertura y Aprobación Determinista.
 */

import type { ValidationBlockingErrorResponse, ValidationWarningResponse } from './schedule';

export type ShiftDropStatus =
  | 'DISPONIBLE_EN_BOLSA'
  | 'APROBADA'
  | 'RECHAZADA'
  | 'RETIRADA'
  | 'VENCIDA';

export type ShiftDropClaimStatus =
  | 'PENDIENTE'
  | 'APROBADA'
  | 'RECHAZADA'
  | 'DESCARTADA'
  | 'CANCELADA';

export interface ShiftDropResponse {
  readonly id: string;
  readonly scheduleId: string;
  readonly siteId: string;
  readonly assignmentId: string;
  readonly titularEmployeeId: string;
  readonly titularEmployeeName?: string;
  readonly positionId: string;
  readonly positionName?: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly plannedBreaksCount: number;
  readonly status: ShiftDropStatus;
  readonly reasonNote?: string | null;
  readonly expiresAt: string;
  readonly claimsCount: number;
  readonly lockVersion: number;
  readonly createdAt: string;
}

export interface ShiftDropClaimResponse {
  readonly id: string;
  readonly shiftDropId: string;
  readonly candidateEmployeeId: string;
  readonly candidateEmployeeName?: string;
  readonly status: ShiftDropClaimStatus;
  readonly candidateNote?: string | null;
  readonly rejectionReason?: string | null;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface ShiftDropEventResponse {
  readonly id: string;
  readonly sequenceNumber: number;
  readonly previousStatus?: ShiftDropStatus | null;
  readonly newStatus: ShiftDropStatus;
  readonly actorType: string;
  readonly actorUserId?: string | null;
  readonly reasonCode?: string | null;
  readonly reasonNote?: string | null;
  readonly occurredAt: string;
}

export interface ShiftDropDetailResponse {
  readonly drop: ShiftDropResponse;
  readonly claims: ShiftDropClaimResponse[];
  readonly events: ShiftDropEventResponse[];
}

export interface ShiftDropApprovalPreviewResponse {
  readonly shiftDropId: string;
  readonly candidateEmployeeId: string;
  readonly candidateName: string;
  readonly isValid: boolean;
  readonly validationFingerprint: string;
  readonly blockingErrors: ValidationBlockingErrorResponse[];
  readonly warnings: ValidationWarningResponse[];
}

export interface ShiftDropApprovalResponse {
  readonly shiftDropId: string;
  readonly status: ShiftDropStatus;
  readonly publicationId: string;
  readonly publicationNumber: number;
  readonly newAssignmentRevisionId: string;
  readonly reassignedEmployeeId: string;
  readonly reassignedEmployeeName: string;
  readonly preservedBreaksCount: number;
  readonly resolvedAt: string;
}

export interface CreateShiftDropRequest {
  readonly assignmentId: string;
  readonly reasonNote?: string;
}

export interface ApplyShiftDropClaimRequest {
  readonly candidateNote?: string;
}

export interface WithdrawShiftDropRequest {
  readonly expectedVersion?: number;
  readonly reason?: string;
}

export interface RejectShiftDropRequest {
  readonly expectedVersion?: number;
  readonly reason?: string;
}

export interface RejectShiftDropClaimRequest {
  readonly expectedVersion?: number;
  readonly reason?: string;
}

export interface PreviewShiftDropApprovalRequest {
  readonly claimId: string;
}

export interface ApproveShiftDropClaimRequest {
  readonly claimId: string;
  readonly expectedDropVersion: number;
  readonly expectedClaimVersion: number;
  readonly validationFingerprint: string;
  readonly acknowledgedWarningFingerprints: string[];
  readonly reason?: string;
}
