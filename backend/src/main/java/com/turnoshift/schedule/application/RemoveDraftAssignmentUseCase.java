package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftAssignmentNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.PastShiftModificationProhibitedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para eliminar una línea de asignación de un borrador semanal.
 */
@Service
public class RemoveDraftAssignmentUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final Clock clock;

    public RemoveDraftAssignmentUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            Clock clock
    ) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID draftId,
            UUID draftAssignmentId,
            UUID actorUserId,
            long expectedDraftLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(draftAssignmentId, "draftAssignmentId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        ScheduleDraft draft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftId));

        if (!draft.isEditable()) {
            throw new DraftNotEditableException("El borrador no está en estado editable: " + draft.status());
        }

        DraftAssignment existing = draft.assignments().stream()
                .filter(a -> a.id().equals(draftAssignmentId))
                .findFirst()
                .orElseThrow(() -> new DraftAssignmentNotFoundException("Línea de asignación no encontrada: " + draftAssignmentId));

        Instant now = clock.instant();
        if (existing.assignmentId() != null && !existing.startsAt().isAfter(now)) {
            throw new PastShiftModificationProhibitedException("No se pueden eliminar turnos publicados cuyo horario ya ha comenzado");
        }

        draftRepository.deleteAssignment(organizationId, draftId, draftAssignmentId, expectedDraftLockVersion);

        ScheduleDraft updatedDraft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado tras eliminación"));
        Schedule schedule = scheduleRepository.findById(organizationId, updatedDraft.scheduleId())
                .orElseThrow(() -> new ScheduleDomainException("Horario asociado no encontrado: " + updatedDraft.scheduleId()));
        boolean isOutdated = updatedDraft.basePublicationId() != null
                && !Objects.equals(updatedDraft.basePublicationId(), schedule.currentPublicationId());

        return ScheduleDraftView.from(updatedDraft, isOutdated);
    }
}
