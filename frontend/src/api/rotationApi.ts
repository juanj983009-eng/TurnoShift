/**
 * TurnoShift — Rotation Patterns & Subscriptions API Client (Bloque 6)
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  RotationPatternResponse,
  CreateRotationPatternRequest,
  UpdateRotationPatternRequest,
  EmployeeRotationSubscriptionResponse,
  CreateRotationSubscriptionRequest,
  PreviewRotationProjectionRequest,
  PreviewRotationProjectionResponse,
  ApplyRotationProjectionRequest
} from '../types/rotation';
import type { ScheduleDraftDetailResponse } from '../types/schedule';

export const rotationApi = {
  /**
   * Catálogo de patrones de rotación.
   * GET /api/v1/planning/rotation-patterns
   */
  async getRotationPatterns(params?: { siteId?: string; activeOnly?: boolean }): Promise<RotationPatternResponse[]> {
    const query = new URLSearchParams();
    if (params?.siteId) query.set('siteId', params.siteId);
    if (params?.activeOnly !== undefined) query.set('activeOnly', String(params.activeOnly));
    const qs = query.toString();
    return apiClient<RotationPatternResponse[]>(`/planning/rotation-patterns${qs ? `?${qs}` : ''}`, {
      method: 'GET'
    });
  },

  /**
   * Detalle de un patrón por id.
   * GET /api/v1/planning/rotation-patterns/{id}
   */
  async getRotationPatternById(patternId: string): Promise<RotationPatternResponse> {
    return apiClient<RotationPatternResponse>(`/planning/rotation-patterns/${encodeURIComponent(patternId)}`, {
      method: 'GET'
    });
  },

  /**
   * Crear nuevo patrón de rotación.
   * POST /api/v1/planning/rotation-patterns
   */
  async createRotationPattern(req: CreateRotationPatternRequest): Promise<RotationPatternResponse> {
    return apiClient<RotationPatternResponse>('/planning/rotation-patterns', {
      method: 'POST',
      body: req
    });
  },

  /**
   * Actualizar patrón de rotación existente.
   * PUT /api/v1/planning/rotation-patterns/{id}
   */
  async updateRotationPattern(patternId: string, req: UpdateRotationPatternRequest): Promise<RotationPatternResponse> {
    return apiClient<RotationPatternResponse>(`/planning/rotation-patterns/${encodeURIComponent(patternId)}`, {
      method: 'PUT',
      body: req
    });
  },

  /**
   * Eliminar o desactivar patrón de rotación.
   * DELETE /api/v1/planning/rotation-patterns/{id}
   */
  async deleteRotationPattern(patternId: string): Promise<void> {
    return apiClient<void>(`/planning/rotation-patterns/${encodeURIComponent(patternId)}`, {
      method: 'DELETE'
    });
  },

  /**
   * Listar suscripciones a ciclos rotativos.
   * GET /api/v1/planning/rotation-subscriptions
   */
  async getRotationSubscriptions(params?: {
    siteId?: string;
    employeeId?: string;
    activeOnly?: boolean;
  }): Promise<EmployeeRotationSubscriptionResponse[]> {
    const query = new URLSearchParams();
    if (params?.siteId) query.set('siteId', params.siteId);
    if (params?.employeeId) query.set('employeeId', params.employeeId);
    if (params?.activeOnly !== undefined) query.set('activeOnly', String(params.activeOnly));
    const qs = query.toString();
    return apiClient<EmployeeRotationSubscriptionResponse[]>(
      `/planning/rotation-subscriptions${qs ? `?${qs}` : ''}`,
      { method: 'GET' }
    );
  },

  /**
   * Suscribir colaborador a un ciclo rotativo.
   * POST /api/v1/planning/rotation-subscriptions
   */
  async createRotationSubscription(req: CreateRotationSubscriptionRequest): Promise<EmployeeRotationSubscriptionResponse> {
    return apiClient<EmployeeRotationSubscriptionResponse>('/planning/rotation-subscriptions', {
      method: 'POST',
      body: req
    });
  },

  /**
   * Retirar suscripción a ciclo rotativo.
   * DELETE /api/v1/planning/rotation-subscriptions/{id}
   */
  async deleteRotationSubscription(subscriptionId: string): Promise<void> {
    return apiClient<void>(`/planning/rotation-subscriptions/${encodeURIComponent(subscriptionId)}`, {
      method: 'DELETE'
    });
  },

  /**
   * Previsualizar proyección de ciclo rotativo sobre un borrador.
   * POST /api/v1/planning/rotations/preview
   */
  async previewRotationProjection(req: PreviewRotationProjectionRequest): Promise<PreviewRotationProjectionResponse> {
    return apiClient<PreviewRotationProjectionResponse>('/planning/rotations/preview', {
      method: 'POST',
      body: req
    });
  },

  /**
   * Aplicar proyección sobre el borrador con PRESERVE_EXISTING e idempotencia.
   * POST /api/v1/planning/rotations/apply
   */
  async applyRotationProjection(
    req: ApplyRotationProjectionRequest,
    idempotencyKey?: string
  ): Promise<ScheduleDraftDetailResponse> {
    const key = idempotencyKey || generateIdempotencyKey();
    return apiClient<ScheduleDraftDetailResponse>('/planning/rotations/apply', {
      method: 'POST',
      headers: {
        'Idempotency-Key': key
      },
      body: req
    });
  }
};
