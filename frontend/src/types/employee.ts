/**
 * TurnoShift — Types: Directorio y Gestión de Colaboradores (HU-07)
 * Contratos alineados estrictamente con OpenAPI 3.1 (v0.2.4-i2.4).
 */

/**
 * Representación completa de un colaborador en la organización.
 * No contiene credenciales de cuenta, datos de autenticación ni linkedUserId.
 */
export interface EmployeeResponse {
  readonly id: string;
  readonly code: string;
  readonly displayName: string;
  readonly positionId: string;
  readonly siteId: string;
  readonly active: boolean;
  readonly lockVersion: number;
}

/**
 * Datos requeridos para registrar un nuevo colaborador en la organización.
 * - code: 2..32 caracteres, alfanumérico en mayúsculas con guiones (^[A-Z0-9-]+$). Inmutable.
 * - displayName: 1..100 caracteres.
 * - positionId: UUID de un puesto existente y activo en la organización.
 * POST /api/v1/employees
 */
export interface CreateEmployeeRequest {
  readonly code: string;
  readonly displayName: string;
  readonly positionId: string;
}

/**
 * Datos para actualizar los campos mutables de un colaborador.
 * Se debe especificar al menos displayName o positionId.
 * code y siteId son inmutables tras la creación.
 * PATCH /api/v1/employees/{employeeId}
 */
export interface UpdateEmployeeRequest {
  readonly displayName?: string;
  readonly positionId?: string;
  readonly expectedLockVersion: number;
}

/**
 * Solicitud para cambiar el estado de activación de un colaborador.
 * POST /api/v1/employees/{employeeId}/activate
 * POST /api/v1/employees/{employeeId}/deactivate
 */
export interface ChangeEmployeeStatusRequest {
  readonly expectedLockVersion: number;
}

/**
 * Resultado de la evaluación previa de precondiciones para desactivar a un colaborador.
 * POST /api/v1/employees/{employeeId}/deactivation-preview
 */
export interface DeactivationPreviewResponse {
  readonly employeeId: string;
  readonly displayName: string;
  readonly canDeactivate: boolean;
  readonly blockers: readonly string[];
}

/**
 * Filtro de estado para la consulta del catálogo de colaboradores en la interfaz.
 * - 'all': omite el parámetro active (devuelve activos e inactivos).
 * - 'active': active=true.
 * - 'inactive': active=false.
 */
export type EmployeeStatusFilter = 'all' | 'active' | 'inactive';

/**
 * Códigos de error y conflicto RFC 9457 específicos del módulo de colaboradores.
 */
export type EmployeeConflictCode =
  | 'EMPLOYEE_CODE_ALREADY_EXISTS'
  | 'POSITION_NOT_FOUND'
  | 'POSITION_INACTIVE'
  | 'NO_ACTIVE_SITE'
  | 'EMPLOYEE_LICENSE_LIMIT_REACHED'
  | 'CONCURRENT_MODIFICATION'
  | 'EMPLOYEE_NOT_FOUND'
  | 'IDEMPOTENCY_KEY_REUSED'
  | 'IDEMPOTENCY_KEY_EXPIRED';

/**
 * Representación de una intención de mutación idempotente de colaborador retenida ante errores de red.
 */
export type PendingEmployeeIntent =
  | {
      readonly operation: 'create';
      readonly key: string;
      readonly code: string;
      readonly displayName: string;
      readonly positionId: string;
    }
  | {
      readonly operation: 'edit';
      readonly key: string;
      readonly employeeId: string;
      readonly displayName?: string;
      readonly positionId?: string;
      readonly expectedLockVersion: number;
    }
  | {
      readonly operation: 'activate';
      readonly key: string;
      readonly employeeId: string;
      readonly expectedLockVersion: number;
    }
  | {
      readonly operation: 'deactivate';
      readonly key: string;
      readonly employeeId: string;
      readonly expectedLockVersion: number;
    };

/**
 * Respuesta exitosa del endpoint de importación Excel de colaboradores.
 * POST /api/v1/employees/import
 */
export interface ImportEmployeesResponse {
  readonly importedCount: number;
}

/**
 * Error de validación en una fila física del archivo Excel según contrato del backend.
 * Documento 33 / ImportRowErrorDto: { row, column, code, detail }
 */
export interface ImportRowError {
  readonly row: number;
  readonly column: string;
  readonly code: string;
  readonly detail: string;
}

/**
 * Detalle del problema RFC 9457 cuando falla la validación del lote Excel (400 IMPORT_VALIDATION_FAILED).
 */
export interface ImportValidationProblemDetail {
  readonly type: string;
  readonly title: string;
  readonly status: number;
  readonly detail?: string;
  readonly instance?: string;
  readonly code?: string;
  readonly requestId?: string;
  readonly totalErrorsCount?: number;
  readonly hasMoreErrors?: boolean;
  readonly errors?: readonly ImportRowError[];
}

/**
 * Solicitud para crear una cuenta de acceso vinculada a un colaborador.
 * POST /api/v1/employees/{employeeId}/user-account
 */
export interface CreateEmployeeUserAccountRequest {
  readonly email: string;
  readonly role: 'COLABORADOR' | 'SUPERVISOR';
  readonly sendEmail?: boolean;
}

/**
 * Respuesta al crear cuenta o reemitir enlace de activación.
 * Contiene el enlace confidencial emitido y el estado de entrega por correo.
 */
export interface EmployeeUserAccountResponse {
  readonly userId: string;
  readonly employeeId: string;
  readonly email: string;
  readonly role: string;
  readonly setupLink: string;
  readonly expiresAt: string;
  readonly emailSent?: boolean;
  readonly emailDeliveryStatus?: 'SENT' | 'FAILED' | 'NOT_CONFIGURED' | 'NOT_REQUESTED' | string;
  readonly emailDeliveryMessage?: string;
}

/**
 * Resumen de la cuenta de acceso vinculada a un colaborador.
 * GET /api/v1/employees/{employeeId}/user-account
 */
export interface EmployeeUserAccountSummaryResponse {
  readonly hasAccount: boolean;
  readonly userId: string | null;
  readonly employeeId: string;
  readonly email: string | null;
  readonly role: string | null;
  readonly active: boolean | null;
  readonly hasPasswordSet: boolean | null;
}


