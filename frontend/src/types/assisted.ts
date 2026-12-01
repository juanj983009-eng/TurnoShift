/**
 * TurnoShift — Assisted Assignment Types (Bloque 7)
 * Contratos de datos de asignación asistida determinista, previsualización,
 * reporte por tramos y aplicación transaccional con idempotencia.
 */

import type {
  DraftAssignmentItemResponse,
  ValidationWarningResponse,
  ValidationBlockingErrorResponse,
  ScheduleDraftDetailResponse
} from './schedule';

export type DiscardReason =
  | 'EMPLOYEE_INACTIVE'
  | 'EMPLOYEE_SITE_UNAUTHORIZED'
  | 'POSITION_MISMATCH'
  | 'CERTIFICATION_MISSING'
  | 'CERTIFICATION_EXPIRED'
  | 'CERTIFICATION_NOT_YET_VALID'
  | 'EMPLOYEE_UNAVAILABLE'
  | 'VACATION_APPROVED'
  | 'SHIFT_OVERLAP'
  | 'MINIMUM_REST_VIOLATION'
  | 'CROSS_SITE_SCHEDULE_CONFLICT';

export type SegmentCoverageStatus =
  | 'TOTALMENTE_CUBIERTO'
  | 'PARCIALMENTE_CUBIERTO'
  | 'DEFICIT_TOTAL';

export interface AssignedEmployeeSlot {
  readonly employeeId: string;
  readonly displayName: string;
  readonly shiftStartsAt: string;
  readonly shiftEndsAt: string;
  readonly preferenceMatched: boolean;
}

export interface DiscardedCandidate {
  readonly employeeId: string;
  readonly displayName: string;
  readonly reason: DiscardReason;
  readonly detail: string;
}

export interface StaffingSegmentReport {
  readonly requirementId: string;
  readonly positionId: string;
  readonly positionName: string;
  readonly date: string;
  readonly startTime: string;
  readonly endTime: string;
  readonly requiredCount: number;
  readonly initiallyCoveredCount: number;
  readonly assignedCount: number;
  readonly finalCoveredCount: number;
  readonly remainingDeficit: number;
  readonly status: SegmentCoverageStatus;
  readonly assignedEmployees: AssignedEmployeeSlot[];
  readonly discardedCandidates: DiscardedCandidate[];
}

export interface AssistedAssignmentSummary {
  readonly totalRequirements: number;
  readonly totalRequiredSlots: number;
  readonly initiallyCoveredSlots: number;
  readonly assignedByEngineSlots: number;
  readonly finalCoveredSlots: number;
  readonly remainingDeficitSlots: number;
  readonly coveragePercentage: number;
}

export interface AssistedAssignmentReport {
  readonly draftId: string;
  readonly siteId: string;
  readonly weekStart: string;
  readonly executedAt: string;
  readonly summary: AssistedAssignmentSummary;
  readonly segments: StaffingSegmentReport[];
}

export interface PreviewAssistedAssignmentRequest {
  readonly draftId?: string;
  readonly siteId?: string;
  readonly weekStart?: string;
}

export interface PreviewAssistedAssignmentResponse {
  readonly draftId: string;
  readonly siteId: string;
  readonly weekStart: string;
  readonly draftLockVersion: number;
  readonly previewFingerprintHex: string;
  readonly preservedExistingCount: number;
  readonly newlyAssignedCount: number;
  readonly proposedAssignments: DraftAssignmentItemResponse[];
  readonly report: AssistedAssignmentReport;
  readonly warnings: ValidationWarningResponse[];
  readonly blockingErrors: ValidationBlockingErrorResponse[];
  readonly canApply: boolean;
}

export interface ApplyAssistedAssignmentRequest {
  readonly draftId: string;
  readonly siteId?: string;
  readonly weekStart?: string;
  readonly expectedDraftLockVersion: number;
  readonly previewFingerprintHex: string;
}

export type ApplyAssistedAssignmentResponse = ScheduleDraftDetailResponse;
