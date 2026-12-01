/**
 * TurnoShift — Attendance API Client
 * Cliente HTTP para marcaciones de entrada y salida y consultas de registros de asistencia.
 */

import { apiClient, downloadBlob } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  AttendanceRecord,
  AttendanceStatusResponse,
  AttendanceRecordWithEmployee,
  AttendanceFilterParams,
  AttendanceOperationStatusResponse,
  AttendanceCorrectionRequest,
  CreateAttendanceCorrectionRequestPayload,
  ReviewAttendanceCorrectionRequestPayload,
  AttendanceCorrectionFilterParams,
  ApplyAttendanceCorrectionPayload,
  AttendanceCorrectionApplicationResponse,
  AttendanceRecordCorrectionLog,
  AttendanceHoursReport,
  AttendanceHoursReportFilterParams,
  AttendanceBreak,
  BreakInRequest,
  BreakOutRequest,
  ClockOutRequest
} from '../types/attendance';

export const attendanceApi = {
  /**
   * Consulta el estado actual de asistencia del colaborador autenticado.
   * GET /api/v1/attendance/my/status
   */
  async getMyAttendanceStatus(): Promise<AttendanceStatusResponse> {
    return apiClient<AttendanceStatusResponse>('/attendance/my/status', {
      method: 'GET'
    });
  },

  /**
   * Registra la entrada (clock-in) oficial en UTC para el colaborador autenticado.
   * POST /api/v1/attendance/clock-in
   */
  async clockIn(idempotencyKey: string = generateIdempotencyKey()): Promise<AttendanceRecord> {
    return apiClient<AttendanceRecord>('/attendance/clock-in', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      }
    });
  },

  /**
   * Registra la salida (clock-out) oficial en UTC cerrando la jornada abierta especificada.
   * Admite cierre compuesto conjunto si se indica closeOpenBreak = true.
   * POST /api/v1/attendance/clock-out
   */
  async clockOut(
    requestOrId: string | ClockOutRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AttendanceRecord> {
    const body = typeof requestOrId === 'string' ? { attendanceRecordId: requestOrId } : requestOrId;
    return apiClient<AttendanceRecord>('/attendance/clock-out', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
        'Content-Type': 'application/json'
      },
      body
    });
  },

  /**
   * Registra el inicio de una pausa intrajornada (break-in) vinculada a una jornada abierta.
   * POST /api/v1/attendance/break-in
   */
  async breakIn(
    payload: BreakInRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AttendanceBreak> {
    return apiClient<AttendanceBreak>('/attendance/break-in', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
        'Content-Type': 'application/json'
      },
      body: payload
    });
  },

  /**
   * Registra la finalización de una pausa intrajornada activa (break-out).
   * POST /api/v1/attendance/break-out
   */
  async breakOut(
    payload: BreakOutRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AttendanceBreak> {
    return apiClient<AttendanceBreak>('/attendance/break-out', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
        'Content-Type': 'application/json'
      },
      body: payload
    });
  },

  /**
   * Consulta el estado técnico de una operación de asistencia en api_operations por su clave de idempotencia.
   * GET /api/v1/attendance/operations/{idempotencyKey}
   */
  async getAttendanceOperationStatus(idempotencyKey: string): Promise<AttendanceOperationStatusResponse> {
    return apiClient<AttendanceOperationStatusResponse>(`/attendance/operations/${idempotencyKey}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta los registros de jornada propios del colaborador autenticado.
   * GET /api/v1/attendance/my/records
   */
  async getMyAttendanceRecords(from?: string, to?: string): Promise<AttendanceRecord[]> {
    const params = new URLSearchParams();
    if (from) params.append('from', from);
    if (to) params.append('to', to);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<AttendanceRecord[]>(`/attendance/my/records${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta los registros de asistencia de los colaboradores de la organización (Supervisor / Administrador).
   * GET /api/v1/attendance/records
   */
  async getOrganizationAttendanceRecords(
    filters?: AttendanceFilterParams
  ): Promise<AttendanceRecordWithEmployee[]> {
    const params = new URLSearchParams();
    if (filters?.employeeId) params.append('employeeId', filters.employeeId);
    if (filters?.from) params.append('from', filters.from);
    if (filters?.to) params.append('to', filters.to);
    if (filters?.status) params.append('status', filters.status);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<AttendanceRecordWithEmployee[]>(`/attendance/records${query}`, {
      method: 'GET'
    });
  },

  /**
   * Exporta a Excel (.xlsx) los registros reales de asistencia de la organización (Supervisor / Administrador).
   * GET /api/v1/attendance/export
   */
  async exportOrganizationAttendance(
    filters?: AttendanceFilterParams
  ): Promise<void> {
    const params = new URLSearchParams();
    if (filters?.employeeId) params.append('employeeId', filters.employeeId);
    if (filters?.from) params.append('from', filters.from);
    if (filters?.to) params.append('to', filters.to);
    if (filters?.status) params.append('status', filters.status);
    const query = params.toString() ? `?${params.toString()}` : '';
    await downloadBlob(`/attendance/export${query}`, 'asistencia.xlsx');
  },

  /**
   * Crea una solicitud de corrección de asistencia sobre un registro propio.
   * POST /api/v1/attendance/correction-requests
   */
  async createCorrectionRequest(
    payload: CreateAttendanceCorrectionRequestPayload,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AttendanceCorrectionRequest> {
    return apiClient<AttendanceCorrectionRequest>('/attendance/correction-requests', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
        'Content-Type': 'application/json'
      },
      body: payload
    });
  },

  /**
   * Consulta las solicitudes de corrección de asistencia del colaborador autenticado.
   * GET /api/v1/attendance/my/correction-requests
   */
  async getMyCorrectionRequests(): Promise<AttendanceCorrectionRequest[]> {
    return apiClient<AttendanceCorrectionRequest[]>('/attendance/my/correction-requests', {
      method: 'GET'
    });
  },

  /**
   * Consulta las solicitudes de corrección de asistencia de la organización (Supervisor / Administrador).
   * GET /api/v1/attendance/correction-requests
   */
  async getOrganizationCorrectionRequests(
    filters?: AttendanceCorrectionFilterParams
  ): Promise<AttendanceCorrectionRequest[]> {
    const params = new URLSearchParams();
    if (filters?.status) params.append('status', filters.status);
    if (filters?.employeeId) params.append('employeeId', filters.employeeId);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<AttendanceCorrectionRequest[]>(`/attendance/correction-requests${query}`, {
      method: 'GET'
    });
  },

  /**
   * Marca una solicitud de corrección como revisada (Supervisor / Administrador).
   * POST /api/v1/attendance/correction-requests/{id}/review
   */
  async markCorrectionRequestReviewed(
    id: string,
    payload?: ReviewAttendanceCorrectionRequestPayload
  ): Promise<AttendanceCorrectionRequest> {
    return apiClient<AttendanceCorrectionRequest>(`/attendance/correction-requests/${id}/review`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json'
      },
      body: payload ?? {}
    });
  },

  /**
   * Marca una solicitud de corrección como rechazada (Supervisor / Administrador).
   * POST /api/v1/attendance/correction-requests/{id}/reject
   */
  async markCorrectionRequestRejected(
    id: string,
    payload?: ReviewAttendanceCorrectionRequestPayload
  ): Promise<AttendanceCorrectionRequest> {
    return apiClient<AttendanceCorrectionRequest>(`/attendance/correction-requests/${id}/reject`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json'
      },
      body: payload ?? {}
    });
  },

  /**
   * Aplica formalmente una corrección de asistencia sobre una jornada (Supervisor / Administrador).
   * POST /api/v1/attendance/correction-requests/{id}/apply
   */
  async applyCorrectionRequest(
    id: string,
    payload: ApplyAttendanceCorrectionPayload,
    idempotencyKey?: string
  ): Promise<AttendanceCorrectionApplicationResponse> {
    const key = idempotencyKey || generateIdempotencyKey();
    return apiClient<AttendanceCorrectionApplicationResponse>(`/attendance/correction-requests/${id}/apply`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': key
      },
      body: payload
    });
  },

  /**
   * Consulta una jornada individual autorizada por ID con sus pausas y versiones optimistas.
   * GET /api/v1/attendance/records/{id}
   */
  async getAttendanceRecordById(recordId: string): Promise<AttendanceRecord> {
    return apiClient<AttendanceRecord>(`/attendance/records/${recordId}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el historial inmutable de correcciones aplicadas a una jornada.
   * GET /api/v1/attendance/records/{id}/corrections
   */
  async getAttendanceRecordCorrections(recordId: string): Promise<AttendanceRecordCorrectionLog[]> {
    return apiClient<AttendanceRecordCorrectionLog[]>(`/attendance/records/${recordId}/corrections`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el reporte operativo de horas de asistencia por colaborador (Supervisor / Administrador).
   * GET /api/v1/attendance/reports/hours
   */
  async getAttendanceHoursReport(
    filters?: AttendanceHoursReportFilterParams
  ): Promise<AttendanceHoursReport> {
    const params = new URLSearchParams();
    if (filters?.startDate) params.append('startDate', filters.startDate);
    if (filters?.endDate) params.append('endDate', filters.endDate);
    if (filters?.employeeId) params.append('employeeId', filters.employeeId);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<AttendanceHoursReport>(`/attendance/reports/hours${query}`, {
      method: 'GET'
    });
  },

  /**
   * Exporta a Excel (.xlsx) el reporte operativo de horas de asistencia (Supervisor / Administrador).
   * GET /api/v1/attendance/reports/hours/export
   */
  async exportAttendanceHoursReport(
    filters?: AttendanceHoursReportFilterParams
  ): Promise<void> {
    const params = new URLSearchParams();
    if (filters?.startDate) params.append('startDate', filters.startDate);
    if (filters?.endDate) params.append('endDate', filters.endDate);
    if (filters?.employeeId) params.append('employeeId', filters.employeeId);
    const query = params.toString() ? `?${params.toString()}` : '';
    const filename = `reporte-horas-asistencia-${filters?.startDate || 'inicio'}-${filters?.endDate || 'fin'}.xlsx`;
    await downloadBlob(`/attendance/reports/hours/export${query}`, filename);
  }
};
