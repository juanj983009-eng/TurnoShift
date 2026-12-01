/**
 * TurnoShift — Types: Turnos Abiertos (Open Shifts)
 * Contratos de datos de ofertas de turnos sin asignar, postulaciones del colaborador
 * y adjudicación supervisada alineados con OpenAPI 3.1 y el backend de TurnoShift.
 */

import type { ValidationBlockingErrorResponse, ValidationWarningResponse } from './schedule';

export type OpenShiftStatus = 'DISPONIBLE' | 'ADJUDICADO' | 'CANCELADO';
export type OpenShiftClaimStatus = 'PENDIENTE' | 'APROBADA' | 'RECHAZADA' | 'CANCELADA' | 'DESESTIMADA';

export interface OpenShiftResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly scheduleId: string;
  readonly siteId: string;
  readonly siteName?: string;
  readonly positionId: string;
  readonly positionCode?: string;
  readonly positionName?: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly durationMinutes?: number;
  readonly status: OpenShiftStatus;
  readonly note?: string | null;
  readonly notes?: string | null;
  readonly createdByUserId?: string;
  readonly createdByUserName?: string;
  readonly lockVersion: number;
  readonly version?: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface OpenShiftClaimResponse {
  readonly id: string;
  readonly openShiftId: string;
  readonly employeeId: string;
  readonly status: OpenShiftClaimStatus;
  readonly cancellationReason?: string | null;
  readonly rejectionReason?: string | null;
  readonly scheduleId?: string;
  readonly siteId?: string;
  readonly siteName?: string;
  readonly positionId?: string;
  readonly positionName?: string;
  readonly startsAt?: string;
  readonly endsAt?: string;
  readonly shiftNote?: string | null;
  readonly shiftStatus?: OpenShiftStatus;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface CreateOpenShiftRequest {
  readonly scheduleId: string;
  readonly siteId: string;
  readonly positionId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly note?: string;
}

export interface CancelClaimRequest {
  readonly expectedVersion?: number;
  readonly reason?: string;
}

export interface RejectClaimRequest {
  readonly expectedVersion: number;
  readonly reason?: string;
}

export interface PreviewAdjudicationRequest {
  readonly expectedVersion?: number;
}

export interface AdjudicationPreviewResponse {
  readonly claimId: string;
  readonly openShiftId: string;
  readonly employeeId: string;
  readonly version: number;
  readonly policyVersionId: string;
  readonly canProceed: boolean;
  readonly blockers: ValidationBlockingErrorResponse[];
  readonly warnings: ValidationWarningResponse[];
  readonly validationFingerprint: string;
  readonly requirements: {
    readonly reasonRequired: boolean;
  };
}

export interface ApproveClaimRequest {
  readonly expectedVersion: number;
  readonly validationFingerprint: string;
  readonly reason?: string;
  readonly acknowledgedWarningFingerprints?: string[];
}

export interface AdjudicationResultResponse {
  readonly claimId: string;
  readonly openShiftId: string;
  readonly employeeId: string;
  readonly claimStatus: OpenShiftClaimStatus;
  readonly shiftStatus: OpenShiftStatus;
  readonly claimVersion: number;
  readonly shiftVersion: number;
  readonly changeSetId: string;
  readonly publicationId: string;
  readonly publicationNumber: number;
}
