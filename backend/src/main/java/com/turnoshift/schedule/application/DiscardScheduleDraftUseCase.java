package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para descartar un borrador de planificación semanal.
 */
@Service
public class DiscardScheduleDraftUseCase {

    private final ScheduleDraftRepository draftRepository;

    public DiscardScheduleDraftUseCase(ScheduleDraftRepository draftRepository) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID draftId,
            UUID actorUserId,
            long expectedDraftLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        ScheduleDraft draft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftId));

        if (!draft.isEditable()) {
            throw new DraftNotEditableException(
                    "Solo se pueden descartar borradores en estado BORRADOR. Estado actual: " + draft.status()
            );
        }

        draftRepository.updateDraftStatus(organizationId, draftId, DraftStatus.DESCARTADO, null, expectedDraftLockVersion);

        ScheduleDraft discardedDraft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado tras descarte"));

        return ScheduleDraftView.from(discardedDraft, false);
    }
}
