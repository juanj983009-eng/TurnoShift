package com.turnoshift.certification.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio inmutable que representa la acreditación de una certificación
 * otorgada a un colaborador con sus fechas de vigencia y estado administrativo.
 */
public record EmployeeCertification(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        UUID certificationId,
        LocalDate validFrom,
        LocalDate validUntil,
        EmployeeCertificationStatus status,
        Instant revokedAt,
        UUID revokedByUserId,
        String revocationReason,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {

    public EmployeeCertification {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (validUntil != null && validUntil.isBefore(validFrom)) {
            throw new InvalidEmployeeCertificationDataException(
                    "La fecha de fin de vigencia (" + validUntil + ") no puede ser anterior a la fecha de inicio (" + validFrom + ")"
            );
        }

        if (status == EmployeeCertificationStatus.ACTIVE) {
            if (revokedAt != null || revokedByUserId != null) {
                throw new InvalidEmployeeCertificationDataException(
                        "Una acreditación activa no puede tener datos de revocación"
                );
            }
        } else if (status == EmployeeCertificationStatus.REVOKED) {
            if (revokedAt == null || revokedByUserId == null) {
                throw new InvalidEmployeeCertificationDataException(
                        "Una acreditación revocada debe registrar fecha y usuario de revocación"
                );
            }
        }

        if (revocationReason != null && revocationReason.length() > 255) {
            throw new InvalidEmployeeCertificationDataException(
                    "El motivo de revocación no puede superar los 255 caracteres"
            );
        }

        if (lockVersion < 0) {
            throw new InvalidEmployeeCertificationDataException("lockVersion no puede ser negativo");
        }
    }

    public static EmployeeCertification grant(
            UUID organizationId,
            UUID employeeId,
            UUID certificationId,
            LocalDate validFrom,
            LocalDate validUntil,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        return new EmployeeCertification(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                certificationId,
                validFrom,
                validUntil,
                EmployeeCertificationStatus.ACTIVE,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }

    public static EmployeeCertification reconstruct(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID certificationId,
            LocalDate validFrom,
            LocalDate validUntil,
            EmployeeCertificationStatus status,
            Instant revokedAt,
            UUID revokedByUserId,
            String revocationReason,
            long lockVersion,
            Instant createdAt,
            Instant updatedAt
    ) {
        return new EmployeeCertification(
                id,
                organizationId,
                employeeId,
                certificationId,
                validFrom,
                validUntil,
                status,
                revokedAt,
                revokedByUserId,
                revocationReason,
                lockVersion,
                createdAt,
                updatedAt
        );
    }

    public EmployeeCertification updateValidity(
            LocalDate newValidFrom,
            LocalDate newValidUntil,
            Instant now
    ) {
        Objects.requireNonNull(newValidFrom, "newValidFrom no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (this.status == EmployeeCertificationStatus.REVOKED) {
            throw new EmployeeCertificationRevokedException(this.id);
        }

        return new EmployeeCertification(
                this.id,
                this.organizationId,
                this.employeeId,
                this.certificationId,
                newValidFrom,
                newValidUntil,
                this.status,
                null,
                null,
                null,
                this.lockVersion + 1,
                this.createdAt,
                now
        );
    }

    public EmployeeCertification revoke(
            UUID revokedByUserId,
            String reason,
            Instant now
    ) {
        Objects.requireNonNull(revokedByUserId, "revokedByUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (this.status == EmployeeCertificationStatus.REVOKED) {
            throw new EmployeeCertificationRevokedException(this.id);
        }

        if (reason == null || reason.trim().isEmpty()) {
            throw new InvalidEmployeeCertificationDataException("El motivo de revocación es obligatorio");
        }

        String trimmedReason = reason.trim();

        return new EmployeeCertification(
                this.id,
                this.organizationId,
                this.employeeId,
                this.certificationId,
                this.validFrom,
                this.validUntil,
                EmployeeCertificationStatus.REVOKED,
                now,
                revokedByUserId,
                trimmedReason,
                this.lockVersion + 1,
                this.createdAt,
                now
        );
    }

    public boolean isActive() {
        return this.status == EmployeeCertificationStatus.ACTIVE;
    }

    public boolean isRevoked() {
        return this.status == EmployeeCertificationStatus.REVOKED;
    }

    public boolean isTemporallyValidOn(LocalDate date) {
        if (date == null || !isActive()) {
            return false;
        }
        boolean afterOrAtStart = !date.isBefore(validFrom);
        boolean beforeOrAtEnd = validUntil == null || !date.isAfter(validUntil);
        return afterOrAtStart && beforeOrAtEnd;
    }

    public boolean coversInterval(Instant startsAt, Instant endsAt, ZoneId orgZone) {
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");

        if (!isActive()) {
            return false;
        }

        Instant tFrom = validFrom.atStartOfDay(orgZone).toInstant();
        Instant tUntilExclusive = validUntil != null
                ? validUntil.plusDays(1).atStartOfDay(orgZone).toInstant()
                : null;

        boolean startCovered = !startsAt.isBefore(tFrom);
        boolean endCovered = tUntilExclusive == null || !endsAt.isAfter(tUntilExclusive);

        return startCovered && endCovered;
    }
}
