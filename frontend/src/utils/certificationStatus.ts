/**
 * TurnoShift — Certification & Accreditation Status Utilities
 * Cálculo temporal puro del estado y semáforo de acreditaciones (Bloque 2).
 * Distingue estado administrativo (ACTIVE / REVOKED) de vigencia temporal.
 */

export type AccreditationStatusKind = 'VALID' | 'EXPIRING_SOON' | 'FUTURE' | 'EXPIRED' | 'REVOKED';

export interface AccreditationStatusInfo {
  readonly kind: AccreditationStatusKind;
  readonly label: string;
  readonly badgeClass: string;
  readonly description: string;
  readonly daysUntilExpiry?: number;
}

/**
 * Evalúa el estado visual y semáforo de una acreditación.
 * Umbral de advertencia para "Próximo a Vencer": 30 días de calendario (Documento 38, decisión 3).
 *
 * @param status Estado administrativo ('ACTIVE' | 'REVOKED')
 * @param validFrom Fecha inicio de vigencia (YYYY-MM-DD)
 * @param validUntil Fecha fin opcional (YYYY-MM-DD)
 * @param referenceDateStr Fecha de corte actual (YYYY-MM-DD, por defecto hoy en hora local)
 */
export function getAccreditationStatus(
  status: 'ACTIVE' | 'REVOKED',
  validFrom: string,
  validUntil: string | null | undefined,
  referenceDateStr: string = new Date().toISOString().substring(0, 10)
): AccreditationStatusInfo {
  if (status === 'REVOKED') {
    return {
      kind: 'REVOKED',
      label: 'Revocada',
      badgeClass: 'badge-revoked',
      description: 'Acreditación revocada administrativamente'
    };
  }

  // Vigencia futura (renovación registrada por adelantado)
  if (validFrom > referenceDateStr) {
    return {
      kind: 'FUTURE',
      label: 'Vigencia futura',
      badgeClass: 'badge-future',
      description: `Inicia su vigencia el ${formatDateString(validFrom)}`
    };
  }

  // Vencida
  if (validUntil && validUntil < referenceDateStr) {
    return {
      kind: 'EXPIRED',
      label: 'Vencida',
      badgeClass: 'badge-expired',
      description: `Venció el ${formatDateString(validUntil)}`
    };
  }

  // Próxima a vencer (<= 30 días de calendario)
  if (validUntil) {
    const today = new Date(referenceDateStr + 'T00:00:00Z');
    const expiry = new Date(validUntil + 'T00:00:00Z');
    const diffMs = expiry.getTime() - today.getTime();
    const diffDays = Math.ceil(diffMs / (1000 * 60 * 60 * 24));

    if (diffDays >= 0 && diffDays <= 30) {
      return {
        kind: 'EXPIRING_SOON',
        label: diffDays === 0 ? 'Vence hoy' : `Vence en ${diffDays}d`,
        badgeClass: 'badge-warning',
        description: `Vence el ${formatDateString(validUntil)} (${diffDays} días restantes)`,
        daysUntilExpiry: diffDays
      };
    }
  }

  // Vigente activa
  return {
    kind: 'VALID',
    label: validUntil ? 'Vigente' : 'Vigente (indefinida)',
    badgeClass: 'badge-valid',
    description: validUntil ? `Vigente hasta ${formatDateString(validUntil)}` : 'Vigencia permanente'
  };
}

function formatDateString(isoDate: string): string {
  if (!isoDate || isoDate.length < 10) return isoDate;
  const parts = isoDate.substring(0, 10).split('-');
  if (parts.length !== 3) return isoDate;
  const [year, month, day] = parts;
  return `${day}/${month}/${year}`;
}
