/**
 * TurnoShift — Swap Domain Types (I4 / MVP-07)
 * Tipos para el flujo supervisado de intercambios de turnos.
 */

export type SwapStatus =
  | 'PENDIENTE_COMPANERO'
  | 'PENDIENTE_SUPERVISOR'
  | 'APROBADA'
  | 'RECHAZADA'
  | 'CANCELADA'
  | 'VENCIDA'
  | 'INVALIDADA';

export type SwapAction =
  | 'CANCEL'
  | 'ACCEPT'
  | 'REJECT'
  | 'APPROVE_PREVIEW'
  | 'APPROVE';

export interface SwapShiftItem {
  assignmentId: string;
  revisionId: string;
  scheduleId: string;
  employeeId: string;
  employeeName: string;
  positionId: string;
  positionName: string;
  siteName?: string | null;
  startsAt: string;
  endsAt: string;
}

export interface SwapEvent {
  id: string;
  sequenceNumber: number;
  previousStatus: SwapStatus | null;
  newStatus: SwapStatus;
  actorType: 'USER' | 'SYSTEM';
  actorUserId: string | null;
  systemActorCode: string | null;
  reasonCode: string | null;
  reasonNote: string | null;
  occurredAt: string;
}

export interface SwapCandidateResponse {
  assignmentId: string;
  revisionId: string;
  scheduleId: string;
  publicationId: string;
  employeeId: string;
  employeeName: string;
  positionId: string;
  positionName: string;
  startsAt: string;
  endsAt: string;
}

export interface SwapResponse {
  id: string;
  status: SwapStatus;
  lockVersion: number;
  expiresAt: string;
  isReplayed: boolean;
  availableActions: SwapAction[];
}

export interface SwapDetailResponse {
  id: string;
  status: SwapStatus;
  version: number;
  expiresAt: string;
  resolvedAt: string | null;
  resolutionCode: string | null;
  resolutionNote: string | null;
  requesterUserId: string;
  requesterName: string;
  recipientUserId: string;
  recipientName: string;
  sourceShift: SwapShiftItem | null;
  targetShift: SwapShiftItem | null;
  availableActions: SwapAction[];
  events: SwapEvent[];
}

export interface CreateSwapRequest {
  sourceAssignmentId: string;
  sourceRevisionId?: string;
  targetAssignmentId: string;
  targetRevisionId?: string;
}

export interface SwapTransitionRequest {
  expectedVersion: number;
  reason?: string;
}

export interface PreviewSwapApprovalRequest {
  expectedVersion: number;
}

export interface ApproveSwapRequest {
  expectedVersion: number;
  validationFingerprint: string;
  reason?: string;
  acknowledgedWarningFingerprints?: string[];
}

export interface SwapApprovalPreviewResponse {
  swapId: string;
  version: number;
  policyVersionId: string;
  canProceed: boolean;
  blockers: Array<{
    code: string;
    message: string;
    employeeId: string | null;
    details?: Record<string, unknown>;
  }>;
  warnings: Array<{
    code: string;
    employeeId: string;
    employeeName: string;
    plannedMinutes: number;
    thresholdMinutes: number;
    excessMinutes: number;
    warningFingerprint: string;
  }>;
  validationFingerprint: string;
  requirements: {
    reasonRequired: boolean;
  };
}

export interface SwapApprovalResponse {
  id: string;
  status: SwapStatus;
  version: number;
  scheduleChanged: boolean;
  changeSetId: string;
  publications: Array<{
    id: string;
    scheduleId: string;
    publicationNumber: number;
  }>;
}
