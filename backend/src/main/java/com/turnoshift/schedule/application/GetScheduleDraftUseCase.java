package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para la consulta detallada de un borrador de horario.
 */
@Service
public class GetScheduleDraftUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;

    public GetScheduleDraftUseCase(ScheduleDraftRepository draftRepository, ScheduleRepository scheduleRepository) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public ScheduleDraftView execute(UUID organizationId, UUID draftId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");

        ScheduleDraft draft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftId));

        Schedule schedule = scheduleRepository.findById(organizationId, draft.scheduleId())
                .orElseThrow(() -> new ScheduleDomainException("Horario asociado no encontrado: " + draft.scheduleId()));

        boolean isOutdated = draft.basePublicationId() != null
                && !Objects.equals(draft.basePublicationId(), schedule.currentPublicationId());

        return ScheduleDraftView.from(draft, isOutdated);
    }
}
