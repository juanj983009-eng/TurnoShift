/**
 * TurnoShift — Schedule & Planning Types (I3.1-c)
 * Contratos de datos de planificación semanal, borradores, validación determinista,
 * publicación atómica y consulta personal alineados con OpenAPI 3.1.
 */

export type DraftStatus = 'BORRADOR' | 'PUBLICADO' | 'DESCARTADO';
export type MyScheduleStatus = 'UNPUBLISHED' | 'PUBLISHED' | 'PUBLISHED_EMPTY';

export interface ScheduleHeaderResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly siteId: string;
  readonly weekStart: string;
  readonly currentPublicationId: string | null;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface SchedulePublicationResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly scheduleId: string;
  readonly publicationNumber: number;
  readonly previousPublicationId: string | null;
  readonly policyVersionId: string;
  readonly timezoneId: string | null;
  readonly origin: string | null;
  readonly changeSetId: string | null;
  readonly publishedAt: string;
  readonly assignmentCount: number;
}

export interface PlannedBreakDto {
  readonly id?: string;
  readonly breakType: string;
  readonly breakStart: string;
  readonly breakEnd: string;
  readonly isComputable?: boolean;
  readonly reducesCoverage?: boolean;
}

export interface OrganizationBreakTypeResponse {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly isComputable: boolean;
  readonly reducesCoverageDefault: boolean;
  readonly isActive: boolean;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface CreateOrganizationBreakTypeRequest {
  readonly code: string;
  readonly name: string;
  readonly isComputable?: boolean;
  readonly reducesCoverageDefault?: boolean;
}

export interface UpdateOrganizationBreakTypeRequest {
  readonly name: string;
  readonly isComputable: boolean;
  readonly reducesCoverageDefault: boolean;
  readonly expectedLockVersion: number;
}

export interface ChangeOrganizationBreakTypeStatusRequest {
  readonly isActive: boolean;
  readonly expectedLockVersion: number;
}

export interface PublishedShiftItemResponse {
  readonly assignmentId: string;
  readonly assignmentRevisionId: string;
  readonly employeeId: string;
  readonly positionId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly employeeNameSnapshot: string;
  readonly positionNameSnapshot: string;
  readonly plannedBreaks?: PlannedBreakDto[];
}

export interface ScheduleDraftResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly scheduleId: string;
  readonly basePublicationId: string | null;
  readonly status: DraftStatus;
  readonly resultPublicationId: string | null;
  readonly changeReason: string | null;
  readonly createdByUserId: string;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly isOutdated: boolean;
  readonly assignmentCount: number;
}

export interface DraftAssignmentItemResponse {
  readonly id: string;
  readonly assignmentId: string;
  readonly baseRevisionId: string | null;
  readonly employeeId: string;
  readonly positionId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly plannedBreaks?: PlannedBreakDto[];
  readonly origin?: 'MANUAL' | 'ROTATION' | 'TEMPLATE' | 'COPIED' | 'ASSISTED' | string;
}

export interface ScheduleDraftDetailResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly scheduleId: string;
  readonly basePublicationId: string | null;
  readonly status: DraftStatus;
  readonly resultPublicationId: string | null;
  readonly changeReason: string | null;
  readonly createdByUserId: string;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly isOutdated: boolean;
  readonly assignments: DraftAssignmentItemResponse[];
}

export interface CurrentPolicySummaryResponse {
  readonly policyVersionId: string;
  readonly versionNumber: number;
  readonly minimumRestMinutes: number;
  readonly weeklyWarningMinutes: number;
}

export interface WeeklyScheduleStateResponse {
  readonly schedule: ScheduleHeaderResponse | null;
  readonly currentPublication: SchedulePublicationResponse | null;
  readonly publishedShifts: PublishedShiftItemResponse[];
  readonly activeDraft: ScheduleDraftResponse | null;
  readonly isDraftOutdated: boolean;
  readonly currentPolicy: CurrentPolicySummaryResponse;
}

export interface ValidationBlockingErrorResponse {
  readonly employeeId: string | null;
  readonly code: string;
  readonly message: string;
  readonly details?: Record<string, unknown>;
}

export interface ValidationWarningResponse {
  readonly employeeId: string;
  readonly employeeName: string;
  readonly code: string;
  readonly plannedMinutes: number;
  readonly thresholdMinutes: number;
  readonly excessMinutes: number;
  readonly warningFingerprint: string;
}

export interface EmployeeWeeklySummaryResponse {
  readonly employeeId: string;
  readonly employeeName: string;
  readonly plannedMinutes: number;
  readonly thresholdMinutes: number;
  readonly exceeded: boolean;
  readonly grossPlannedMinutes?: number;
  readonly nonComputableBreakMinutes?: number;
  readonly netPlannedMinutes?: number;
}

export interface ScheduleValidationResponse {
  readonly canPublish: boolean;
  readonly emptySchedule: boolean;
  readonly policyVersionId: string;
  readonly blockingErrors: ValidationBlockingErrorResponse[];
  readonly warnings: ValidationWarningResponse[];
  readonly employeeSummaries: EmployeeWeeklySummaryResponse[];
  readonly validationFingerprint: string;
}

export type PublicationPreviewResponse = ScheduleValidationResponse;

export interface MyPublishedShiftItemResponse {
  readonly assignmentId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly durationMinutes: number;
  readonly positionName: string;
  readonly currentPositionName?: string | null;
  readonly siteId?: string;
  readonly siteName?: string;
  readonly plannedBreaks?: PlannedBreakDto[];
}

export interface MyWeeklyScheduleResponse {
  readonly weekStart: string;
  readonly weekEnd: string;
  readonly siteName?: string;
  readonly timezoneId?: string;
  readonly scheduleStatus: MyScheduleStatus;
  readonly publicationNumber: number | null;
  readonly publishedAt: string | null;
  readonly totalPlannedMinutes: number;
  readonly shifts: MyPublishedShiftItemResponse[];
}

// ── Peticiones HTTP ─────────────────────────────────────────────────────────

export interface CreateScheduleDraftRequest {
  readonly siteId: string;
  readonly weekStart: string;
  readonly initializeFromCurrentPublication?: boolean;
  readonly copyFromPreviousWeek?: boolean;
  readonly expectedSourcePublicationId?: string;
  readonly templateId?: string;
}

// ── Plantillas de Planificación Semanal ──────────────────────────────────────

export interface PlanningTemplateShiftBreakResponse {
  readonly id: string;
  readonly breakType: string;
  readonly startOffsetMinutes: number;
  readonly durationMinutes: number;
  readonly isComputable: boolean;
  readonly reducesCoverage: boolean;
}

export interface PlanningTemplateHeaderResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly siteId: string;
  readonly name: string;
  readonly description: string | null;
  readonly sourcePublicationId: string | null;
  readonly shiftCount: number;
  readonly createdByUserId: string;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface PlanningTemplateShiftResponse {
  readonly id: string;
  readonly templateId: string;
  readonly startDayOffset: number;
  readonly startTime: string;
  readonly endDayOffset: number;
  readonly endTime: string;
  readonly durationMinutes: number;
  readonly employeeId: string;
  readonly employeeNameSnapshot: string;
  readonly positionId: string;
  readonly positionNameSnapshot: string;
  readonly breaks?: PlanningTemplateShiftBreakResponse[];
}

export interface PlanningTemplateDetailResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly siteId: string;
  readonly name: string;
  readonly description: string | null;
  readonly sourcePublicationId: string | null;
  readonly shiftCount: number;
  readonly createdByUserId: string;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly shifts: PlanningTemplateShiftResponse[];
}

export interface CreatePlanningTemplateRequest {
  readonly siteId: string;
  readonly name: string;
  readonly description?: string | null;
  readonly sourceWeekStart: string;
}

export interface AddDraftAssignmentRequest {
  readonly employeeId: string;
  readonly positionId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly expectedDraftLockVersion: number;
  readonly plannedBreaks?: PlannedBreakDto[];
}

export interface UpdateDraftAssignmentRequest {
  readonly employeeId: string;
  readonly positionId: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly expectedDraftLockVersion: number;
  readonly plannedBreaks?: PlannedBreakDto[];
}

export interface RemoveDraftAssignmentRequest {
  readonly expectedDraftLockVersion: number;
}

export interface DiscardDraftRequest {
  readonly expectedDraftLockVersion: number;
}

export interface PublishScheduleDraftRequest {
  readonly expectedDraftLockVersion: number;
  readonly validationFingerprint: string;
  readonly confirmEmptySchedule: boolean;
  readonly acknowledgedWarningFingerprints?: string[];
  readonly changeReason?: string | null;
}
