/**
 * TurnoShift — Certification & Accreditation API Client
 * Métodos para catálogo de certificaciones, requisitos por puesto,
 * acreditaciones personales de colaboradores y seguimiento de compromisos afectados.
 * Bloque 2 (Documento 38 - Entregas 2.2 a 2.5).
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  CertificationResponse,
  CreateCertificationRequest,
  UpdateCertificationRequest,
  ChangeCertificationStatusRequest,
  PositionCertificationRequirementsResponse,
  ReplacePositionRequirementsRequest,
  EmployeeCertificationResponse,
  GrantEmployeeCertificationRequest,
  UpdateEmployeeCertificationValidityRequest,
  RevokeEmployeeCertificationRequest,
  PendingRegularizationsResponse
} from '../types/certification';

export const certificationApi = {
  // =========================================================================
  // Catálogo de Certificaciones
  // =========================================================================

  /**
   * Consulta el catálogo de certificaciones de la organización.
   * GET /api/v1/organization/certifications(?active=true|false)
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getCertifications(active?: boolean): Promise<CertificationResponse[]> {
    let endpoint = '/organization/certifications';
    if (active !== undefined) {
      endpoint += `?active=${active}`;
    }
    return apiClient<CertificationResponse[]>(endpoint, {
      method: 'GET'
    });
  },

  /**
   * Consulta una certificación por su identificador.
   * GET /api/v1/organization/certifications/{certificationId}
   */
  async getCertificationById(certificationId: string): Promise<CertificationResponse> {
    return apiClient<CertificationResponse>(`/organization/certifications/${encodeURIComponent(certificationId)}`, {
      method: 'GET'
    });
  },

  /**
   * Registra una nueva certificación en el catálogo.
   * POST /api/v1/organization/certifications
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async createCertification(
    data: CreateCertificationRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<CertificationResponse> {
    return apiClient<CertificationResponse>('/organization/certifications', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Actualiza el nombre y descripción de una certificación existente.
   * PUT /api/v1/organization/certifications/{certificationId}
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async updateCertification(
    certificationId: string,
    data: UpdateCertificationRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<CertificationResponse> {
    return apiClient<CertificationResponse>(`/organization/certifications/${encodeURIComponent(certificationId)}`, {
      method: 'PUT',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Activa o desactiva una certificación en el catálogo.
   * PATCH /api/v1/organization/certifications/{certificationId}/status
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   * Retorna complianceImpact si la desactivación afecta turnos publicados vigentes.
   */
  async changeCertificationStatus(
    certificationId: string,
    data: ChangeCertificationStatusRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<CertificationResponse> {
    return apiClient<CertificationResponse>(`/organization/certifications/${encodeURIComponent(certificationId)}/status`, {
      method: 'PATCH',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  // =========================================================================
  // Requisitos por Puesto de Trabajo
  // =========================================================================

  /**
   * Consulta los requisitos obligatorios de certificación de un puesto.
   * GET /api/v1/positions/{positionId}/certification-requirements
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getPositionCertifications(positionId: string): Promise<PositionCertificationRequirementsResponse> {
    const response = await apiClient<PositionCertificationRequirementsResponse & { positionLockVersion: number }>(`/positions/${encodeURIComponent(positionId)}/certification-requirements`, {
      method: 'GET'
    });
    return { ...response, lockVersion: response.positionLockVersion };
  },

  /**
   * Reemplaza atómicamente el conjunto de requisitos de un puesto.
   * PUT /api/v1/positions/{positionId}/certification-requirements
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   * Retorna complianceImpact si la adición de requisitos afecta turnos publicados.
   */
  async replacePositionCertifications(
    positionId: string,
    data: ReplacePositionRequirementsRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<PositionCertificationRequirementsResponse> {
    const response = await apiClient<PositionCertificationRequirementsResponse & { positionLockVersion: number }>(`/positions/${encodeURIComponent(positionId)}/certification-requirements`, {
      method: 'PUT',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: { certificationIds: data.certificationIds, expectedPositionLockVersion: data.expectedLockVersion }
    });
    return { ...response, lockVersion: response.positionLockVersion };
  },

  // =========================================================================
  // Acreditaciones de Colaboradores
  // =========================================================================

  /**
   * Consulta las acreditaciones de un colaborador (vigentes, futuras, vencidas y revocadas).
   * GET /api/v1/employees/{employeeId}/certifications
   * Accesible para ADMINISTRADOR, SUPERVISOR (según alcance multisede) y COLABORADOR (solo propias).
   */
  async getEmployeeCertifications(employeeId: string): Promise<EmployeeCertificationResponse[]> {
    return apiClient<EmployeeCertificationResponse[]>(`/employees/${encodeURIComponent(employeeId)}/certifications`, {
      method: 'GET'
    });
  },

  /**
   * Otorga una nueva acreditación o registra una renovación futura para un colaborador.
   * POST /api/v1/employees/{employeeId}/certifications
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async grantEmployeeCertification(
    employeeId: string,
    data: GrantEmployeeCertificationRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeCertificationResponse> {
    return apiClient<EmployeeCertificationResponse>(`/employees/${encodeURIComponent(employeeId)}/certifications`, {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: data
    });
  },

  /**
   * Modifica el rango de vigencia de una acreditación activa existente.
   * PUT /api/v1/employees/{employeeId}/certifications/{accreditationId}/validity
   * Requiere rol ADMINISTRADOR, CSRF, expectedLockVersion e Idempotency-Key.
   * Retorna complianceImpact si acortar la vigencia afecta turnos publicados.
   */
  async updateEmployeeCertificationValidity(
    employeeId: string,
    accreditationId: string,
    data: UpdateEmployeeCertificationValidityRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeCertificationResponse> {
    return apiClient<EmployeeCertificationResponse>(
      `/employees/${encodeURIComponent(employeeId)}/certifications/${encodeURIComponent(accreditationId)}/validity`,
      {
        method: 'PUT',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: data
      }
    );
  },

  /**
   * Revoca inmediatamente una acreditación con motivo obligatorio.
   * POST /api/v1/employees/{employeeId}/certifications/{accreditationId}/revoke
   * Requiere rol ADMINISTRADOR, CSRF, expectedLockVersion, motivo e Idempotency-Key.
   * Retorna complianceImpact detallando compromisos publicados que requieren regularización.
   */
  async revokeEmployeeCertification(
    employeeId: string,
    accreditationId: string,
    data: RevokeEmployeeCertificationRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<EmployeeCertificationResponse> {
    return apiClient<EmployeeCertificationResponse>(
      `/employees/${encodeURIComponent(employeeId)}/certifications/${encodeURIComponent(accreditationId)}/revoke`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: data
      }
    );
  },

  // =========================================================================
  // Portal del Colaborador
  // =========================================================================

  /**
   * Consulta las acreditaciones y habilitaciones del colaborador autenticado.
   * GET /api/v1/my/certifications
   */
  async getMyCertifications(): Promise<EmployeeCertificationResponse[]> {
    return apiClient<EmployeeCertificationResponse[]>('/my/certifications', {
      method: 'GET'
    });
  },

  // =========================================================================
  // Seguimiento de Compromisos y Cumplimiento
  // =========================================================================

  /**
   * Consulta turnos publicados con incidencias de acreditación en sedes autorizadas.
   * GET /api/v1/compliance/pending-regularizations
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getPendingRegularizations(): Promise<PendingRegularizationsResponse> {
    return apiClient<PendingRegularizationsResponse>('/compliance/pending-regularizations', {
      method: 'GET'
    });
  }
};
