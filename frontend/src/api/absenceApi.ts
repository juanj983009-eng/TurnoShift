/**
 * TurnoShift — Absence Requests API Client
 * Métodos para solicitud de ausencias por colaboradores, consulta personal y
 * supervisión/revisión (aprobación/rechazo) por administradores y supervisores.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  AbsenceRequestResponse,
  AbsenceRequestStatus,
  CreateAbsenceRequestDto,
  ReviewAbsenceRequestDto
} from '../types/absence';

export const absenceApi = {
  /**
   * Registra una nueva solicitud de ausencia para el colaborador autenticado.
   * POST /api/v1/me/absence-requests
   */
  async createMyAbsenceRequest(
    data: CreateAbsenceRequestDto,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AbsenceRequestResponse> {
    return apiClient<AbsenceRequestResponse>('/me/absence-requests', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Consulta las solicitudes de ausencia personales del colaborador autenticado.
   * GET /api/v1/me/absence-requests
   */
  async getMyAbsenceRequests(): Promise<AbsenceRequestResponse[]> {
    return apiClient<AbsenceRequestResponse[]>('/me/absence-requests', {
      method: 'GET'
    });
  },

  /**
   * Retira una solicitud de ausencia personal en estado PENDIENTE.
   * POST /api/v1/me/absence-requests/{id}/cancel
   */
  async cancelMyAbsenceRequest(
    id: string,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AbsenceRequestResponse> {
    return apiClient<AbsenceRequestResponse>(`/me/absence-requests/${encodeURIComponent(id)}/cancel`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      }
    });
  },

  /**
   * Consulta las solicitudes de ausencia de la organización (Supervisor / Administrador).
   * GET /api/v1/absence-requests
   */
  async getOrganizationAbsenceRequests(
    status?: AbsenceRequestStatus,
    employeeId?: string
  ): Promise<AbsenceRequestResponse[]> {
    const params = new URLSearchParams();
    if (status) params.append('status', status);
    if (employeeId) params.append('employeeId', employeeId);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<AbsenceRequestResponse[]>(`/absence-requests${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle de una solicitud de ausencia por ID.
   * GET /api/v1/absence-requests/{id}
   */
  async getAbsenceRequestById(id: string): Promise<AbsenceRequestResponse> {
    return apiClient<AbsenceRequestResponse>(`/absence-requests/${encodeURIComponent(id)}`, {
      method: 'GET'
    });
  },

  /**
   * Aprueba una solicitud de ausencia pendiente (Supervisor / Administrador).
   * POST /api/v1/absence-requests/{id}/approve
   */
  async approveAbsenceRequest(
    id: string,
    dto?: ReviewAbsenceRequestDto,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AbsenceRequestResponse> {
    return apiClient<AbsenceRequestResponse>(`/absence-requests/${encodeURIComponent(id)}/approve`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: dto
    });
  },

  /**
   * Rechaza una solicitud de ausencia pendiente (Supervisor / Administrador).
   * POST /api/v1/absence-requests/{id}/reject
   */
  async rejectAbsenceRequest(
    id: string,
    dto?: ReviewAbsenceRequestDto,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AbsenceRequestResponse> {
    return apiClient<AbsenceRequestResponse>(`/absence-requests/${encodeURIComponent(id)}/reject`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: dto
    });
  }
};
