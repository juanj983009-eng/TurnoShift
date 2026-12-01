/**
 * TurnoShift — Open Shifts API Client
 * Métodos para oferta de turnos sin asignar, postulación del colaborador,
 * previsualización determinista y adjudicación supervisada.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  OpenShiftResponse,
  OpenShiftClaimResponse,
  CreateOpenShiftRequest,
  CancelClaimRequest,
  RejectClaimRequest,
  PreviewAdjudicationRequest,
  AdjudicationPreviewResponse,
  ApproveClaimRequest,
  AdjudicationResultResponse,
  OpenShiftStatus
} from '../types/openShift';

export const openShiftApi = {
  /**
   * Consulta las ofertas de turnos abiertos.
   * Para SUPERVISOR/ADMIN: todas las ofertas de la organización (filtrables por scheduleId o status).
   * Para COLABORADOR: ofertas disponibles, futuras y afines a su puesto principal activo.
   * GET /api/v1/open-shifts
   */
  async getOpenShifts(scheduleId?: string, status?: OpenShiftStatus): Promise<OpenShiftResponse[]> {
    const params = new URLSearchParams();
    if (scheduleId) params.append('scheduleId', scheduleId);
    if (status) params.append('status', status);
    const query = params.toString() ? `?${params.toString()}` : '';
    return apiClient<OpenShiftResponse[]>(`/open-shifts${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle de una oferta de turno abierto por su ID.
   * GET /api/v1/open-shifts/{id}
   */
  async getOpenShiftById(id: string): Promise<OpenShiftResponse> {
    return apiClient<OpenShiftResponse>(`/open-shifts/${encodeURIComponent(id)}`, {
      method: 'GET'
    });
  },

  /**
   * Publica una nueva oferta de turno abierto sobre una semana con publicación vigente.
   * POST /api/v1/open-shifts
   * Requiere rol ADMINISTRADOR o SUPERVISOR e Idempotency-Key.
   */
  async createOpenShift(
    request: CreateOpenShiftRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<OpenShiftResponse> {
    return apiClient<OpenShiftResponse>('/open-shifts', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Postula al colaborador autenticado a una oferta de turno abierto.
   * POST /api/v1/open-shifts/{id}/claims
   * Requiere rol COLABORADOR e Idempotency-Key.
   */
  async applyToOpenShift(
    openShiftId: string,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<OpenShiftClaimResponse> {
    return apiClient<OpenShiftClaimResponse>(`/open-shifts/${encodeURIComponent(openShiftId)}/claims`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      }
    });
  },

  /**
   * Consulta el historial y estado de postulaciones del colaborador autenticado.
   * GET /api/v1/open-shifts/my-claims
   * Requiere rol COLABORADOR.
   */
  async getMyClaims(): Promise<OpenShiftClaimResponse[]> {
    return apiClient<OpenShiftClaimResponse[]>('/open-shifts/my-claims', {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle de una postulación por su ID.
   * GET /api/v1/open-shifts/claims/{claimId}
   */
  async getClaimById(claimId: string): Promise<OpenShiftClaimResponse> {
    return apiClient<OpenShiftClaimResponse>(`/open-shifts/claims/${encodeURIComponent(claimId)}`, {
      method: 'GET'
    });
  },

  /**
   * Retira una postulación pendiente del colaborador.
   * POST /api/v1/open-shifts/claims/{claimId}/cancel
   * Requiere rol COLABORADOR e Idempotency-Key.
   */
  async cancelClaim(
    claimId: string,
    request?: CancelClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<OpenShiftClaimResponse> {
    return apiClient<OpenShiftClaimResponse>(`/open-shifts/claims/${encodeURIComponent(claimId)}/cancel`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request || {}
    });
  },

  /**
   * Consulta todos los postulantes a una oferta de turno abierto.
   * GET /api/v1/open-shifts/{openShiftId}/claims
   * Requiere rol ADMINISTRADOR o SUPERVISOR.
   */
  async getOpenShiftClaims(openShiftId: string): Promise<OpenShiftClaimResponse[]> {
    return apiClient<OpenShiftClaimResponse[]>(`/open-shifts/${encodeURIComponent(openShiftId)}/claims`, {
      method: 'GET'
    });
  },

  /**
   * Previsualiza la adjudicación de una postulación evaluando reglas de choque, descanso y advertencias operativas.
   * POST /api/v1/open-shifts/claims/{claimId}/preview-adjudication
   * Requiere rol ADMINISTRADOR o SUPERVISOR.
   */
  async previewAdjudication(
    claimId: string,
    request?: PreviewAdjudicationRequest
  ): Promise<AdjudicationPreviewResponse> {
    return apiClient<AdjudicationPreviewResponse>(
      `/open-shifts/claims/${encodeURIComponent(claimId)}/preview-adjudication`,
      {
        method: 'POST',
        body: request || {}
      }
    );
  },

  /**
   * Adjudica formalmente el turno abierto a una postulación aprobada y genera una nueva publicación oficial.
   * POST /api/v1/open-shifts/claims/{claimId}/approve
   * Requiere rol ADMINISTRADOR o SUPERVISOR e Idempotency-Key.
   */
  async approveClaim(
    claimId: string,
    request: ApproveClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<AdjudicationResultResponse> {
    return apiClient<AdjudicationResultResponse>(
      `/open-shifts/claims/${encodeURIComponent(claimId)}/approve`,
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
   * Rechaza definitivamente una postulación a un turno abierto.
   * POST /api/v1/open-shifts/claims/{claimId}/reject
   * Requiere rol ADMINISTRADOR o SUPERVISOR e Idempotency-Key.
   */
  async rejectClaim(
    claimId: string,
    request: RejectClaimRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<OpenShiftClaimResponse> {
    return apiClient<OpenShiftClaimResponse>(
      `/open-shifts/claims/${encodeURIComponent(claimId)}/reject`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  }
};
