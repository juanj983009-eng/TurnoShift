/**
 * TurnoShift — Employees API (HU-07)
 * Métodos para consulta, alta, edición, conmutación de estado y pre-evaluación de colaboradores.
 * Utiliza exclusivamente apiClient y los contratos OpenAPI 3.1.
 */

import { apiClient, downloadBlob } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  EmployeeResponse,
  CreateEmployeeRequest,
  UpdateEmployeeRequest,
  ChangeEmployeeStatusRequest,
  DeactivationPreviewResponse,
  ImportEmployeesResponse,
  CreateEmployeeUserAccountRequest,
  EmployeeUserAccountResponse,
  EmployeeUserAccountSummaryResponse
} from '../types/employee';

export const employeeApi = {
  /**
   * Consulta el catálogo de colaboradores de la organización.
   * GET /api/v1/employees(?active=true|false)
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getEmployees(active?: boolean): Promise<EmployeeResponse[]> {
    let endpoint = '/employees';
    if (active !== undefined) {
      endpoint += `?active=${active}`;
    }
    return apiClient<EmployeeResponse[]>(endpoint, {
      method: 'GET'
    });
  },

  /**
   * Consulta el detalle de un colaborador por su identificador único.
   * GET /api/v1/employees/{employeeId}
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getEmployeeById(employeeId: string): Promise<EmployeeResponse> {
    return apiClient<EmployeeResponse>(`/employees/${encodeURIComponent(employeeId)}`, {
      method: 'GET'
    });
  },

  /**
   * Registra un nuevo colaborador dentro de la organización.
   * POST /api/v1/employees
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async createEmployee(
    data: CreateEmployeeRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeResponse> {
    return apiClient<EmployeeResponse>('/employees', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Modifica los datos mutables de un colaborador (displayName, positionId o ambos).
   * PATCH /api/v1/employees/{employeeId}
   * Requiere rol ADMINISTRADOR, CSRF, expectedLockVersion e Idempotency-Key.
   */
  async updateEmployee(
    employeeId: string,
    data: UpdateEmployeeRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeResponse> {
    return apiClient<EmployeeResponse>(`/employees/${encodeURIComponent(employeeId)}`, {
      method: 'PATCH',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Pasa al colaborador al estado activo (active: true).
   * POST /api/v1/employees/{employeeId}/activate
   * Requiere rol ADMINISTRADOR, CSRF, expectedLockVersion e Idempotency-Key.
   */
  async activateEmployee(
    employeeId: string,
    data: ChangeEmployeeStatusRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeResponse> {
    return apiClient<EmployeeResponse>(`/employees/${encodeURIComponent(employeeId)}/activate`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Pasa al colaborador al estado inactivo (active: false).
   * POST /api/v1/employees/{employeeId}/deactivate
   * Requiere rol ADMINISTRADOR, CSRF, expectedLockVersion e Idempotency-Key.
   */
  async deactivateEmployee(
    employeeId: string,
    data: ChangeEmployeeStatusRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeResponse> {
    return apiClient<EmployeeResponse>(`/employees/${encodeURIComponent(employeeId)}/deactivate`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Evalúa las precondiciones de desactivación de un colaborador sin mutar datos.
   * POST /api/v1/employees/{employeeId}/deactivation-preview
   * Requiere rol ADMINISTRADOR y CSRF. Sin Idempotency-Key ni cuerpo.
   */
  async previewDeactivation(employeeId: string): Promise<DeactivationPreviewResponse> {
    return apiClient<DeactivationPreviewResponse>(
      `/employees/${encodeURIComponent(employeeId)}/deactivation-preview`,
      {
        method: 'POST'
      }
    );
  },

  /**
   * Descarga la plantilla oficial en formato Excel (.xlsx) con celdas de tipo texto.
   * GET /api/v1/employees/import/template
   * Requiere rol ADMINISTRADOR y cookie de sesión.
   */
  async downloadImportTemplate(): Promise<void> {
    return downloadBlob('/employees/import/template', 'plantilla-colaboradores.xlsx');
  },

  /**
   * Importa colaboradores de forma atómica a partir de un archivo Excel (.xlsx).
   * POST /api/v1/employees/import
   * Requiere rol ADMINISTRADOR, CSRF, Idempotency-Key y multipart/form-data.
   */
  async importEmployees(
    file: File,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ImportEmployeesResponse> {
    const formData = new FormData();
    formData.append('file', file);

    return apiClient<ImportEmployeesResponse>('/employees/import', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: formData
    });
  },

  /**
   * Consulta el resumen de la cuenta de acceso vinculada a un colaborador.
   * GET /api/v1/employees/{employeeId}/user-account
   * Requiere rol ADMINISTRADOR y cookie de sesión.
   */
  async getUserAccount(employeeId: string): Promise<EmployeeUserAccountSummaryResponse> {
    return apiClient<EmployeeUserAccountSummaryResponse>(
      `/employees/${encodeURIComponent(employeeId)}/user-account`,
      {
        method: 'GET'
      }
    );
  },

  /**
   * Crea una cuenta de acceso y emite el enlace de activación inicial.
   * POST /api/v1/employees/{employeeId}/user-account
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async createUserAccount(
    employeeId: string,
    data: CreateEmployeeUserAccountRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeUserAccountResponse> {
    return apiClient<EmployeeUserAccountResponse>(
      `/employees/${encodeURIComponent(employeeId)}/user-account`,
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
   * Reemite un enlace de activación revocando tokens previos pendientes.
   * POST /api/v1/employees/{employeeId}/user-account/reissue-setup-link
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async reissueUserAccountLink(
    employeeId: string,
    idempotencyKey: string = generateIdempotencyKey(),
    sendEmail: boolean = true
  ): Promise<EmployeeUserAccountResponse> {
    return apiClient<EmployeeUserAccountResponse>(
      `/employees/${encodeURIComponent(employeeId)}/user-account/reissue-setup-link?sendEmail=${sendEmail}`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        }
      }
    );
  }
};

export const {
  getEmployees,
  getEmployeeById,
  createEmployee,
  updateEmployee,
  activateEmployee,
  deactivateEmployee,
  previewDeactivation,
  downloadImportTemplate,
  importEmployees,
  getUserAccount,
  createUserAccount,
  reissueUserAccountLink
} = employeeApi;
