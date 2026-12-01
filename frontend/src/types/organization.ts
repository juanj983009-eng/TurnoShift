/**
 * TurnoShift — Types: Configuración Organizacional y Sede Activa (HU-05)
 * Contratos alineados estrictamente con OpenAPI 3.1 (v0.2.4-i2.4).
 */

/**
 * Vista de lectura de la configuración general de la organización.
 * Nota: timezoneId es de solo lectura en I2.1 para contextualizar operaciones;
 * su edición se habilitará en el subincremento I3.
 */
export interface OrganizationView {
  readonly id: string;
  readonly displayName: string;
  readonly timezoneId: string;
  readonly lockVersion: number;
}

/**
 * Vista de lectura de la sede activa única de la organización en el MVP.
 * Nota: code es inmutable tras la creación de la sede.
 */
export interface ActiveSiteView {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly lockVersion: number;
}

/**
 * Respuesta combinada de configuración organizacional y sede activa.
 * GET /api/v1/organization/configuration
 */
export interface OrganizationConfigurationResponse {
  readonly organization: OrganizationView;
  readonly activeSite: ActiveSiteView;
}

/**
 * Petición para actualizar el nombre visible de la organización.
 * PATCH /api/v1/organization/configuration/display-name
 */
export interface UpdateOrganizationDisplayNameRequest {
  readonly displayName: string;
  readonly expectedLockVersion: number;
}

/**
 * Petición para actualizar el nombre descriptivo de la sede activa única.
 * PATCH /api/v1/organization/configuration/active-site/name
 */
export interface UpdateActiveSiteNameRequest {
  readonly name: string;
  readonly expectedLockVersion: number;
}

/**
 * Representación de una sede en la organización (Bloque 1 - Multisede Entrega 1.2).
 */
export interface SiteResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly code: string;
  readonly name: string;
  readonly isActive: boolean;
  readonly isPrimary: boolean;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface CreateSiteRequest {
  readonly code: string;
  readonly name: string;
}

export interface UpdateSiteRequest {
  readonly name: string;
  readonly expectedLockVersion: number;
}

export interface ChangeSiteStatusRequest {
  readonly isActive: boolean;
  readonly expectedLockVersion: number;
}

export interface SupervisorUserSummary {
  readonly userId: string;
  readonly displayName: string;
  readonly email: string;
}

export interface SupervisorSiteScopeItem {
  readonly siteId: string;
  readonly siteCode: string;
  readonly siteName: string;
  readonly isPrimary: boolean;
  readonly isActive: boolean;
  readonly assignedAt: string;
}

export interface SupervisorScopesResponse {
  readonly userId: string;
  readonly scopes: SupervisorSiteScopeItem[];
}

export interface UpdateSupervisorScopesRequest {
  readonly siteIds: string[];
}

export interface EmployeeSiteAuthorizationItem {
  readonly siteId: string;
  readonly siteCode: string;
  readonly siteName: string;
  readonly isPrimary: boolean;
  readonly isActive: boolean;
  readonly isHomeSite: boolean;
  readonly authorizedAt: string;
}

export interface EmployeeAuthorizationsResponse {
  readonly employeeId: string;
  readonly homeSiteId: string;
  readonly authorizations: EmployeeSiteAuthorizationItem[];
}

export interface UpdateEmployeeAuthorizationsRequest {
  readonly siteIds: string[];
}

export interface AccessibleSiteDto {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly isPrimary: boolean;
  readonly isPlanningLocked: boolean;
}
