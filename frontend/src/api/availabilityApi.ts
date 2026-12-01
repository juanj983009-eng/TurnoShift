import { apiClient } from './client';
import type {
  WeeklyAvailabilityResponse,
  UpdateWeeklyAvailabilityRequest,
  WeeklyAvailabilitySlot
} from '../types/availability';

export const availabilityApi = {
  /**
   * Consulta la disponibilidad habitual semanal del colaborador autenticado.
   * GET /api/v1/me/weekly-availability
   */
  async getMyWeeklyAvailability(): Promise<WeeklyAvailabilityResponse> {
    return apiClient<WeeklyAvailabilityResponse>('/me/weekly-availability', {
      method: 'GET'
    });
  },

  /**
   * Actualiza las franjas de disponibilidad habitual semanal del colaborador autenticado.
   * PUT /api/v1/me/weekly-availability
   */
  async updateMyWeeklyAvailability(slots: WeeklyAvailabilitySlot[]): Promise<WeeklyAvailabilityResponse> {
    const payload: UpdateWeeklyAvailabilityRequest = { slots };
    return apiClient<WeeklyAvailabilityResponse>('/me/weekly-availability', {
      method: 'PUT',
      body: JSON.stringify(payload)
    });
  },

  /**
   * Consulta la disponibilidad habitual semanal de un colaborador específico (para planificación).
   * GET /api/v1/employees/{employeeId}/weekly-availability
   */
  async getEmployeeWeeklyAvailability(employeeId: string): Promise<WeeklyAvailabilityResponse> {
    return apiClient<WeeklyAvailabilityResponse>(`/employees/${employeeId}/weekly-availability`, {
      method: 'GET'
    });
  }
};
