/**
 * TurnoShift — Vacation Balances & Ledger API Client (Bloque 4)
 * Métodos para consulta de saldo propio, consulta de colaboradores por supervisores y administradores,
 * asignación y ajuste administrativo por administradores y consulta del libro mayor de movimientos.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  VacationBalanceResponse,
  ManageVacationBalanceRequest,
  VacationTransactionResponse
} from '../types/vacation';

export const vacationApi = {
  /**
   * Consulta el saldo de vacaciones propio del colaborador autenticado.
   * GET /api/v1/me/vacation-balance?year={year}
   */
  async getMyVacationBalance(year?: number): Promise<VacationBalanceResponse> {
    const query = year != null ? `?year=${encodeURIComponent(year)}` : '';
    return apiClient<VacationBalanceResponse>(`/me/vacation-balance${query}`, {
      method: 'GET'
    });
  },

  /**
   * Consulta el saldo de vacaciones de un colaborador por año (Supervisor / Administrador).
   * GET /api/v1/employees/{id}/vacation-balance?year={year}
   */
  async getEmployeeVacationBalance(
    employeeId: string,
    year?: number
  ): Promise<VacationBalanceResponse> {
    const query = year != null ? `?year=${encodeURIComponent(year)}` : '';
    return apiClient<VacationBalanceResponse>(
      `/employees/${encodeURIComponent(employeeId)}/vacation-balance${query}`,
      {
        method: 'GET'
      }
    );
  },

  /**
   * Asigna o ajusta administrativamente la bolsa anual de un colaborador (Solo Administrador).
   * Exige cabecera Idempotency-Key.
   * POST /api/v1/employees/{id}/vacation-balance
   */
  async manageEmployeeVacationBalance(
    employeeId: string,
    data: ManageVacationBalanceRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<VacationBalanceResponse> {
    return apiClient<VacationBalanceResponse>(
      `/employees/${encodeURIComponent(employeeId)}/vacation-balance`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: data
      }
    );
  },

  /**
   * Consulta el historial inmutable de movimientos en el libro mayor de un colaborador.
   * GET /api/v1/employees/{id}/vacation-balance/transactions?year={year}
   */
  async getEmployeeVacationTransactions(
    employeeId: string,
    year?: number
  ): Promise<VacationTransactionResponse[]> {
    const query = year != null ? `?year=${encodeURIComponent(year)}` : '';
    return apiClient<VacationTransactionResponse[]>(
      `/employees/${encodeURIComponent(employeeId)}/vacation-balance/transactions${query}`,
      {
        method: 'GET'
      }
    );
  }
};
