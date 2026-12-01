package com.turnoshift.schedule.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Comando de aplicación para solicitar la publicación atómica de un borrador semanal.
 */
public record PublishScheduleCommand(
        UUID organizationId,
        UUID draftId,
        UUID actorUserId,
        long expectedDraftLockVersion,
        String validationFingerprint,
        boolean confirmEmptySchedule,
        Set<String> acknowledgedWarningFingerprints,
        String reason,
        UUID correlationId,
        Set<UUID> actorAuthorizedSiteIds,
        boolean actorHasGlobalAccess
) {
    public PublishScheduleCommand(
            UUID organizationId,
            UUID draftId,
            UUID actorUserId,
            long expectedDraftLockVersion,
            String validationFingerprint,
            boolean confirmEmptySchedule,
            Set<String> acknowledgedWarningFingerprints,
            String reason,
            UUID correlationId
    ) {
        this(
                organizationId,
                draftId,
                actorUserId,
                expectedDraftLockVersion,
                validationFingerprint,
                confirmEmptySchedule,
                acknowledgedWarningFingerprints,
                reason,
                correlationId,
                Set.of(),
                true
        );
    }

    public PublishScheduleCommand {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(validationFingerprint, "validationFingerprint no puede ser nulo");
        acknowledgedWarningFingerprints = acknowledgedWarningFingerprints == null ? Set.of() : Set.copyOf(acknowledgedWarningFingerprints);
        actorAuthorizedSiteIds = actorAuthorizedSiteIds == null ? Set.of() : Set.copyOf(actorAuthorizedSiteIds);
    }
}
