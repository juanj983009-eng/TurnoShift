package com.turnoshift.assisted.domain;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.coverage.CoverageSegment;
import com.turnoshift.schedule.domain.coverage.IntervalCoverageCalculator;
import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Motor determinista y puro de asignación asistida de horarios (Bloque 7 - Entrega 7.2).
 *
 * <p>Responsabilidades:
 * <ul>
 *   <li>Cálculo exacto del déficit de dotación considerando turnos existentes y pausas (reducesCoverage=true).</li>
 *   <li>Síntesis de turnos respetando los límites de ShiftInterval (15 a 960 minutos).</li>
 *   <li>Tratamiento de microtramos (&lt; 15 min): reportados como pendientes sin inventar demanda ni extender turnos.</li>
 *   <li>Filtrado exhaustivo contra reglas duras: sede, puesto, certificaciones vigentes, ausencias, solapamientos y descanso continuo.</li>
 *   <li>Preservación estricta de privacidad en conflictos cross-site sin exposición de detalles ajenos.</li>
 *   <li>Scoring determinista multinivel: disponibilidad habitual (V21/V22), carga semanal acumulada y desempate estable.</li>
 *   <li>Propagación dinámica en memoria y recálculo continuo de cobertura para evitar doble conteo y auto-solapamientos.</li>
 * </ul>
 */
public final class AssistedScheduleAssignmentEngine {

    private AssistedScheduleAssignmentEngine() {
    }

    private record CandidateScore(
            UUID employeeId,
            String displayName,
            int p1, // Disponibilidad habitual: 2 = dentro de franja, 1 = neutral (sin franjas), 0 = fuera de franja
            int p2, // Carga semanal acumulada en minutos (menor es mejor)
            int p3, // Advertencia semanal RN-023: 1 = no excede, 0 = excede
            boolean preferenceMatched
    ) {}

    private record CandidateSelectionResult(
            CandidateScore selectedCandidate,
            List<DiscardedCandidate> discardedCandidates
    ) {
        boolean hasCandidate() {
            return selectedCandidate != null;
        }
    }

    private record EvaluatedShift(
            Instant startsAt,
            Instant endsAt,
            UUID siteId,
            String siteName
    ) {}

    /**
     * Genera deterministamente una propuesta de asignación asistida en memoria.
     *
     * @param siteId               Sede operativa de la planificación.
     * @param scheduleId           Identificador del cuadrante semanal.
     * @param draftId              Identificador del borrador editable.
     * @param weekStart            Lunes de inicio de la semana de planificación.
     * @param orgZone              Zona horaria oficial de la organización.
     * @param requirements         Requisitos de dotación por puesto y franja horaria.
     * @param existingAssignments  Asignaciones ya presentes en el borrador (manuales, rotaciones, plantillas).
     * @param validationContext    Contexto operativo inmutable con políticas, colaboradores, certificaciones y descansos.
     * @param weeklyAvailabilities Disponibilidad habitual recurrente declarada por colaborador (V21/V22).
     * @param now                  Instante UTC actual de ejecución.
     * @return AssistedAssignmentProposal con turnos propuestos, reporte de cobertura tramo a tramo y resultado de validación.
     */
    public static AssistedAssignmentProposal generateProposal(
            UUID siteId,
            UUID scheduleId,
            UUID draftId,
            LocalDate weekStart,
            ZoneId orgZone,
            List<StaffingRequirementWithPosition> requirements,
            List<DraftAssignment> existingAssignments,
            ValidationContext validationContext,
            Map<UUID, List<WeeklyAvailabilitySlot>> weeklyAvailabilities,
            Instant now
    ) {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");
        Objects.requireNonNull(validationContext, "validationContext no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        List<StaffingRequirementWithPosition> reqs = requirements == null ? List.of() : List.copyOf(requirements);
        List<DraftAssignment> initialAssignments = existingAssignments == null ? List.of() : List.copyOf(existingAssignments);
        Map<UUID, List<WeeklyAvailabilitySlot>> availabilities = weeklyAvailabilities == null ? Map.of() : Map.copyOf(weeklyAvailabilities);

        List<DraftAssignment> currentAssignments = new ArrayList<>(initialAssignments);
        List<DraftAssignment> newlyAssigned = new ArrayList<>();
        List<StaffingSegmentReport> segmentReports = new ArrayList<>();

        Map<UUID, String> employeeNames = new HashMap<>();
        if (validationContext.employeeSnapshots() != null) {
            validationContext.employeeSnapshots().forEach((id, snap) -> employeeNames.put(id, snap.displayName()));
        }

        // 1. Ordenación determinista de requisitos: Cronológico ASC -> Escasez de puesto ASC -> minEmployees DESC -> ID ASC
        List<StaffingRequirementWithPosition> sortedRequirements = new ArrayList<>(reqs);
        sortedRequirements.sort(Comparator
                .comparing((StaffingRequirementWithPosition r) -> r.requirement().requirementDate())
                .thenComparing(r -> r.requirement().startTime())
                .thenComparingInt(r -> calculatePositionScarcity(r.requirement().positionId(), validationContext))
                .thenComparing((StaffingRequirementWithPosition r) -> r.requirement().endTime())
                .thenComparing(r -> r.requirement().id())
        );

        // 2. Procesar cada requerimiento de dotación
        for (StaffingRequirementWithPosition reqWithPos : sortedRequirements) {
            StaffingRequirement req = reqWithPos.requirement();
            Instant windowStart = ZonedDateTime.of(req.requirementDate(), req.startTime(), orgZone).toInstant();
            Instant windowEnd = req.startTime().isBefore(req.endTime())
                    ? ZonedDateTime.of(req.requirementDate(), req.endTime(), orgZone).toInstant()
                    : ZonedDateTime.of(req.requirementDate().plusDays(1), req.endTime(), orgZone).toInstant();

            // Calcular cobertura inicial con únicamente los turnos preexistentes
            List<IntervalCoverageCalculator.ShiftPresence> initialPresences = collectPresences(initialAssignments, req.positionId(), employeeNames);
            List<CoverageSegment> initialSegments = IntervalCoverageCalculator.calculateSegments(windowStart, windowEnd, req.minEmployees(), initialPresences, orgZone);
            int initiallyCoveredCount = initialSegments.stream()
                    .mapToInt(CoverageSegment::plannedCount)
                    .min()
                    .orElse(0);
            initiallyCoveredCount = Math.min(initiallyCoveredCount, req.minEmployees());

            List<AssignedEmployeeSlot> assignedEmployees = new ArrayList<>();
            List<DiscardedCandidate> allDiscardedForRequirement = new ArrayList<>();
            Set<String> unfillableDeficits = new HashSet<>();

            // Bucle dinámico: recalcula el déficit restante tras cada propuesta
            while (true) {
                List<IntervalCoverageCalculator.ShiftPresence> currentPresences = collectPresences(currentAssignments, req.positionId(), employeeNames);
                List<CoverageSegment> segments = IntervalCoverageCalculator.calculateSegments(windowStart, windowEnd, req.minEmployees(), currentPresences, orgZone);

                CoverageSegment targetSegment = null;
                for (CoverageSegment seg : segments) {
                    String key = seg.startsAt() + "_" + seg.endsAt();
                    if (seg.deficit() > 0 && !unfillableDeficits.contains(key)) {
                        targetSegment = seg;
                        break;
                    }
                }

                if (targetSegment == null) {
                    break; // No hay más déficit o todos los tramos pendientes son inalcanzables
                }

                long durationMinutes = Duration.between(targetSegment.startsAt(), targetSegment.endsAt()).toMinutes();
                String segKey = targetSegment.startsAt() + "_" + targetSegment.endsAt();

                if (durationMinutes < ShiftInterval.MIN_DURATION_MINUTES) {
                    // Criterio Entrega 7.2: Si un déficit aislado dura menos de 15 minutos,
                    // se reporta como pendiente sin inventar demanda ni extender el turno artificialmente.
                    unfillableDeficits.add(segKey);
                    continue;
                }

                if (durationMinutes > ShiftInterval.MAX_DURATION_MINUTES) {
                    unfillableDeficits.add(segKey);
                    continue;
                }

                // Evaluar candidatos para el tramo deficitario real
                CandidateSelectionResult selection = findBestCandidate(
                        targetSegment.startsAt(),
                        targetSegment.endsAt(),
                        req.positionId(),
                        siteId,
                        currentAssignments,
                        validationContext,
                        availabilities,
                        orgZone
                );

                if (selection.hasCandidate()) {
                    CandidateScore winner = selection.selectedCandidate();
                    ShiftInterval interval = ShiftInterval.of(targetSegment.startsAt(), targetSegment.endsAt());
                    UUID stableAssignmentId = generateStableAssignmentId(draftId, winner.employeeId(), req.positionId(), interval);
                    DraftAssignment newShift = new DraftAssignment(
                            stableAssignmentId,
                            validationContext.organizationId(),
                            scheduleId,
                            draftId,
                            null,
                            null,
                            winner.employeeId(),
                            req.positionId(),
                            interval,
                            now,
                            now,
                            List.of(), // Turno sintetizado sin pausas por defecto
                            "ASSISTED"
                    );

                    currentAssignments.add(newShift);
                    newlyAssigned.add(newShift);

                    assignedEmployees.add(new AssignedEmployeeSlot(
                            winner.employeeId(),
                            winner.displayName(),
                            targetSegment.startsAt(),
                            targetSegment.endsAt(),
                            winner.preferenceMatched()
                    ));
                } else {
                    // Ningún colaborador apto: marcar tramo como no cubrible y documentar descartes
                    unfillableDeficits.add(segKey);
                    allDiscardedForRequirement.addAll(selection.discardedCandidates());
                }
            }

            // Calcular métricas finales de este requerimiento
            List<IntervalCoverageCalculator.ShiftPresence> finalPresences = collectPresences(currentAssignments, req.positionId(), employeeNames);
            List<CoverageSegment> finalSegments = IntervalCoverageCalculator.calculateSegments(windowStart, windowEnd, req.minEmployees(), finalPresences, orgZone);
            int finalCoveredCount = finalSegments.stream()
                    .mapToInt(CoverageSegment::plannedCount)
                    .min()
                    .orElse(0);
            finalCoveredCount = Math.min(finalCoveredCount, req.minEmployees());

            int assignedCount = assignedEmployees.size();
            int remainingDeficit = Math.max(0, req.minEmployees() - finalCoveredCount);

            SegmentCoverageStatus status;
            if (remainingDeficit == 0) {
                status = SegmentCoverageStatus.TOTALMENTE_CUBIERTO;
            } else if (finalCoveredCount > 0 || finalSegments.stream().anyMatch(s -> s.plannedCount() > 0)) {
                status = SegmentCoverageStatus.PARCIALMENTE_CUBIERTO;
            } else {
                status = SegmentCoverageStatus.DEFICIT_TOTAL;
            }

            // Si el requerimiento quedó totalmente cubierto, descartes es vacío.
            // Si quedaron plazas vacantes, documentar motivos de descarte desduplicados.
            List<DiscardedCandidate> reportedDiscards;
            if (remainingDeficit == 0) {
                reportedDiscards = List.of();
            } else {
                Map<UUID, DiscardedCandidate> dedup = new LinkedHashMap<>();
                for (DiscardedCandidate dc : allDiscardedForRequirement) {
                    dedup.putIfAbsent(dc.employeeId(), dc);
                }
                reportedDiscards = new ArrayList<>(dedup.values());
                reportedDiscards.sort(Comparator.comparing(DiscardedCandidate::displayName, String.CASE_INSENSITIVE_ORDER));
            }

            segmentReports.add(new StaffingSegmentReport(
                    req.id(),
                    req.positionId(),
                    reqWithPos.positionName() != null ? reqWithPos.positionName() : "Puesto",
                    req.requirementDate(),
                    req.startTime(),
                    req.endTime(),
                    req.minEmployees(),
                    initiallyCoveredCount,
                    assignedCount,
                    finalCoveredCount,
                    remainingDeficit,
                    status,
                    assignedEmployees,
                    reportedDiscards
            ));
        }

        // 3. Resumen global de la propuesta
        int totalRequirements = segmentReports.size();
        int totalRequiredSlots = segmentReports.stream().mapToInt(StaffingSegmentReport::requiredCount).sum();
        int initiallyCoveredSlots = segmentReports.stream().mapToInt(StaffingSegmentReport::initiallyCoveredCount).sum();
        int finalCoveredSlots = segmentReports.stream().mapToInt(StaffingSegmentReport::finalCoveredCount).sum();
        int remainingDeficitSlots = segmentReports.stream().mapToInt(StaffingSegmentReport::remainingDeficit).sum();

        AssistedAssignmentSummary summary = AssistedAssignmentSummary.of(
                totalRequirements,
                totalRequiredSlots,
                initiallyCoveredSlots,
                finalCoveredSlots,
                remainingDeficitSlots
        );

        AssistedAssignmentReport report = new AssistedAssignmentReport(
                draftId,
                siteId,
                weekStart,
                now,
                summary,
                segmentReports
        );

        // 4. Combinación no destructiva (PRESERVE_EXISTING) y validación determinista integral
        List<DraftAssignment> combinedAssignments = new ArrayList<>(initialAssignments);
        combinedAssignments.addAll(newlyAssigned);

        ScheduleValidationResult validationResult = ScheduleValidationEngine.validate(validationContext, combinedAssignments);

        return new AssistedAssignmentProposal(
                siteId,
                weekStart,
                initialAssignments.size(),
                newlyAssigned.size(),
                newlyAssigned,
                combinedAssignments,
                report,
                validationResult
        );
    }

    /**
     * Evalúa a todos los colaboradores de la organización frente a un tramo deficitario,
     * descartando a los no elegibles y seleccionando al mejor candidato según scoring determinista.
     */
    private static CandidateSelectionResult findBestCandidate(
            Instant shiftStart,
            Instant shiftEnd,
            UUID targetPositionId,
            UUID currentSiteId,
            List<DraftAssignment> currentAssignments,
            ValidationContext validationContext,
            Map<UUID, List<WeeklyAvailabilitySlot>> weeklyAvailabilities,
            ZoneId orgZone
    ) {
        List<CandidateScore> eligibleCandidates = new ArrayList<>();
        List<DiscardedCandidate> discardedCandidates = new ArrayList<>();

        List<UUID> sortedEmployeeIds = new ArrayList<>(validationContext.employeeSnapshots().keySet());
        sortedEmployeeIds.sort(UUID::compareTo); // Ordenación base determinista

        int shiftDurationMinutes = (int) Duration.between(shiftStart, shiftEnd).toMinutes();
        Integer minRestMinutes = validationContext.currentPolicy() != null ? validationContext.currentPolicy().minimumRestMinutes() : null;
        Integer weeklyWarningThreshold = validationContext.currentPolicy() != null ? validationContext.currentPolicy().weeklyWarningMinutes() : null;

        for (UUID empId : sortedEmployeeIds) {
            EmployeeSnapshot emp = validationContext.employeeSnapshots().get(empId);

            // 1. Empleado Activo
            if (emp == null || !emp.isActive()) {
                discardedCandidates.add(new DiscardedCandidate(
                        empId,
                        emp != null ? emp.displayName() : empId.toString(),
                        DiscardReason.EMPLOYEE_INACTIVE,
                        "El colaborador no se encuentra activo o no existe en la organización."
                ));
                continue;
            }

            // 2. Sede Autorizada
            if (emp.authorizedSiteIds() != null && !emp.authorizedSiteIds().isEmpty()
                    && !emp.authorizedSiteIds().contains(currentSiteId)) {
                discardedCandidates.add(new DiscardedCandidate(
                        empId,
                        emp.displayName(),
                        DiscardReason.EMPLOYEE_SITE_UNAUTHORIZED,
                        "El colaborador no cuenta con autorización para prestar servicios en esta sede."
                ));
                continue;
            }

            // 3. Puesto Coincidente
            if (!targetPositionId.equals(emp.currentPositionId())) {
                discardedCandidates.add(new DiscardedCandidate(
                        empId,
                        emp.displayName(),
                        DiscardReason.POSITION_MISMATCH,
                        "El puesto principal del colaborador no coincide con el puesto requerido."
                ));
                continue;
            }

            // 4. Certificaciones Obligatorias Vigentes
            Set<UUID> reqCertIds = validationContext.positionRequiredCertifications().get(targetPositionId);
            if (reqCertIds != null && !reqCertIds.isEmpty()) {
                List<EmployeeCertificationSnapshot> empCerts = validationContext.employeeCertifications().getOrDefault(empId, List.of());
                boolean certFailed = false;

                for (UUID reqCertId : reqCertIds) {
                    List<EmployeeCertificationSnapshot> matching = empCerts.stream()
                            .filter(c -> c.certificationId().equals(reqCertId) && c.isActive())
                            .toList();

                    if (matching.isEmpty()) {
                        discardedCandidates.add(new DiscardedCandidate(
                                empId,
                                emp.displayName(),
                                DiscardReason.CERTIFICATION_MISSING,
                                "El colaborador no cuenta con la certificación obligatoria requerida por el puesto."
                        ));
                        certFailed = true;
                        break;
                    }

                    List<CertificationValidityCalculator.UtcInterval> intervals = matching.stream()
                            .map(c -> new CertificationValidityCalculator.UtcInterval(c.validFromUtc(), c.validUntilUtcExclusive()))
                            .sorted(Comparator.comparing(CertificationValidityCalculator.UtcInterval::start))
                            .toList();
                    List<CertificationValidityCalculator.UtcInterval> merged = CertificationValidityCalculator.mergeIntervals(intervals);

                    boolean covered = merged.stream().anyMatch(interval -> interval.containsInterval(shiftStart, shiftEnd));
                    if (!covered) {
                        Instant earliest = intervals.get(0).start();
                        if (shiftStart.isBefore(earliest)) {
                            discardedCandidates.add(new DiscardedCandidate(
                                    empId,
                                    emp.displayName(),
                                    DiscardReason.CERTIFICATION_NOT_YET_VALID,
                                    "La certificación obligatoria entra en vigencia con posterioridad al inicio del turno."
                            ));
                        } else {
                            discardedCandidates.add(new DiscardedCandidate(
                                    empId,
                                    emp.displayName(),
                                    DiscardReason.CERTIFICATION_EXPIRED,
                                    "La certificación obligatoria vence antes de la finalización del turno."
                            ));
                        }
                        certFailed = true;
                        break;
                    }
                }

                if (certFailed) {
                    continue;
                }
            }

            // 5. Ausencias e Indisponibilidades
            boolean unavailabilityConflict = false;
            for (UnavailabilitySnapshot u : validationContext.unavailabilities()) {
                if (u.isCancelled() || !u.employeeId().equals(empId)) {
                    continue;
                }
                // Intersección de intervalos semiabiertos
                if (shiftStart.isBefore(u.endsAt()) && u.startsAt().isBefore(shiftEnd)) {
                    discardedCandidates.add(new DiscardedCandidate(
                            empId,
                            emp.displayName(),
                            DiscardReason.EMPLOYEE_UNAVAILABLE,
                            "El colaborador presenta una indisponibilidad activa en el horario del turno."
                    ));
                    unavailabilityConflict = true;
                    break;
                }
            }
            if (unavailabilityConflict) {
                continue;
            }

            // 6. Recopilar todos los turnos del empleado (borrador acumulado, compromisos cross-site y fronteras)
            List<EvaluatedShift> empShifts = collectEmployeeShifts(empId, currentSiteId, currentAssignments, validationContext);

            // 7. Solapamiento de Turnos
            boolean overlapConflict = false;
            for (EvaluatedShift es : empShifts) {
                if (shiftStart.isBefore(es.endsAt()) && es.startsAt().isBefore(shiftEnd)) {
                    boolean isCrossSite = es.siteId() != null && !es.siteId().equals(currentSiteId);
                    boolean canSee = validationContext.actorHasGlobalAccess()
                            || (es.siteId() != null && validationContext.actorAuthorizedSiteIds().contains(es.siteId()));

                    if (isCrossSite && !canSee) {
                        discardedCandidates.add(new DiscardedCandidate(
                                empId,
                                emp.displayName(),
                                DiscardReason.CROSS_SITE_SCHEDULE_CONFLICT,
                                "El colaborador presenta un compromiso oficial o descanso obligatorio con otra sede de la organización."
                        ));
                    } else {
                        discardedCandidates.add(new DiscardedCandidate(
                                empId,
                                emp.displayName(),
                                DiscardReason.SHIFT_OVERLAP,
                                "El colaborador tiene otro turno asignado que se solapa con el horario propuesto."
                        ));
                    }
                    overlapConflict = true;
                    break;
                }
            }
            if (overlapConflict) {
                continue;
            }

            // 8. Descanso Mínimo Interjornada (RN-018)
            if (minRestMinutes != null && minRestMinutes > 0) {
                boolean restConflict = false;
                for (EvaluatedShift es : empShifts) {
                    // Turno previo que finaliza antes o al inicio del turno propuesto
                    if (!es.endsAt().isAfter(shiftStart)) {
                        long rest = Duration.between(es.endsAt(), shiftStart).toMinutes();
                        if (rest >= 0 && rest < minRestMinutes) {
                            boolean isCrossSite = es.siteId() != null && !es.siteId().equals(currentSiteId);
                            boolean canSee = validationContext.actorHasGlobalAccess()
                                    || (es.siteId() != null && validationContext.actorAuthorizedSiteIds().contains(es.siteId()));

                            if (isCrossSite && !canSee) {
                                discardedCandidates.add(new DiscardedCandidate(
                                        empId,
                                        emp.displayName(),
                                        DiscardReason.CROSS_SITE_SCHEDULE_CONFLICT,
                                        "El colaborador presenta un compromiso oficial o descanso obligatorio con otra sede de la organización."
                                ));
                            } else {
                                discardedCandidates.add(new DiscardedCandidate(
                                        empId,
                                        emp.displayName(),
                                        DiscardReason.MINIMUM_REST_VIOLATION,
                                        String.format("El descanso previo (%d min) no alcanza el mínimo continuo obligatorio (%d min).",
                                                rest, minRestMinutes)
                                ));
                            }
                            restConflict = true;
                            break;
                        }
                    }

                    // Turno posterior que inicia al fin o después del turno propuesto
                    if (!es.startsAt().isBefore(shiftEnd)) {
                        long rest = Duration.between(shiftEnd, es.startsAt()).toMinutes();
                        if (rest >= 0 && rest < minRestMinutes) {
                            boolean isCrossSite = es.siteId() != null && !es.siteId().equals(currentSiteId);
                            boolean canSee = validationContext.actorHasGlobalAccess()
                                    || (es.siteId() != null && validationContext.actorAuthorizedSiteIds().contains(es.siteId()));

                            if (isCrossSite && !canSee) {
                                discardedCandidates.add(new DiscardedCandidate(
                                        empId,
                                        emp.displayName(),
                                        DiscardReason.CROSS_SITE_SCHEDULE_CONFLICT,
                                        "El colaborador presenta un compromiso oficial o descanso obligatorio con otra sede de la organización."
                                ));
                            } else {
                                discardedCandidates.add(new DiscardedCandidate(
                                        empId,
                                        emp.displayName(),
                                        DiscardReason.MINIMUM_REST_VIOLATION,
                                        String.format("El descanso posterior (%d min) no alcanza el mínimo continuo obligatorio (%d min).",
                                                rest, minRestMinutes)
                                ));
                            }
                            restConflict = true;
                            break;
                        }
                    }
                }
                if (restConflict) {
                    continue;
                }
            }

            // Colaborador Elegible -> Calcular Scoring Determinista
            int p1 = evaluateWeeklyAvailability(empId, shiftStart, shiftEnd, weeklyAvailabilities, orgZone);
            boolean preferenceMatched = (p1 == 2);

            int p2AccumulatedMinutes = currentAssignments.stream()
                    .filter(a -> a.employeeId().equals(empId))
                    .mapToInt(DraftAssignment::durationMinutes)
                    .sum();

            int effectiveThreshold = weeklyWarningThreshold != null ? weeklyWarningThreshold : Integer.MAX_VALUE;
            int p3WarningCompliance = (p2AccumulatedMinutes + shiftDurationMinutes <= effectiveThreshold) ? 1 : 0;

            eligibleCandidates.add(new CandidateScore(
                    empId,
                    emp.displayName(),
                    p1,
                    p2AccumulatedMinutes,
                    p3WarningCompliance,
                    preferenceMatched
            ));
        }

        if (eligibleCandidates.isEmpty()) {
            return new CandidateSelectionResult(null, discardedCandidates);
        }

        // Ordenación de candidatos aptos: P1 DESC -> P2 ASC -> P3 DESC -> displayName ASC -> employeeId ASC
        eligibleCandidates.sort(
                Comparator.<CandidateScore>comparingInt(c -> -c.p1())
                        .thenComparingInt(CandidateScore::p2)
                        .thenComparingInt(c -> -c.p3())
                        .thenComparing(CandidateScore::displayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(CandidateScore::employeeId)
        );

        return new CandidateSelectionResult(eligibleCandidates.get(0), discardedCandidates);
    }

    /**
     * Evalúa la disponibilidad habitual declarada (V21/V22) para el colaborador.
     * Retorna: 2 si el turno está dentro de una franja declarada, 1 si no hay franjas declaradas (neutral),
     * y 0 si declaró franjas pero el turno queda fuera de ellas.
     */
    private static int evaluateWeeklyAvailability(
            UUID empId,
            Instant shiftStart,
            Instant shiftEnd,
            Map<UUID, List<WeeklyAvailabilitySlot>> weeklyAvailabilities,
            ZoneId orgZone
    ) {
        List<WeeklyAvailabilitySlot> slots = weeklyAvailabilities.get(empId);
        if (slots == null || slots.isEmpty()) {
            return 1; // Neutral
        }

        int dayOfWeek = shiftStart.atZone(orgZone).getDayOfWeek().getValue();
        List<WeeklyAvailabilitySlot> daySlots = slots.stream()
                .filter(s -> s.dayOfWeek() == dayOfWeek)
                .toList();

        if (daySlots.isEmpty()) {
            return 1; // Sin franjas configuradas para este día concreto: neutral
        }

        LocalTime localStart = shiftStart.atZone(orgZone).toLocalTime();
        LocalTime localEnd = shiftEnd.atZone(orgZone).toLocalTime();
        boolean crossesMidnight = !shiftStart.atZone(orgZone).toLocalDate().equals(shiftEnd.atZone(orgZone).toLocalDate());

        for (WeeklyAvailabilitySlot slot : daySlots) {
            if (!crossesMidnight) {
                if (!localStart.isBefore(slot.startTime()) && !localEnd.isAfter(slot.endTime())) {
                    return 2; // Coincidencia exacta de preferencia
                }
            } else {
                if (!localStart.isBefore(slot.startTime())) {
                    return 2; // Cubre el inicio nocturno
                }
            }
        }

        return 0; // Colaborador configuró franjas pero el turno propuesto cae fuera
    }

    /**
     * Compila todos los turnos conocidos del colaborador: asignaciones del borrador (incluyendo
     * las añadidas en esta corrida), compromisos cross-site y turnos de las semanas adyacentes.
     */
    private static List<EvaluatedShift> collectEmployeeShifts(
            UUID empId,
            UUID currentSiteId,
            List<DraftAssignment> currentAssignments,
            ValidationContext validationContext
    ) {
        List<EvaluatedShift> shifts = new ArrayList<>();

        for (DraftAssignment a : currentAssignments) {
            if (a.employeeId().equals(empId)) {
                shifts.add(new EvaluatedShift(a.startsAt(), a.endsAt(), currentSiteId, null));
            }
        }

        if (validationContext.externalCommitments() != null) {
            for (PublishedShiftRecord c : validationContext.externalCommitments()) {
                if (c.employeeId().equals(empId)) {
                    shifts.add(new EvaluatedShift(c.startsAt(), c.endsAt(), c.siteId(), c.siteName()));
                }
            }
        }

        if (validationContext.frontierShifts() != null) {
            if (validationContext.frontierShifts().previousWeekShifts() != null) {
                for (PublishedShiftRecord f : validationContext.frontierShifts().previousWeekShifts()) {
                    if (f.employeeId().equals(empId)) {
                        shifts.add(new EvaluatedShift(f.startsAt(), f.endsAt(), f.siteId() != null ? f.siteId() : currentSiteId, f.siteName()));
                    }
                }
            }
            if (validationContext.frontierShifts().nextWeekShifts() != null) {
                for (PublishedShiftRecord f : validationContext.frontierShifts().nextWeekShifts()) {
                    if (f.employeeId().equals(empId)) {
                        shifts.add(new EvaluatedShift(f.startsAt(), f.endsAt(), f.siteId() != null ? f.siteId() : currentSiteId, f.siteName()));
                    }
                }
            }
        }

        return shifts;
    }

    /**
     * Calcula los subintervalos de presencia efectiva para un puesto en base a las asignaciones actuales,
     * descontando únicamente las pausas donde reducesCoverage == true.
     */
    private static List<IntervalCoverageCalculator.ShiftPresence> collectPresences(
            List<DraftAssignment> assignments,
            UUID positionId,
            Map<UUID, String> employeeNames
    ) {
        List<IntervalCoverageCalculator.ShiftPresence> presences = new ArrayList<>();
        for (DraftAssignment da : assignments) {
            if (!da.positionId().equals(positionId)) {
                continue;
            }
            String name = employeeNames.getOrDefault(da.employeeId(), da.employeeId().toString());
            List<IntervalCoverageCalculator.ShiftPresence> eff = IntervalCoverageCalculator.computeEffectivePresences(
                    da.employeeId(),
                    name,
                    da.startsAt(),
                    da.endsAt(),
                    da.plannedBreaks()
            );
            presences.addAll(eff);
        }
        return presences;
    }

    /**
     * Calcula el índice de escasez de un puesto (menor cantidad de empleados activos con ese puesto principal
     * significa mayor escasez, por lo que debe priorizarse su asignación).
     */
    private static int calculatePositionScarcity(UUID positionId, ValidationContext context) {
        if (context.employeeSnapshots() == null) {
            return Integer.MAX_VALUE;
        }
        int count = 0;
        for (EmployeeSnapshot emp : context.employeeSnapshots().values()) {
            if (emp.isActive() && positionId.equals(emp.currentPositionId())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Genera una identidad UUID temporal determinista y estable para una asignación propuesta,
     * calculada como función unívoca de draftId, employeeId, positionId e intervalo temporal.
     */
    public static UUID generateStableAssignmentId(UUID draftId, UUID employeeId, UUID positionId, ShiftInterval interval) {
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(interval, "interval no puede ser nulo");

        String raw = draftId + ":" + employeeId + ":" + positionId + ":"
                + interval.startsAt().toEpochMilli() + ":" + interval.endsAt().toEpochMilli();
        return UUID.nameUUIDFromBytes(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
