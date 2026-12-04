/**
 * TurnoShift — Types: Certificaciones, Acreditaciones y Compromisos Afectados
 * Bloque 2 (Documento 38 - Entregas 2.2, 2.3, 2.4 y 2.5).
 */

/**
 * Detalle de un turno publicado oficial afectado por deficiencias de certificación.
 */
export interface AffectedPublishedShiftDetail {
  readonly scheduleId: string;
  readonly siteId: string;
  readonly siteName: string;
  readonly weekStart: string; // YYYY-MM-DD
  readonly assignmentId: string;
  readonly employeeId: string;
  readonly employeeName: string;
  readonly positionId: string;
  readonly positionName: string;
  readonly shiftStartsAt: string; // ISO-8601 UTC
  readonly shiftEndsAt: string; // ISO-8601 UTC
  readonly isStarted: boolean;
  readonly requiresRegularization: boolean;
  readonly actionRequired: 'INFORMATIVE_AUDIT_STARTED_SHIFT' | 'SUBSTITUTION_OR_RENEWAL_REQUIRED' | string;
  readonly violationCode: 'CERTIFICATION_MISSING' | 'CERTIFICATION_NOT_YET_VALID' | 'CERTIFICATION_EXPIRED' | string;
  readonly certificationId: string;
  readonly certificationCode: string;
}

/**
 * Reporte de impacto de cumplimiento tras mutaciones administrativas.
 */
export interface ComplianceImpact {
  readonly hasAffectedPublishedShifts: boolean;
  readonly affectedPublishedShiftsCount: number;
  readonly affectedSchedules: AffectedPublishedShiftDetail[];
}

/**
 * Consulta de regularizaciones pendientes para el supervisor o administrador.
 */
export interface PendingRegularizationsResponse {
  readonly totalPending: number;
  readonly items: AffectedPublishedShiftDetail[];
}

/**
 * Certificación dentro del catálogo corporativo de la organización.
 */
export interface CertificationResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly code: string;
  readonly name: string;
  readonly description?: string | null;
  readonly isActive: boolean;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly complianceImpact?: ComplianceImpact | null;
}

/**
 * Petición para dar de alta una nueva certificación en el catálogo.
 */
export interface CreateCertificationRequest {
  readonly code: string;
  readonly name: string;
  readonly description?: string | null;
}

/**
 * Petición para actualizar nombre y descripción de una certificación.
 */
export interface UpdateCertificationRequest {
  readonly name: string;
  readonly description?: string | null;
  readonly expectedLockVersion: number;
}

/**
 * Petición para cambiar el estado de activación de una certificación.
 */
export interface ChangeCertificationStatusRequest {
  readonly isActive: boolean;
  readonly expectedLockVersion: number;
}

/**
 * Requisito individual obligatorio de un puesto de trabajo.
 */
export interface PositionRequirementItemResponse {
  readonly certificationId: string;
  readonly certificationCode: string;
  readonly certificationName: string;
  readonly certificationActive: boolean;
  readonly requiredAt: string;
}

/**
 * Conjunto de requisitos de certificación asociados a un puesto.
 */
export interface PositionCertificationRequirementsResponse {
  readonly positionId: string;
  readonly requirements: PositionRequirementItemResponse[];
  readonly lockVersion: number;
  readonly complianceImpact?: ComplianceImpact | null;
}

/**
 * Petición para reemplazar el conjunto de requisitos de un puesto.
 */
export interface ReplacePositionRequirementsRequest {
  readonly certificationIds: string[];
  readonly expectedLockVersion: number;
}

/**
 * Acreditación personal otorgada a un colaborador.
 */
export interface EmployeeCertificationResponse {
  readonly id: string;
  readonly organizationId: string;
  readonly employeeId: string;
  readonly certificationId: string;
  readonly certificationCode: string;
  readonly certificationName: string;
  readonly validFrom: string; // YYYY-MM-DD
  readonly validUntil?: string | null; // YYYY-MM-DD o null si es indefinida
  readonly status: 'ACTIVE' | 'REVOKED';
  readonly revokedAt?: string | null;
  readonly revokedByUserId?: string | null;
  readonly revocationReason?: string | null;
  readonly lockVersion: number;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly complianceImpact?: ComplianceImpact | null;
}

/**
 * Petición para registrar una nueva acreditación para un colaborador.
 */
export interface GrantEmployeeCertificationRequest {
  readonly certificationId: string;
  readonly validFrom: string; // YYYY-MM-DD
  readonly validUntil?: string | null; // YYYY-MM-DD
}

/**
 * Petición para modificar vigencia de una acreditación.
 */
export interface UpdateEmployeeCertificationValidityRequest {
  readonly validFrom: string; // YYYY-MM-DD
  readonly validUntil?: string | null; // YYYY-MM-DD
  readonly expectedLockVersion: number;
}

/**
 * Petición para revocar formalmente una acreditación.
 */
export interface RevokeEmployeeCertificationRequest {
  readonly reason: string;
  readonly expectedLockVersion: number;
}
