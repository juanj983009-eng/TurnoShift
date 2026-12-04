/**
 * TurnoShift — Contratos TypeScript para Patrones y Ciclos Rotativos (Bloque 6)
 */

import type {
  PlannedBreakDto,
  ValidationBlockingErrorResponse,
  ValidationWarningResponse
} from './schedule';

export interface RotationPatternDayBreak {
  id?: string;
  breakType: string;
  startOffsetMinutes: number;
  durationMinutes: number;
  isComputable?: boolean;
  reducesCoverage?: boolean;
}

export interface RotationPatternDay {
  id?: string;
  dayIndex: number;
  isWorkDay: boolean;
  startTime?: string | null; // "HH:mm"
  endDayOffset: number; // 0 o 1 (noche)
  endTime?: string | null; // "HH:mm"
  durationMinutes?: number;
  positionId?: string | null;
  breaks: RotationPatternDayBreak[];
}

export interface RotationPatternResponse {
  id: string;
  organizationId: string;
  siteId?: string | null;
  siteName?: string | null;
  name: string;
  description?: string | null;
  cycleLengthDays: number;
  workDaysCount: number;
  restDaysCount: number;
  isActive: boolean;
  createdByUserId: string;
  createdAt: string;
  updatedAt: string;
  days: RotationPatternDay[];
}

export interface CreateRotationPatternRequest {
  siteId?: string | null;
  name: string;
  description?: string | null;
  cycleLengthDays: number;
  days: RotationPatternDay[];
}

export interface UpdateRotationPatternRequest {
  cycleLengthDays: number;
  name: string;
  description?: string | null;
  isActive?: boolean;
  days?: RotationPatternDay[];
}

export interface EmployeeRotationSubscriptionResponse {
  id: string;
  organizationId: string;
  siteId: string;
  siteName?: string | null;
  employeeId: string;
  employeeName?: string | null;
  employeeCode?: string | null;
  patternId: string;
  patternName: string;
  patternCycleLengthDays: number;
  anchorDate: string; // YYYY-MM-DD
  phaseOffsetDays: number;
  validFrom: string; // YYYY-MM-DD
  validUntil?: string | null; // YYYY-MM-DD
  customPositionId?: string | null;
  customPositionName?: string | null;
  active: boolean;
  createdByUserId: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateRotationSubscriptionRequest {
  siteId: string;
  employeeId: string;
  patternId: string;
  anchorDate: string; // YYYY-MM-DD
  phaseOffsetDays: number;
  validFrom: string; // YYYY-MM-DD
  validUntil?: string | null;
  customPositionId?: string | null;
}

export interface RotationProjectedShift {
  employeeId: string;
  positionId: string;
  startsAt: string;
  endsAt: string;
  durationMinutes: number;
  plannedBreaks: PlannedBreakDto[];
}

export interface RotationPreservedShift {
  id: string;
  assignmentId?: string | null;
  employeeId: string;
  positionId: string;
  startsAt: string;
  endsAt: string;
  durationMinutes: number;
  origin: string; // "MANUAL", "ROTATION", etc.
  plannedBreaks: PlannedBreakDto[];
}

export interface PreviewRotationProjectionRequest {
  draftId?: string | null;
  siteId?: string | null;
  weekStart?: string | null;
}

export interface PreviewRotationProjectionResponse {
  draftId: string;
  siteId: string;
  weekStart: string;
  draftLockVersion: number;
  previewFingerprintHex: string;
  preservedCount: number;
  projectedCount: number;
  proposedShifts: RotationProjectedShift[];
  preservedShifts: RotationPreservedShift[];
  warnings: ValidationWarningResponse[];
  blockingErrors: ValidationBlockingErrorResponse[];
  canApply: boolean;
}

export interface ApplyRotationProjectionRequest {
  draftId: string;
  siteId?: string | null;
  weekStart?: string | null;
  expectedDraftLockVersion: number;
  previewFingerprintHex: string;
}
