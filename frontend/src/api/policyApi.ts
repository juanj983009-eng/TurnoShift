/**
 * TurnoShift — Operational Policies API (HU-06 / I2.3)
 * Métodos para consulta, previsualización y activación de políticas operativas.
 * Utiliza exclusivamente apiClient y los contratos OpenAPI 3.1.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  CurrentPolicyResponse,
  PolicyHistoryResponse,
  PolicyPreviewRequest,
  PolicyPreviewResponse,
  ActivatePolicyRequest
} from '../types/policy';

export const policyApi = {
  /**
   * Consulta la política operativa actualmente vigente en la organización.
   * GET /api/v1/policies/current
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getCurrentPolicy(): Promise<CurrentPolicyResponse> {
    return apiClient<CurrentPolicyResponse>('/policies/current', {
      method: 'GET'
    });
  },

  /**
   * Consulta el historial completo de versiones de política operativa.
   * GET /api/v1/policies/history
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getPolicyHistory(): Promise<PolicyHistoryResponse> {
    return apiClient<PolicyHistoryResponse>('/policies/history', {
      method: 'GET'
    });
  },

  /**
   * Previsualiza una propuesta de cambio de política operativa sin persistir mutaciones.
   * POST /api/v1/policies/preview
   * Requiere rol ADMINISTRADOR y CSRF.
   */
  async previewPolicyChange(request: PolicyPreviewRequest): Promise<PolicyPreviewResponse> {
    return apiClient<PolicyPreviewResponse>('/policies/preview', {
      method: 'POST',
      body: request
    });
  },

  /**
   * Activa transaccionalmente una nueva versión de política operativa.
   * POST /api/v1/policies/activate
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async activatePolicyVersion(
    request: ActivatePolicyRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<CurrentPolicyResponse> {
    return apiClient<CurrentPolicyResponse>('/policies/activate', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  }
};

export const {
  getCurrentPolicy,
  getPolicyHistory,
  previewPolicyChange,
  activatePolicyVersion
} = policyApi;
