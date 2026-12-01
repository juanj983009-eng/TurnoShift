/**
 * TurnoShift — Organization Configuration API (HU-05)
 * Métodos para consulta y actualización de la organización y su sede activa.
 * Utiliza exclusivamente apiClient y los contratos OpenAPI 3.1.
 */

import { apiClient } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  OrganizationConfigurationResponse,
  OrganizationView,
  ActiveSiteView,
  UpdateOrganizationDisplayNameRequest,
  UpdateActiveSiteNameRequest,
  SiteResponse,
  CreateSiteRequest,
  UpdateSiteRequest,
  ChangeSiteStatusRequest,
  SupervisorUserSummary,
  SupervisorScopesResponse,
  UpdateSupervisorScopesRequest,
  EmployeeAuthorizationsResponse,
  UpdateEmployeeAuthorizationsRequest,
  AccessibleSiteDto
} from '../types/organization';
import type {
  OrganizationBreakTypeResponse,
  CreateOrganizationBreakTypeRequest,
  UpdateOrganizationBreakTypeRequest,
  ChangeOrganizationBreakTypeStatusRequest
} from '../types/schedule';

export const organizationApi = {
  /**
   * Consulta la configuración general de la organización y su sede única activa.
   * GET /api/v1/organization/configuration
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getConfiguration(): Promise<OrganizationConfigurationResponse> {
    return apiClient<OrganizationConfigurationResponse>('/organization/configuration', {
      method: 'GET'
    });
  },

  /**
   * Actualiza el nombre visible de la organización del usuario autenticado.
   * PATCH /api/v1/organization/configuration/display-name
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async updateDisplayName(
    request: UpdateOrganizationDisplayNameRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<OrganizationView> {
    return apiClient<OrganizationView>('/organization/configuration/display-name', {
      method: 'PATCH',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Actualiza el nombre de la sede activa única de la organización.
   * PATCH /api/v1/organization/configuration/active-site/name
   * Requiere rol ADMINISTRADOR, CSRF e Idempotency-Key.
   */
  async updateActiveSiteName(
    request: UpdateActiveSiteNameRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ActiveSiteView> {
    return apiClient<ActiveSiteView>('/organization/configuration/active-site/name', {
      method: 'PATCH',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Listar todas las sedes de la organización.
   * GET /api/v1/organization/sites
   * Requiere rol ADMINISTRADOR.
   */
  async listSites(): Promise<SiteResponse[]> {
    return apiClient<SiteResponse[]>('/organization/sites', {
      method: 'GET'
    });
  },

  /**
   * Crear una nueva sede administrativa.
   * POST /api/v1/organization/sites
   * Requiere rol ADMINISTRADOR.
   */
  async createSite(request: CreateSiteRequest): Promise<SiteResponse> {
    return apiClient<SiteResponse>('/organization/sites', {
      method: 'POST',
      body: request
    });
  },

  /**
   * Actualizar nombre de una sede.
   * PUT /api/v1/organization/sites/{siteId}
   * Requiere rol ADMINISTRADOR.
   */
  async updateSite(siteId: string, request: UpdateSiteRequest): Promise<SiteResponse> {
    return apiClient<SiteResponse>(`/organization/sites/${siteId}`, {
      method: 'PUT',
      body: request
    });
  },

  /**
   * Activar o desactivar una sede.
   * PATCH /api/v1/organization/sites/{siteId}/status
   * Requiere rol ADMINISTRADOR.
   */
  async changeSiteStatus(siteId: string, request: ChangeSiteStatusRequest): Promise<SiteResponse> {
    return apiClient<SiteResponse>(`/organization/sites/${siteId}/status`, {
      method: 'PATCH',
      body: request
    });
  },

  /**
   * Listar usuarios activos con rol SUPERVISOR de la organización.
   * GET /api/v1/organization/supervisors
   * Requiere rol ADMINISTRADOR.
   */
  async listSupervisors(): Promise<SupervisorUserSummary[]> {
    return apiClient<SupervisorUserSummary[]>('/organization/supervisors', {
      method: 'GET'
    });
  },

  /**
   * Consultar scopes de un supervisor.
   * GET /api/v1/organization/supervisors/{userId}/site-scopes
   * Requiere rol ADMINISTRADOR.
   */
  async getSupervisorSiteScopes(userId: string): Promise<SupervisorScopesResponse> {
    return apiClient<SupervisorScopesResponse>(`/organization/supervisors/${userId}/site-scopes`, {
      method: 'GET'
    });
  },

  /**
   * Actualizar scopes de un supervisor.
   * PUT /api/v1/organization/supervisors/{userId}/site-scopes
   * Requiere rol ADMINISTRADOR.
   */
  async updateSupervisorSiteScopes(userId: string, request: UpdateSupervisorScopesRequest): Promise<SupervisorScopesResponse> {
    return apiClient<SupervisorScopesResponse>(`/organization/supervisors/${userId}/site-scopes`, {
      method: 'PUT',
      body: request
    });
  },

  /**
   * Consultar sedes autorizadas de un colaborador.
   * GET /api/v1/employees/{employeeId}/site-authorizations
   * Requiere rol ADMINISTRADOR.
   */
  async getEmployeeSiteAuthorizations(employeeId: string): Promise<EmployeeAuthorizationsResponse> {
    return apiClient<EmployeeAuthorizationsResponse>(`/employees/${employeeId}/site-authorizations`, {
      method: 'GET'
    });
  },

  /**
   * Actualizar sedes autorizadas de un colaborador.
   * PUT /api/v1/employees/{employeeId}/site-authorizations
   * Requiere rol ADMINISTRADOR.
   */
  async updateEmployeeSiteAuthorizations(employeeId: string, request: UpdateEmployeeAuthorizationsRequest): Promise<EmployeeAuthorizationsResponse> {
    return apiClient<EmployeeAuthorizationsResponse>(`/employees/${employeeId}/site-authorizations`, {
      method: 'PUT',
      body: request
    });
  },

  /**
   * Listar sedes accesibles para el usuario autenticado (ADMINISTRADOR o SUPERVISOR).
   * GET /api/v1/organization/accessible-sites
   */
  async listAccessibleSites(): Promise<AccessibleSiteDto[]> {
    return apiClient<AccessibleSiteDto[]>('/organization/accessible-sites', {
      method: 'GET'
    });
  },

  /**
   * Listar catálogo de tipos de pausa intrajornada.
   * GET /api/v1/organization/break-types?active=...
   * Requiere rol ADMINISTRADOR o SUPERVISOR.
   */
  async listBreakTypes(active?: boolean): Promise<OrganizationBreakTypeResponse[]> {
    const query = active !== undefined ? `?active=${active}` : '';
    return apiClient<OrganizationBreakTypeResponse[]>(`/organization/break-types${query}`, {
      method: 'GET'
    });
  },

  /**
   * Crear un nuevo tipo de pausa en la organización.
   * POST /api/v1/organization/break-types
   * Requiere rol ADMINISTRADOR.
   */
  async createBreakType(request: CreateOrganizationBreakTypeRequest): Promise<OrganizationBreakTypeResponse> {
    return apiClient<OrganizationBreakTypeResponse>('/organization/break-types', {
      method: 'POST',
      body: request
    });
  },

  /**
   * Actualizar un tipo de pausa existente.
   * PUT /api/v1/organization/break-types/{id}
   * Requiere rol ADMINISTRADOR.
   */
  async updateBreakType(id: string, request: UpdateOrganizationBreakTypeRequest): Promise<OrganizationBreakTypeResponse> {
    return apiClient<OrganizationBreakTypeResponse>(`/organization/break-types/${id}`, {
      method: 'PUT',
      body: request
    });
  },

  /**
   * Cambiar estado activo/inactivo de un tipo de pausa.
   * PATCH /api/v1/organization/break-types/{id}/status
   * Requiere rol ADMINISTRADOR.
   */
  async changeBreakTypeStatus(id: string, request: ChangeOrganizationBreakTypeStatusRequest): Promise<OrganizationBreakTypeResponse> {
    return apiClient<OrganizationBreakTypeResponse>(`/organization/break-types/${id}/status`, {
      method: 'PATCH',
      body: request
    });
  }
};

export const {
  getConfiguration,
  updateDisplayName,
  updateActiveSiteName,
  listSites,
  createSite,
  updateSite,
  changeSiteStatus,
  listSupervisors,
  getSupervisorSiteScopes,
  updateSupervisorSiteScopes,
  getEmployeeSiteAuthorizations,
  updateEmployeeSiteAuthorizations,
  listAccessibleSites,
  listBreakTypes,
  createBreakType,
  updateBreakType,
  changeBreakTypeStatus
} = organizationApi;
