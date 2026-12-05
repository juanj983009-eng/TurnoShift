/**
 * TurnoShift — Swap API Client (I4 / MVP-07)
 * Métodos para proposición, consulta y resolución de intercambios supervisados.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  SwapCandidateResponse,
  SwapDetailResponse,
  SwapResponse,
  CreateSwapRequest,
  SwapTransitionRequest,
  PreviewSwapApprovalRequest,
  ApproveSwapRequest,
  SwapApprovalPreviewResponse,
  SwapApprovalResponse,
  SwapStatus
} from '../types/swap';

export const swapApi = {
  /**
   * Consulta los turnos candidatos de compañeros para intercambio.
   * GET /api/v1/me/swap-candidates?sourceAssignmentId=...
   */
  async getSwapCandidates(
    sourceAssignmentId: string,
    from?: string,
    toExclusive?: string
  ): Promise<SwapCandidateResponse[]> {
    const params = new URLSearchParams({ sourceAssignmentId });
    if (from) params.append('from', from);
    if (toExclusive) params.append('toExclusive', toExclusive);
    return apiClient<SwapCandidateResponse[]>(`/me/swap-candidates?${params.toString()}`, {
      method: 'GET'
    });
  },

  /**
   * Propone una nueva solicitud de intercambio entre dos turnos publicados.
   * POST /api/v1/swaps
   */
  async createSwap(
    request: CreateSwapRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SwapResponse> {
    return apiClient<SwapResponse>('/swaps', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Consulta las solicitudes de intercambio del colaborador autenticado.
   * GET /api/v1/me/swaps
   */
  async getMySwaps(): Promise<SwapDetailResponse[]> {
    return apiClient<SwapDetailResponse[]>('/me/swaps', {
      method: 'GET'
    });
  },

  /**
   * Consulta paginada y filtrada en servidor de las solicitudes de intercambio del colaborador.
   * GET /api/v1/me/swaps?filter=...&status=...&direction=...&q=...&page=...&size=...
   */
  async getMySwapsPage(options: {
    filter?: 'ALL' | 'PENDING' | 'COMPLETED';
    status?: SwapStatus;
    direction?: 'ALL' | 'SENT' | 'RECEIVED';
    q?: string;
    page?: number;
    size?: number;
  } = {}): Promise<{
    items: SwapDetailResponse[];
    page: number;
    size: number;
    totalItems: number;
    totalPages: number;
    counts: Record<string, number>;
    activeSourceAssignmentIds?: string[];
  }> {
    const params = new URLSearchParams({
      page: String(options.page ?? 0),
      size: String(options.size ?? 6)
    });
    if (options.filter && options.filter !== 'ALL') params.set('filter', options.filter);
    if (options.status) params.set('status', options.status);
    if (options.direction && options.direction !== 'ALL') params.set('direction', options.direction);
    if (options.q && options.q.trim()) params.set('q', options.q.trim());
    return apiClient(`/me/swaps?${params.toString()}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta las solicitudes de intercambio de la organización (Supervisor/Admin).
   * GET /api/v1/swaps?status=...
   */
  async getAdminSwaps(statusFilter?: SwapStatus): Promise<SwapDetailResponse[]> {
    const query = statusFilter ? `?status=${encodeURIComponent(statusFilter)}` : '';
    return apiClient<SwapDetailResponse[]>(`/swaps${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta paginada de solicitudes de intercambio (Supervisor/Admin).
   * GET /api/v1/swaps?status=...&page=...&size=...
   */
  async getAdminSwapsPage(
    statusFilter?: SwapStatus,
    page: number = 0,
    size: number = 12
  ): Promise<{
    items: SwapDetailResponse[];
    page: number;
    size: number;
    totalItems: number;
    totalPages: number;
    counts: Record<string, number>;
  }> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (statusFilter) params.set('status', statusFilter);
    return apiClient(`/swaps?${params.toString()}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle de una solicitud de intercambio.
   * GET /api/v1/swaps/{id}
   */
  async getSwapById(swapId: string): Promise<SwapDetailResponse> {
    return apiClient<SwapDetailResponse>(`/swaps/${encodeURIComponent(swapId)}`, {
      method: 'GET'
    });
  },

  /**
   * Acepta una solicitud de intercambio (destinatario).
   * POST /api/v1/swaps/{id}/accept
   */
  async acceptSwap(
    swapId: string,
    request: SwapTransitionRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SwapResponse> {
    return apiClient<SwapResponse>(`/swaps/${encodeURIComponent(swapId)}/accept`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Rechaza una solicitud de intercambio (destinatario o supervisor).
   * POST /api/v1/swaps/{id}/reject
   */
  async rejectSwap(
    swapId: string,
    request: SwapTransitionRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SwapResponse> {
    return apiClient<SwapResponse>(`/swaps/${encodeURIComponent(swapId)}/reject`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Cancela una solicitud de intercambio (solicitante).
   * POST /api/v1/swaps/{id}/cancel
   */
  async cancelSwap(
    swapId: string,
    request: SwapTransitionRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SwapResponse> {
    return apiClient<SwapResponse>(`/swaps/${encodeURIComponent(swapId)}/cancel`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Previsualiza la aprobación de un intercambio (Supervisor/Admin).
   * POST /api/v1/swaps/{id}/approval-preview
   */
  async previewSwapApproval(
    swapId: string,
    request: PreviewSwapApprovalRequest
  ): Promise<SwapApprovalPreviewResponse> {
    return apiClient<SwapApprovalPreviewResponse>(
      `/swaps/${encodeURIComponent(swapId)}/approval-preview`,
      {
        method: 'POST',
        body: request
      }
    );
  },

  /**
   * Aprueba atómicamente un intercambio de turnos (Supervisor/Admin).
   * POST /api/v1/swaps/{id}/approve
   */
  async approveSwap(
    swapId: string,
    request: ApproveSwapRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SwapApprovalResponse> {
    return apiClient<SwapApprovalResponse>(`/swaps/${encodeURIComponent(swapId)}/approve`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  }
};
