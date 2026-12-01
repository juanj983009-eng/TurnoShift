/**
 * TurnoShift — Policy Types (HU-06 / I2.3)
 * Modelos de datos para políticas operativas, previsualizaciones y activaciones.
 * Conforme con los contratos reales OpenAPI 3.1.
 */

export interface PolicyResponse {
  readonly id: string;
  readonly versionNumber: number;
  readonly minimumRestMinutes: number;
  readonly weeklyWarningMinutes: number;
  readonly effectiveAt: string;
  readonly changeReason: string;
  readonly createdByUserId: string;
}

export interface CurrentPolicyResponse {
  readonly policy: PolicyResponse | null;
}

export interface PolicyHistoryResponse {
  readonly items: readonly PolicyResponse[];
}

export interface ProposedValuesDto {
  readonly minimumRestMinutes: number;
  readonly weeklyWarningMinutes: number;
}

export interface PolicyDeltaDto {
  readonly minimumRestMinutesDelta: number;
  readonly weeklyWarningMinutesDelta: number;
}

export interface PolicyRequirementsDto {
  readonly reasonRequired: boolean;
}

export interface PolicyPreviewRequest {
  readonly expectedCurrentPolicyVersionId: string | null;
  readonly minimumRestMinutes: number;
  readonly weeklyWarningMinutes: number;
}

export interface PolicyPreviewResponse {
  readonly currentPolicy: PolicyResponse | null;
  readonly proposedValues: ProposedValuesDto;
  readonly delta: PolicyDeltaDto | null;
  readonly canProceed: boolean;
  readonly blockers: readonly string[];
  readonly warnings: readonly string[];
  readonly validationFingerprint: string;
  readonly requirements: PolicyRequirementsDto;
}

export interface ActivatePolicyRequest {
  readonly expectedCurrentPolicyVersionId: string | null;
  readonly minimumRestMinutes: number;
  readonly weeklyWarningMinutes: number;
  readonly reason: string;
  readonly validationFingerprint: string;
}
