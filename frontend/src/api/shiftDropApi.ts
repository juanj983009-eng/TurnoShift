/**
 * TurnoShift — Shift Drop API Client (Bloque 5 / V41)
 * Métodos para solicitud de cesión unilateral, bolsa de cobertura,
 * postulación de colaboradores y resolución de cobertura supervisada.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  ShiftDropResponse,
  ShiftDropClaimResponse,
  ShiftDropDetailResponse,
  ShiftDropApprovalPreviewResponse,
  ShiftDropApprovalResponse,
  CreateShiftDropRequest,
  ApplyShiftDropClaimRequest,
  WithdrawShiftDropRequest,
  RejectShiftDropRequest,
  RejectShiftDropClaimRequest,
  PreviewShiftDropApprovalRequest,
  ApproveShiftDropClaimRequest,
  ShiftDropStatus
} from '../types/shiftDrop';

export const shiftDropApi = {
  /**
   * Solicita la cesión unilateral de un turno publicado futuro.
   * POST /api/v1/shift-drops
   */
  async createShiftDrop(
    request: CreateShiftDropRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropResponse> {
    return apiClient<ShiftDropResponse>('/shift-drops', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Consulta los turnos disponibles en la bolsa de cobertura corporativa.
   * GET /api/v1/shift-drops/coverage-pool
   */
  async getCoveragePool(
    siteId?: string,
    startDate?: string,
    endDate?: string
  ): Promise<ShiftDropResponse[]> {
    const params = new URLSearchParams();
    if (siteId) params.append('siteId', siteId);
    if (startDate) params.append('startDate', startDate);
    if (endDate) params.append('endDate', endDate);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<ShiftDropResponse[]>(`/shift-drops/coverage-pool${query}`, {
      method: 'GET'
    });
  },

  /**
   * Postula al colaborador autenticado para cubrir un turno en cesión.
   * POST /api/v1/shift-drops/{dropId}/claims
   */
  async applyToShiftDrop(
    dropId: string,
    request: ApplyShiftDropClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropClaimResponse> {
    return apiClient<ShiftDropClaimResponse>(`/shift-drops/${encodeURIComponent(dropId)}/claims`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Cancela voluntariamente la postulación del colaborador autenticado.
   * POST /api/v1/shift-drops/{dropId}/claims/{claimId}/cancel
   */
  async cancelClaim(
    dropId: string,
    claimId: string,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropClaimResponse> {
    return apiClient<ShiftDropClaimResponse>(
      `/shift-drops/${encodeURIComponent(dropId)}/claims/${encodeURIComponent(claimId)}/cancel`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        }
      }
    );
  },

  /**
   * Retira la solicitud de cesión por decisión del titular original.
   * POST /api/v1/shift-drops/{dropId}/withdraw
   */
  async withdrawShiftDrop(
    dropId: string,
    request?: WithdrawShiftDropRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropResponse> {
    return apiClient<ShiftDropResponse>(`/shift-drops/${encodeURIComponent(dropId)}/withdraw`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request ?? {}
    });
  },

  /**
   * Consulta las solicitudes de cesión solicitadas por el titular autenticado.
   * GET /api/v1/shift-drops/my-drops
   */
  async getMyDrops(): Promise<ShiftDropResponse[]> {
    return apiClient<ShiftDropResponse[]>('/shift-drops/my-drops', {
      method: 'GET'
    });
  },

  /**
   * Consulta las postulaciones realizadas por el colaborador autenticado.
   * GET /api/v1/shift-drops/my-claims
   */
  async getMyClaims(): Promise<ShiftDropClaimResponse[]> {
    return apiClient<ShiftDropClaimResponse[]>('/shift-drops/my-claims', {
      method: 'GET'
    });
  },

  /**
   * Consulta las solicitudes de cesión para el supervisor/administrador.
   * GET /api/v1/shift-drops/supervisor?siteId=...&status=...
   */
  async getSupervisorShiftDrops(
    siteId?: string,
    status?: ShiftDropStatus
  ): Promise<ShiftDropResponse[]> {
    const params = new URLSearchParams();
    if (siteId) params.append('siteId', siteId);
    if (status) params.append('status', status);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<ShiftDropResponse[]>(`/shift-drops/supervisor${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta paginada de solicitudes de cesión para el supervisor/administrador.
   * GET /api/v1/shift-drops/supervisor?siteId=...&status=...&page=...&size=...
   */
  async getSupervisorShiftDropsPage(
    siteId?: string,
    status?: ShiftDropStatus,
    page: number = 0,
    size: number = 12
  ): Promise<{
    items: ShiftDropResponse[];
    page: number;
    size: number;
    totalItems: number;
    totalPages: number;
    counts: Record<string, number>;
  }> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (siteId) params.set('siteId', siteId);
    if (status) params.set('status', status);
    return apiClient(`/shift-drops/supervisor?${params.toString()}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle completo de una cesión y sus postulantes.
   * GET /api/v1/shift-drops/{dropId}
   */
  async getShiftDropDetail(dropId: string): Promise<ShiftDropDetailResponse> {
    return apiClient<ShiftDropDetailResponse>(`/shift-drops/${encodeURIComponent(dropId)}`, {
      method: 'GET'
    });
  },

  /**
   * Previsualiza de forma determinista la adjudicación de una cesión a un candidato.
   * POST /api/v1/shift-drops/{dropId}/preview-approval
   */
  async previewApproval(
    dropId: string,
    request: PreviewShiftDropApprovalRequest
  ): Promise<ShiftDropApprovalPreviewResponse> {
    return apiClient<ShiftDropApprovalPreviewResponse>(
      `/shift-drops/${encodeURIComponent(dropId)}/preview-approval`,
      {
        method: 'POST',
        body: request
      }
    );
  },

  /**
   * Aprueba definitivamente la cesión de turno al candidato seleccionado.
   * POST /api/v1/shift-drops/{dropId}/approve
   */
  async approveClaim(
    dropId: string,
    request: ApproveShiftDropClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropApprovalResponse> {
    return apiClient<ShiftDropApprovalResponse>(
      `/shift-drops/${encodeURIComponent(dropId)}/approve`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Rechaza una solicitud de cesión (Supervisor/Admin).
   * POST /api/v1/shift-drops/{dropId}/reject
   */
  async rejectShiftDrop(
    dropId: string,
    request?: RejectShiftDropRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropResponse> {
    return apiClient<ShiftDropResponse>(`/shift-drops/${encodeURIComponent(dropId)}/reject`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request ?? {}
    });
  },

  /**
   * Rechaza una postulación individual a una cesión (Supervisor/Admin).
   * POST /api/v1/shift-drops/{dropId}/claims/{claimId}/reject
   */
  async rejectClaim(
    dropId: string,
    claimId: string,
    request?: RejectShiftDropClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ShiftDropClaimResponse> {
    return apiClient<ShiftDropClaimResponse>(
      `/shift-drops/${encodeURIComponent(dropId)}/claims/${encodeURIComponent(claimId)}/reject`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request ?? {}
      }
    );
  }
};
