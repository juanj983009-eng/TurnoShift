/**
 * TurnoShift — Cobertura Operativa de Personal Types
 * Modelos de datos para requisitos de dotación y reporte de cobertura por intervalos.
 */

export type CoverageSource = 'PUBLISHED' | 'DRAFT';
export type CoverageStatus = 'CUBIERTO' | 'DEFICIT';
export type OperationalCoverageStatus = 'CONFIGURADA' | 'NO_CONFIGURADA';

export interface CreateStaffingRequirementRequest {
  siteId: string;
  weekStart: string;
  requirementDate: string;
  positionId: string;
  startTime: string; // HH:mm
  endTime: string;   // HH:mm
  minEmployees: number;
}

export interface UpdateStaffingRequirementRequest {
  requirementDate: string;
  positionId: string;
  startTime: string;
  endTime: string;
  minEmployees: number;
  expectedLockVersion: number;
}

export interface StaffingRequirementResponse {
  id: string;
  organizationId: string;
  siteId: string;
  weekStart: string;
  requirementDate: string;
  positionId: string;
  positionName: string;
  positionCode: string;
  startTime: string;
  endTime: string;
  minEmployees: number;
  lockVersion: number;
  createdByUserId: string;
  createdAt: string;
  updatedAt: string;
}

export interface CoverageSegmentResponse {
  startsAt: string;
  endsAt: string;
  localStartTime: string;
  localEndTime: string;
  durationMinutes: number;
  requiredCount: number;
  plannedCount: number;
  deficit: number;
  status: CoverageStatus;
  employeeNames: string[];
}

export interface RequirementCoverageResponse {
  requirement: StaffingRequirementResponse;
  status: CoverageStatus;
  fullyCovered: boolean;
  requiredSeconds: number;
  coveredSeconds: number;
  deficitSeconds: number;
  coveragePercentage: number | null;
  segments: CoverageSegmentResponse[];
}

export interface OperationalCoverageSummaryResponse {
  requirementsCount: number;
  fullyCoveredCount: number;
  deficitCount: number;
  totalRequiredSeconds: number;
  totalCoveredSeconds: number;
  totalDeficitSeconds: number;
  coveragePercentage: number | null;
}

export interface OperationalCoverageReportResponse {
  source: CoverageSource;
  sourceIdentifier: string | null;
  sourceDescription: string;
  organizationId: string;
  siteId: string;
  weekStart: string;
  timeZone: string;
  status: OperationalCoverageStatus;
  statusMessage: string;
  summary: OperationalCoverageSummaryResponse;
  items: RequirementCoverageResponse[];
}
