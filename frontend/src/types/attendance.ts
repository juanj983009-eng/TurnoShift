/**
 * TurnoShift — Attendance Types
 * Tipos para el control de asistencia: entradas, salidas y consulta de registros.
 */

export type AttendanceRecordStatus = 'ABIERTA' | 'CERRADA';

export type AttendanceOverallStatus = 'ABIERTA' | 'SIN_JORNADA';

export interface AttendanceBreak {
  id: string;
  attendanceRecordId: string;
  employeeId: string;
  breakType: string;
  breakInAt: string; // ISO-8601 UTC string
  breakOutAt: string | null; // ISO-8601 UTC string | null
  isComputable: boolean;
  durationMinutes?: number;
  isCancelled?: boolean;
  isCorrected?: boolean;
  lockVersion?: number;
  createdAt?: string;
  updatedAt?: string;
}

export interface AttendanceRecord {
  id: string;
  employeeId: string;
  clockInAt: string; // ISO-8601 UTC string
  clockOutAt: string | null; // ISO-8601 UTC string | null
  status: AttendanceRecordStatus;
  createdAt: string;
  updatedAt: string;
  originalClockInAt?: string | null;
  originalClockOutAt?: string | null;
  isCorrected?: boolean;
  lockVersion?: number;
  breaks?: AttendanceBreak[];
}

export interface AttendanceStatusResponse {
  status: AttendanceOverallStatus;
  activeRecord: AttendanceRecord | null;
  lastRecord: AttendanceRecord | null;
  activeBreak?: AttendanceBreak | null;
}

export interface AttendanceRecordWithEmployee {
  id: string;
  employeeId: string;
  employeeCode: string | null;
  employeeDisplayName: string | null;
  clockInAt: string; // ISO-8601 UTC string
  clockOutAt: string | null; // ISO-8601 UTC string | null
  status: AttendanceRecordStatus;
  createdAt: string;
  updatedAt: string;
  originalClockInAt?: string | null;
  originalClockOutAt?: string | null;
  isCorrected?: boolean;
  lockVersion?: number;
  breaks?: AttendanceBreak[];
}

export interface AttendanceFilterParams {
  employeeId?: string;
  from?: string;
  to?: string;
  status?: AttendanceRecordStatus;
}

export interface ClockOutRequest {
  attendanceRecordId: string;
  expectedRecordLockVersion?: number;
  closeOpenBreak?: boolean;
  attendanceBreakId?: string;
  expectedBreakLockVersion?: number;
}

export interface BreakInRequest {
  attendanceRecordId: string;
  breakType: string;
}

export interface BreakOutRequest {
  attendanceRecordId: string;
  attendanceBreakId: string;
  expectedBreakLockVersion?: number;
}

export interface OpenBreakProblemDetail {
  type: string;
  title: string;
  status: number;
  detail: string;
  code: 'OPEN_BREAK_EXISTS';
  openBreakId?: string;
  openBreakType?: string;
  openBreakInAt?: string;
  openBreakLockVersion?: number;
}

export type AttendanceOperationStatusType = 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';

export interface AttendanceOperationStatusResponse {
  idempotencyKey: string;
  status: AttendanceOperationStatusType;
  outcome: 'SUCCEEDED' | 'REJECTED' | null;
  httpStatus: number | null;
  response: AttendanceRecord | null;
  completedAt: string | null;
  expiresAt: string | null;
}

export type AttendanceCorrectionTargetField =
  | 'ENTRADA'
  | 'SALIDA'
  | 'PAUSA_AGREGAR'
  | 'PAUSA_INICIO'
  | 'PAUSA_FIN'
  | 'PAUSA_ANULAR';

export type AttendanceCorrectionRequestStatus = 'PENDIENTE' | 'REVISADA' | 'RECHAZADA' | 'APLICADA';

export interface AttendanceCorrectionRequest {
  id: string;
  employeeId: string;
  employeeCode: string | null;
  employeeDisplayName: string | null;
  attendanceRecordId: string;
  recordClockInAt: string | null;
  recordClockOutAt: string | null;
  targetField: AttendanceCorrectionTargetField;
  proposedDateTime: string | null;
  reason: string;
  status: AttendanceCorrectionRequestStatus;
  reviewedByUserId: string | null;
  reviewerDisplayName: string | null;
  reviewedAt: string | null;
  reviewComment: string | null;
  createdAt: string;
  updatedAt: string;
  lockVersion: number;
  attendanceBreakId?: string | null;
  breakType?: string | null;
  originalBreakEnd?: string | null;
  proposedBreakEnd?: string | null;
}

export interface CreateAttendanceCorrectionRequestPayload {
  attendanceRecordId: string;
  targetField: AttendanceCorrectionTargetField;
  proposedDateTime?: string | null;
  reason: string;
  attendanceBreakId?: string | null;
  breakType?: string | null;
  proposedBreakEnd?: string | null;
}

export interface ReviewAttendanceCorrectionRequestPayload {
  comment?: string | null;
}

export interface AttendanceCorrectionFilterParams {
  status?: AttendanceCorrectionRequestStatus;
  employeeId?: string;
}

export interface AttendanceRecordCorrectionLog {
  id: string;
  attendanceRecordId: string;
  correctionRequestId: string;
  targetField: AttendanceCorrectionTargetField;
  previousValue: string | null;
  newValue: string;
  appliedByUserId: string;
  appliedByDisplayName?: string | null;
  appliedAt: string;
  reason: string;
  attendanceBreakId?: string | null;
  previousEndValue?: string | null;
  newEndValue?: string | null;
}

export interface ApplyAttendanceCorrectionPayload {
  targetField: AttendanceCorrectionTargetField;
  newInstant?: string | null;
  reason: string;
  expectedRecordLockVersion: number;
  expectedRequestLockVersion: number;
  attendanceBreakId?: string | null;
  expectedBreakLockVersion?: number | null;
  newBreakEnd?: string | null;
  breakType?: string | null;
}

export interface AttendanceCorrectionApplicationResponse {
  request: AttendanceCorrectionRequest;
  record: AttendanceRecord;
  log: AttendanceRecordCorrectionLog;
}

export interface AttendanceHoursRecordDetail {
  recordId: string;
  clockInAt: string;
  clockOutAt: string | null;
  status: AttendanceRecordStatus;
  isCorrected: boolean;
  effectiveDurationSeconds: number | null;
  effectiveDurationFormatted: string | null;
  crossesBoundary: boolean;
  grossDurationSeconds?: number | null;
  grossDurationFormatted?: string | null;
  computableBreakSeconds?: number | null;
  computableBreakFormatted?: string | null;
  nonComputableBreakSeconds?: number | null;
  nonComputableBreakFormatted?: string | null;
}

export interface AttendanceHoursEmployeeSummary {
  employeeId: string;
  employeeCode: string | null;
  employeeDisplayName: string;
  closedRecordsCount: number;
  openRecordsCount: number;
  correctedRecordsCount: number;
  totalDurationSeconds: number;
  totalDurationFormatted: string;
  records: AttendanceHoursRecordDetail[];
  grossDurationSeconds?: number;
  grossDurationFormatted?: string;
  computableBreakSeconds?: number;
  computableBreakFormatted?: string;
  nonComputableBreakSeconds?: number;
  nonComputableBreakFormatted?: string;
}

export interface AttendanceHoursGlobalSummary {
  totalEmployees: number;
  totalClosedRecords: number;
  totalOpenRecords: number;
  totalCorrectedRecords: number;
  totalDurationSeconds: number;
  totalDurationFormatted: string;
  totalGrossDurationSeconds?: number;
  totalGrossDurationFormatted?: string;
  totalComputableBreakSeconds?: number;
  totalComputableBreakFormatted?: string;
  totalNonComputableBreakSeconds?: number;
  totalNonComputableBreakFormatted?: string;
}

export interface AttendanceHoursReport {
  startDate: string;
  endDate: string;
  rangeStart: string;
  rangeEnd: string;
  timeZone: string;
  items: AttendanceHoursEmployeeSummary[];
  summary: AttendanceHoursGlobalSummary;
}

export interface AttendanceHoursReportFilterParams {
  startDate?: string;
  endDate?: string;
  employeeId?: string;
}
