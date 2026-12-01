/**
 * TurnoShift — Assisted Schedule Assignment API Client (Bloque 7)
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  PreviewAssistedAssignmentRequest,
  PreviewAssistedAssignmentResponse,
  ApplyAssistedAssignmentRequest,
  ApplyAssistedAssignmentResponse
} from '../types/assisted';

export const assistedApi = {
  /**
   * Previsualizar asignación asistida determinista sobre un borrador.
   * POST /api/v1/planning/assisted-assignment/preview
   */
  async previewAssistedAssignment(
    req: PreviewAssistedAssignmentRequest
  ): Promise<PreviewAssistedAssignmentResponse> {
    return apiClient<PreviewAssistedAssignmentResponse>('/planning/assisted-assignment/preview', {
      method: 'POST',
      body: req
    });
  },

  /**
   * Aplicar asignación asistida bajo candado de planificación y política PRESERVE_EXISTING.
   * POST /api/v1/planning/assisted-assignment/apply
   * Exige cabecera Idempotency-Key obligatoria.
   */
  async applyAssistedAssignment(
    req: ApplyAssistedAssignmentRequest,
    idempotencyKey?: string
  ): Promise<ApplyAssistedAssignmentResponse> {
    const key = idempotencyKey || generateIdempotencyKey();
    return apiClient<ApplyAssistedAssignmentResponse>('/planning/assisted-assignment/apply', {
      method: 'POST',
      headers: {
        'Idempotency-Key': key
      },
      body: req
    });
  }
};
