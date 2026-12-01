/**
 * TurnoShift — Coverage API
 * Cliente HTTP para gestión de requisitos de dotación operativa y evaluación de cobertura.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  CreateStaffingRequirementRequest,
  UpdateStaffingRequirementRequest,
  StaffingRequirementResponse,
  OperationalCoverageReportResponse,
  CoverageSource
} from '../types/coverage';

export const coverageApi = {
  /**
   * Consulta los requisitos de dotación para una semana y sede dadas.
   * GET /api/v1/schedules/staffing-requirements?weekStart=YYYY-MM-DD&siteId=UUID
   */
  async getRequirements(
    weekStart: string,
    options: { siteId: string; date?: string; positionId?: string }
  ): Promise<StaffingRequirementResponse[]> {
    const params = new URLSearchParams({ weekStart, siteId: options.siteId });
    if (options.date) params.set('date', options.date);
    if (options.positionId) params.set('positionId', options.positionId);

    return apiClient<StaffingRequirementResponse[]>(
      `/schedules/staffing-requirements?${params.toString()}`,
      { method: 'GET' }
    );
  },

  /**
   * Registra un nuevo requisito de dotación operativa.
   * POST /api/v1/schedules/staffing-requirements
   */
  async createRequirement(
    request: CreateStaffingRequirementRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<StaffingRequirementResponse> {
    return apiClient<StaffingRequirementResponse>(
      '/schedules/staffing-requirements',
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
   * Actualiza un requisito de dotación existente con concurrencia optimista.
   * PUT /api/v1/schedules/staffing-requirements/{id}
   */
  async updateRequirement(
    id: string,
    request: UpdateStaffingRequirementRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<StaffingRequirementResponse> {
    return apiClient<StaffingRequirementResponse>(
      `/schedules/staffing-requirements/${encodeURIComponent(id)}`,
      {
        method: 'PUT',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Elimina un requisito de dotación operativa.
   * DELETE /api/v1/schedules/staffing-requirements/{id}
   */
  async deleteRequirement(id: string, expectedLockVersion?: number): Promise<void> {
    const params = new URLSearchParams();
    if (expectedLockVersion !== undefined && expectedLockVersion !== null) {
      params.set('expectedLockVersion', String(expectedLockVersion));
    }
    const query = params.toString() ? `?${params.toString()}` : '';

    return apiClient<void>(
      `/schedules/staffing-requirements/${encodeURIComponent(id)}${query}`,
      { method: 'DELETE' }
    );
  },

  /**
   * Evalúa la cobertura operativa comparando los requisitos contra un borrador o publicación.
   * GET /api/v1/schedules/coverage?weekStart=YYYY-MM-DD&siteId=UUID&source=...
   */
  async getCoverage(params: {
    weekStart: string;
    siteId: string;
    source?: CoverageSource;
    draftId?: string;
    date?: string;
    positionId?: string;
  }): Promise<OperationalCoverageReportResponse> {
    const queryParams = new URLSearchParams({
      weekStart: params.weekStart,
      siteId: params.siteId
    });
    if (params.source) queryParams.set('source', params.source);
    if (params.draftId) queryParams.set('draftId', params.draftId);
    if (params.date) queryParams.set('date', params.date);
    if (params.positionId) queryParams.set('positionId', params.positionId);

    return apiClient<OperationalCoverageReportResponse>(
      `/schedules/coverage?${queryParams.toString()}`,
      { method: 'GET' }
    );
  }
};
