package com.turnoshift.rotation.domain;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.ValidationContext;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Motor determinista de proyección temporal para ciclos rotativos (Bloque 6).
 *
 * <p>Responsabilidades:
 * <ul>
 *   <li>Conversión de días abstractos a turnos concretos (DraftAssignment) en la zona horaria oficial.</li>
 *   <li>Soporte de turnos nocturnos con cruce de medianoche (endDayOffset = 1).</li>
 *   <li>Reconstrucción fiel de pausas relativas intrajornada (PlannedBreak).</li>
 *   <li>Detección estricta de conflictos por transiciones horarias (DST: adelantos/retrasos o pausas desbordadas).</li>
 *   <li>Generación de propuesta en memoria con política PRESERVE_EXISTING (conservación incondicional de turnos existentes).</li>
 *   <li>Integración con ScheduleValidationEngine para emitir diagnósticos de validación deterministas.</li>
 * </ul>
 */
public final class RotationProjectionEngine {

    private RotationProjectionEngine() {
    }

    /**
     * Proyecta un día específico del patrón para un colaborador en una fecha civil y zona horaria.
     * Retorna Optional.empty() si el día no es laborable (REST) o la fecha no está cubierta por la vigencia.
     */
    public static Optional<DraftAssignment> projectSingleDay(
            UUID draftId,
            UUID scheduleId,
            EmployeeRotationSubscription subscription,
            RotationPattern pattern,
            LocalDate targetDate,
            ZoneId orgZone,
            Instant now,
            UUID fallbackPositionId
    ) {
        Objects.requireNonNull(subscription, "subscription no puede ser nulo");
        Objects.requireNonNull(pattern, "pattern no puede ser nulo");
        Objects.requireNonNull(targetDate, "targetDate no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        Optional<RotationPatternDay> dayOpt = RotationCycleCalculator.calculateDay(subscription, pattern, targetDate);
        if (dayOpt.isEmpty()) {
            return Optional.empty();
        }

        RotationPatternDay day = dayOpt.get();
        if (!day.isWorkDay()) {
            return Optional.empty();
        }

        LocalDate targetDateStart = targetDate;
        LocalDate targetDateEnd = targetDate.plusDays(day.endDayOffset());

        LocalDateTime targetLdtStart = LocalDateTime.of(targetDateStart, day.startTime());
        LocalDateTime targetLdtEnd = LocalDateTime.of(targetDateEnd, day.endTime());

        ZoneRules rules = orgZone.getRules();

        // 1. Comprobación estricta de transiciones de horario de verano (DST)
        List<ZoneOffset> startOffsets = rules.getValidOffsets(targetLdtStart);
        if (startOffsets.isEmpty()) {
            throw new TimezoneTransitionConflictException(
                    "La hora local de inicio " + targetLdtStart + " no existe en la zona horaria " +
                    orgZone + " debido a un cambio de horario de verano (adelanto de hora)."
            );
        }
        if (startOffsets.size() > 1) {
            throw new TimezoneTransitionConflictException(
                    "La hora local de inicio " + targetLdtStart + " es ambigua en la zona horaria " +
                    orgZone + " debido a un cambio de horario de verano (retraso de hora)."
            );
        }

        List<ZoneOffset> endOffsets = rules.getValidOffsets(targetLdtEnd);
        if (endOffsets.isEmpty()) {
            throw new TimezoneTransitionConflictException(
                    "La hora local de fin " + targetLdtEnd + " no existe en la zona horaria " +
                    orgZone + " debido a un cambio de horario de verano (adelanto de hora)."
            );
        }
        if (endOffsets.size() > 1) {
            throw new TimezoneTransitionConflictException(
                    "La hora local de fin " + targetLdtEnd + " es ambigua en la zona horaria " +
                    orgZone + " debido a un cambio de horario de verano (retraso de hora)."
            );
        }

        Instant startsAt = targetLdtStart.toInstant(startOffsets.get(0));
        Instant endsAt = targetLdtEnd.toInstant(endOffsets.get(0));
        ShiftInterval interval = ShiftInterval.of(startsAt, endsAt);

        // 2. Reconstrucción y confinamiento de pausas planificadas
        List<PlannedBreak> projectedBreaks = new ArrayList<>();
        if (day.breaks() != null && !day.breaks().isEmpty()) {
            for (RotationPatternDayBreak b : day.breaks()) {
                Instant breakStart = startsAt.plus(Duration.ofMinutes(b.startOffsetMinutes()));
                Instant breakEnd = breakStart.plus(Duration.ofMinutes(b.durationMinutes()));

                if (breakStart.isBefore(startsAt) || breakEnd.isAfter(endsAt)) {
                    throw new TimezoneTransitionConflictException(
                            "La pausa planificada '" + b.breakType() + "' (inicio +" + b.startOffsetMinutes() +
                            "m, duración " + b.durationMinutes() + "m) queda fuera del intervalo del turno destino [" +
                            startsAt + " - " + endsAt + "] debido a la duración física del turno en la zona horaria."
                    );
                }

                projectedBreaks.add(new PlannedBreak(
                        UUID.randomUUID(),
                        b.breakType(),
                        breakStart,
                        breakEnd,
                        b.isComputable(),
                        b.reducesCoverage()
                ));
            }

            // Comprobación de no solapamiento entre pausas reconstruidas
            for (int i = 0; i < projectedBreaks.size(); i++) {
                PlannedBreak b1 = projectedBreaks.get(i);
                for (int j = i + 1; j < projectedBreaks.size(); j++) {
                    PlannedBreak b2 = projectedBreaks.get(j);
                    if (b1.overlaps(b2)) {
                        throw new RotationDomainException(
                                "Las pausas planificadas reconstruidas del patrón para el turno destino se solapan entre sí."
                        );
                    }
                }
            }
        }

        // 3. Resolución de puesto de trabajo
        UUID effectivePositionId = subscription.customPositionId() != null
                ? subscription.customPositionId()
                : (day.positionId() != null ? day.positionId() : fallbackPositionId);

        if (effectivePositionId == null) {
            throw new InvalidRotationSubscriptionException(
                    "No se pudo determinar el puesto de trabajo para el turno del colaborador " + subscription.employeeId()
            );
        }

        DraftAssignment draftAssignment = new DraftAssignment(
                UUID.randomUUID(),
                subscription.organizationId(),
                scheduleId,
                draftId,
                null,
                null,
                subscription.employeeId(),
                effectivePositionId,
                interval,
                now,
                now,
                projectedBreaks
        );

        return Optional.of(draftAssignment);
    }

    /**
     * Genera en memoria la propuesta semanal completa aplicando la estrategia no destructiva PRESERVE_EXISTING.
     * Conserva todos los turnos preexistentes en el borrador y valida deterministamente el resultado combinado.
     *
     * @param siteId              Sede operativa de la propuesta.
     * @param scheduleId          Identificador del cuadrante semanal.
     * @param draftId             Identificador del borrador en memoria.
     * @param weekStart           Lunes de inicio de la semana de planificación.
     * @param orgZone             Zona horaria corporativa de la organización.
     * @param subscriptions       Lista de suscripciones activas de colaboradores para la sede.
     * @param patternsById        Mapa de patrones de rotación indexados por ID.
     * @param existingAssignments Asignaciones preexistentes en el borrador (manuales, copiadas o previas).
     * @param validationContext   Contexto operativo para la validación determinista.
     * @param now                 Instante actual del sistema.
     * @return RotationProposal con asignaciones preservadas, nuevas proyectadas y resultado de validación.
     */
    public static RotationProposal generateProposal(
            UUID siteId,
            UUID scheduleId,
            UUID draftId,
            LocalDate weekStart,
            ZoneId orgZone,
            List<EmployeeRotationSubscription> subscriptions,
            Map<UUID, RotationPattern> patternsById,
            List<DraftAssignment> existingAssignments,
            ValidationContext validationContext,
            Instant now
    ) {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");
        Objects.requireNonNull(patternsById, "patternsById no puede ser nulo");
        Objects.requireNonNull(validationContext, "validationContext no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("weekStart debe ser obligatoriamente lunes. Recibido: " + weekStart);
        }

        List<DraftAssignment> existing = existingAssignments == null ? List.of() : List.copyOf(existingAssignments);
        List<EmployeeRotationSubscription> subs = subscriptions == null ? List.of() : List.copyOf(subscriptions);

        // Mapear celdas ocupadas en el borrador por (employeeId, targetDateLocal)
        // PRESERVE_EXISTING: Si el colaborador ya tiene turno en esa fecha civil, no se proyecta turno del ciclo
        Set<String> occupiedCells = new HashSet<>();
        for (DraftAssignment ea : existing) {
            LocalDate shiftLocalDate = ea.startsAt().atZone(orgZone).toLocalDate();
            occupiedCells.add(ea.employeeId() + ":" + shiftLocalDate);
        }

        List<DraftAssignment> newlyProjected = new ArrayList<>();

        // Proyectar para los 7 días de la semana (Lunes a Domingo)
        for (int dayOffset = 0; dayOffset < 7; dayOffset++) {
            LocalDate targetDate = weekStart.plusDays(dayOffset);

            for (EmployeeRotationSubscription sub : subs) {
                if (!sub.isActive() || !sub.siteId().equals(siteId)) {
                    continue;
                }

                String cellKey = sub.employeeId() + ":" + targetDate;
                if (occupiedCells.contains(cellKey)) {
                    // Celda ya ocupada: PRESERVE_EXISTING respeta el turno preexistente
                    continue;
                }

                RotationPattern pattern = patternsById.get(sub.patternId());
                if (pattern == null || !pattern.isActive()) {
                    continue;
                }

                sub.validateAgainstPattern(pattern);

                UUID fallbackPosId = null;
                if (validationContext.employeeSnapshots() != null) {
                    EmployeeSnapshot empSnapshot = validationContext.employeeSnapshots().get(sub.employeeId());
                    if (empSnapshot != null) {
                        fallbackPosId = empSnapshot.currentPositionId();
                    }
                }

                Optional<DraftAssignment> projectedOpt = projectSingleDay(
                        draftId,
                        scheduleId,
                        sub,
                        pattern,
                        targetDate,
                        orgZone,
                        now,
                        fallbackPosId
                );

                if (projectedOpt.isPresent()) {
                    newlyProjected.add(projectedOpt.get());
                    occupiedCells.add(cellKey);
                }
            }
        }

        // Combinar preservados y nuevos
        List<DraftAssignment> combined = new ArrayList<>(existing);
        combined.addAll(newlyProjected);

        // Ejecutar validación determinista integral
        ScheduleValidationResult validationResult = ScheduleValidationEngine.validate(validationContext, combined);

        return new RotationProposal(
                siteId,
                weekStart,
                existing.size(),
                newlyProjected.size(),
                newlyProjected,
                combined,
                validationResult
        );
    }
}
