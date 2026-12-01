package com.turnoshift.certification.domain;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Entidad de dominio inmutable que representa una certificación o habilitación formal
 * dentro del catálogo maestro de una organización.
 */
public record Certification(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        String description,
        boolean isActive,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9-_]+$");
    private static final int CODE_MIN_LENGTH = 2;
    private static final int CODE_MAX_LENGTH = 32;
    private static final int NAME_MIN_LENGTH = 3;
    private static final int NAME_MAX_LENGTH = 100;
    private static final int DESCRIPTION_MAX_LENGTH = 500;

    public static Certification create(
            UUID organizationId,
            String rawCode,
            String rawName,
            String rawDescription,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String normalizedCode = validateAndNormalizeCode(rawCode);
        String normalizedName = validateAndNormalizeName(rawName);
        String normalizedDescription = normalizeDescription(rawDescription);

        return new Certification(
                UUID.randomUUID(),
                organizationId,
                normalizedCode,
                normalizedName,
                normalizedDescription,
                true,
                0L,
                now,
                now
        );
    }

    public static Certification reconstruct(
            UUID id,
            UUID organizationId,
            String code,
            String name,
            String description,
            boolean isActive,
            long lockVersion,
            Instant createdAt,
            Instant updatedAt
    ) {
        return new Certification(
                Objects.requireNonNull(id, "id no puede ser nulo"),
                Objects.requireNonNull(organizationId, "organizationId no puede ser nulo"),
                Objects.requireNonNull(code, "code no puede ser nulo"),
                Objects.requireNonNull(name, "name no puede ser nulo"),
                description,
                isActive,
                lockVersion,
                Objects.requireNonNull(createdAt, "createdAt no puede ser nulo"),
                Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo")
        );
    }

    public Certification update(String newName, String newDescription, Instant now) {
        Objects.requireNonNull(now, "now no puede ser nulo");
        String trimmedName = validateAndNormalizeName(newName);
        String trimmedDescription = normalizeDescription(newDescription);

        return new Certification(
                this.id,
                this.organizationId,
                this.code,
                trimmedName,
                trimmedDescription,
                this.isActive,
                this.lockVersion + 1,
                this.createdAt,
                now
        );
    }

    public Certification changeStatus(boolean desiredActive, Instant now) {
        Objects.requireNonNull(now, "now no puede ser nulo");

        return new Certification(
                this.id,
                this.organizationId,
                this.code,
                this.name,
                this.description,
                desiredActive,
                this.lockVersion + 1,
                this.createdAt,
                now
        );
    }

    public static String validateAndNormalizeCode(String rawCode) {
        if (rawCode == null) {
            throw new InvalidCertificationDataException("El código de certificación no puede ser nulo");
        }
        String trimmed = rawCode.trim();
        if (trimmed.length() < CODE_MIN_LENGTH || trimmed.length() > CODE_MAX_LENGTH) {
            throw new InvalidCertificationDataException(
                    "El código de certificación debe tener entre " + CODE_MIN_LENGTH + " y " + CODE_MAX_LENGTH + " caracteres"
            );
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(upper).matches()) {
            throw new InvalidCertificationDataException(
                    "El código de certificación solo puede contener letras mayúsculas, números, guiones y guiones bajos"
            );
        }
        return upper;
    }

    public static String validateAndNormalizeName(String rawName) {
        if (rawName == null) {
            throw new InvalidCertificationDataException("El nombre de la certificación no puede ser nulo");
        }
        String trimmed = rawName.trim();
        if (trimmed.length() < NAME_MIN_LENGTH || trimmed.length() > NAME_MAX_LENGTH) {
            throw new InvalidCertificationDataException(
                    "El nombre de la certificación debe tener entre " + NAME_MIN_LENGTH + " y " + NAME_MAX_LENGTH + " caracteres"
            );
        }
        return trimmed;
    }

    public static String normalizeDescription(String rawDescription) {
        if (rawDescription == null) {
            return null;
        }
        String trimmed = rawDescription.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > DESCRIPTION_MAX_LENGTH) {
            throw new InvalidCertificationDataException(
                    "La descripción de la certificación no puede superar los " + DESCRIPTION_MAX_LENGTH + " caracteres"
            );
        }
        return trimmed;
    }
}
