package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Caso de uso para previsualizar la publicación de un borrador semanal,
 * emitiendo el diagnóstico integral junto con las huellas criptográficas hex (validationFingerprint y warningFingerprints).
 */
@Service
public class PreviewSchedulePublicationUseCase {

    private final ValidateScheduleDraftUseCase validateScheduleDraftUseCase;

    public PreviewSchedulePublicationUseCase(ValidateScheduleDraftUseCase validateScheduleDraftUseCase) {
        this.validateScheduleDraftUseCase = Objects.requireNonNull(validateScheduleDraftUseCase, "validateScheduleDraftUseCase no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public ScheduleValidationResult execute(UUID organizationId, UUID draftId) {
        return execute(organizationId, draftId, Set.of(), true);
    }

    @Transactional(readOnly = true)
    public ScheduleValidationResult execute(
            UUID organizationId,
            UUID draftId,
            Set<UUID> actorAuthorizedSiteIds,
            boolean actorHasGlobalAccess
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");

        return validateScheduleDraftUseCase.execute(organizationId, draftId, actorAuthorizedSiteIds, actorHasGlobalAccess);
    }
}
