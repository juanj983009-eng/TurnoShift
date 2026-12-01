package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import com.turnoshift.schedule.domain.ports.AssignmentOutsideWeekException;
import com.turnoshift.schedule.domain.ports.DraftAssignmentNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.PastShiftModificationProhibitedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso para modificar una línea de asignación existente dentro de un borrador semanal.
 */
@Service
public class UpdateDraftAssignmentUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;
    private final OrganizationBreakTypeRepository breakTypeRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public UpdateDraftAssignmentUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock,
            OrganizationBreakTypeRepository breakTypeRepository
    ) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.breakTypeRepository = breakTypeRepository;
    }

    public UpdateDraftAssignmentUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this(draftRepository, scheduleRepository, organizationConfigurationRepository, clock, null);
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID draftId,
            UUID draftAssignmentId,
            UUID actorUserId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            long expectedDraftLockVersion
    ) {
        return execute(organizationId, draftId, draftAssignmentId, actorUserId, employeeId, positionId, startsAt, endsAt, expectedDraftLockVersion, List.of());
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID draftId,
            UUID draftAssignmentId,
            UUID actorUserId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            long expectedDraftLockVersion,
            List<PlannedBreakDto> rawBreaks
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(draftAssignmentId, "draftAssignmentId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");

        ScheduleDraft draft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftId));

        if (!draft.isEditable()) {
            throw new DraftNotEditableException("El borrador no está en estado editable: " + draft.status());
        }

        DraftAssignment existing = draft.assignments().stream()
                .filter(a -> a.id().equals(draftAssignmentId))
                .findFirst()
                .orElseThrow(() -> new DraftAssignmentNotFoundException("Línea de asignación no encontrada: " + draftAssignmentId));

        Schedule schedule = scheduleRepository.findById(organizationId, draft.scheduleId())
                .orElseThrow(() -> new ScheduleDomainException("Horario asociado no encontrado: " + draft.scheduleId()));

        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());
        Instant weekStartInstant = schedule.weekStart().atStartOfDay(zoneId).toInstant();
        Instant weekEndInstant = schedule.weekStart().plusDays(7).atStartOfDay(zoneId).toInstant();

        if (startsAt.isBefore(weekStartInstant) || !startsAt.isBefore(weekEndInstant)) {
            throw new AssignmentOutsideWeekException("El horario de inicio debe pertenecer a la semana de planificación");
        }

        Instant now = clock.instant();
        if (existing.assignmentId() != null) {
            if (!existing.startsAt().isAfter(now)) {
                throw new PastShiftModificationProhibitedException("No se pueden modificar turnos publicados cuyo horario ya ha comenzado");
            }
        } else {
            if (!startsAt.isAfter(now)) {
                throw new PastShiftModificationProhibitedException("No se pueden modificar turnos para iniciar en el pasado");
            }
        }

        Map<UUID, PlannedBreak> existingBreaksById = existing.plannedBreaks().stream()
                .filter(b -> b.id() != null)
                .collect(Collectors.toMap(PlannedBreak::id, b -> b, (b1, b2) -> b1));

        List<PlannedBreak> resolvedBreaks = new ArrayList<>();
        if (rawBreaks != null && !rawBreaks.isEmpty()) {
            for (PlannedBreakDto dto : rawBreaks) {
                if (dto.breakStart() == null || dto.breakEnd() == null || dto.breakType() == null || dto.breakType().isBlank()) {
                    throw new ScheduleDomainException("Todos los campos de la pausa planificada son obligatorios");
                }
                if (!dto.breakStart().isBefore(dto.breakEnd())) {
                    throw new ScheduleDomainException("La hora de inicio de la pausa debe ser estrictamente anterior a la de fin");
                }
                if (dto.breakStart().isBefore(startsAt) || dto.breakEnd().isAfter(endsAt)) {
                    throw new ScheduleDomainException("La pausa planificada debe estar totalmente contenida dentro del turno");
                }

                String normalizedType = dto.breakType().trim().toUpperCase();
                PlannedBreak existingBreak = (dto.id() != null) ? existingBreaksById.get(dto.id()) : null;
                boolean isUnmodifiedCategory = existingBreak != null
                        && existingBreak.breakType().equalsIgnoreCase(normalizedType);

                boolean isComputable;
                boolean reducesCoverage;

                if (isUnmodifiedCategory) {
                    // Conserva el snapshot de las pausas existentes no modificadas en categoría,
                    // sin recalcular silenciosamente su computabilidad ni exigir que el tipo siga activo
                    isComputable = existingBreak.isComputable();
                    reducesCoverage = (dto.reducesCoverage() != null) ? dto.reducesCoverage() : existingBreak.reducesCoverage();
                } else {
                    // Pausa nueva o reclasificada: resolver atributos desde el catálogo autorizado
                    if (breakTypeRepository != null) {
                        OrganizationBreakType type = breakTypeRepository.findByCode(organizationId, normalizedType)
                                .orElseThrow(() -> new ScheduleDomainException("El tipo de pausa '" + dto.breakType() + "' no existe en la organización"));
                        if (!type.isActive()) {
                            throw new ScheduleDomainException("No se puede seleccionar el tipo de pausa inactivo: " + dto.breakType());
                        }
                        isComputable = type.isComputable();
                        reducesCoverage = (dto.reducesCoverage() != null) ? dto.reducesCoverage() : type.reducesCoverageDefault();
                    } else {
                        isComputable = Boolean.TRUE.equals(dto.isComputable());
                        reducesCoverage = dto.reducesCoverage() == null || dto.reducesCoverage();
                    }
                }

                resolvedBreaks.add(new PlannedBreak(
                        dto.id() != null ? dto.id() : UUID.randomUUID(),
                        normalizedType,
                        dto.breakStart(),
                        dto.breakEnd(),
                        isComputable,
                        reducesCoverage
                ));
            }

            for (int i = 0; i < resolvedBreaks.size(); i++) {
                PlannedBreak b1 = resolvedBreaks.get(i);
                for (int j = i + 1; j < resolvedBreaks.size(); j++) {
                    PlannedBreak b2 = resolvedBreaks.get(j);
                    if (b1.overlaps(b2)) {
                        throw new ScheduleDomainException("Las pausas planificadas dentro de un mismo turno no pueden solaparse entre sí");
                    }
                }
            }
        }

        ShiftInterval interval = ShiftInterval.of(startsAt, endsAt);
        DraftAssignment updatedAssignment = new DraftAssignment(
                existing.id(),
                organizationId,
                schedule.id(),
                draftId,
                existing.assignmentId(),
                existing.baseRevisionId(),
                employeeId,
                positionId,
                interval,
                existing.createdAt(),
                now,
                resolvedBreaks
        );

        draftRepository.updateAssignment(updatedAssignment, expectedDraftLockVersion);

        ScheduleDraft updatedDraft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado tras actualización"));
        boolean isOutdated = updatedDraft.basePublicationId() != null
                && !Objects.equals(updatedDraft.basePublicationId(), schedule.currentPublicationId());

        return ScheduleDraftView.from(updatedDraft, isOutdated);
    }
}
