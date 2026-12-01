package com.turnoshift.schedule.domain.validation;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;

import java.time.Duration;
import java.time.Instant;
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
import java.util.stream.Collectors;

/**
 * Motor determinista y puro de validación de horarios semanales.
 * Evalúa políticas operativas, solapamientos, descansos continuos, disponibilidad y catálogo.
 */
public final class ScheduleValidationEngine {

    private ScheduleValidationEngine() {
    }

    public static ScheduleValidationResult validate(ValidationContext context, List<DraftAssignment> draftAssignments) {
        Objects.requireNonNull(context, "context no puede ser nulo");
        List<DraftAssignment> assignments = draftAssignments == null ? List.of() : List.copyOf(draftAssignments);

        List<ValidationBlockingError> blockingErrors = new ArrayList<>();
        List<ValidationWarning> warnings = new ArrayList<>();
        List<EmployeeWeeklySummary> employeeSummaries = new ArrayList<>();

        // 1. Verificar Política Operativa
        if (context.currentPolicy() == null) {
            blockingErrors.add(ValidationBlockingError.of(
                    BlockingErrorCode.POLICY_NOT_CONFIGURED,
                    "No se ha configurado una versión de política operativa activa para la organización"
            ));
        }

        // 2. Verificar Turnos en el Pasado (RN-031)
        validatePastShifts(context, assignments, blockingErrors);

        // 2b. Verificar Pausas Planificadas en Turnos (Bloque 3 - Entrega 3.1)
        validatePlannedBreaks(context, assignments, blockingErrors);

        // 3. Verificar Colaboradores y Puestos (RN-010)
        validateEmployeesAndPositions(context, assignments, blockingErrors);

        // 4. Verificar Indisponibilidades Activas (RN-019)
        validateUnavailabilities(context, assignments, blockingErrors);

        // 5. Verificar Solapamientos (RN-017) y Descanso Mínimo (RN-018)
        validateOverlapsAndRest(context, assignments, blockingErrors);

        // 6. Resúmenes Semanales y Advertencias de Exceso de Minutos (RN-023 / DEC-04)
        validateWeeklyHoursAndSummaries(context, assignments, warnings, employeeSummaries);

        // 7. Verificar Certificaciones Obligatorias por Puesto (Bloque 2 - Entrega 2.4)
        validateCertifications(context, assignments, blockingErrors);

        // 8. Calcular Huella Global de Validación SHA-256
        UUID policyVersionId = context.currentPolicy() != null ? context.currentPolicy().policyVersionId() : null;
        byte[] validationFingerprint = ValidationFingerprintCalculator.calculate(
                context.organizationId(),
                context.scheduleId(),
                policyVersionId,
                context.draftLockVersion(),
                assignments,
                context.frontierShifts(),
                context.externalCommitments(),
                warnings,
                context.positionRequiredCertifications(),
                context.employeeCertifications()
        );

        boolean canPublish = blockingErrors.isEmpty();
        boolean emptySchedule = assignments.isEmpty();

        return new ScheduleValidationResult(
                canPublish,
                emptySchedule,
                policyVersionId,
                Collections.unmodifiableList(blockingErrors),
                Collections.unmodifiableList(warnings),
                Collections.unmodifiableList(employeeSummaries),
                validationFingerprint
        );
    }

    private static void validatePastShifts(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        Instant now = context.now();

        Map<UUID, PublishedShiftRecord> baseShiftsByAssignmentId = new HashMap<>();
        if (context.basePublication() != null) {
            for (PublishedShiftRecord record : context.basePublication().publishedShifts()) {
                baseShiftsByAssignmentId.put(record.assignmentId(), record);
            }
        }

        // A. Validar asignaciones en el borrador
        for (DraftAssignment da : assignments) {
            if (da.assignmentId() == null) {
                // Asignación nueva: no puede iniciar en el pasado
                if (!da.startsAt().isAfter(now)) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.PAST_SHIFT_MODIFICATION,
                            "No se puede programar un nuevo turno que comience en el pasado",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of("startsAt", da.startsAt().toString(), "now", now.toString())
                    ));
                }
            } else {
                // Asignación vinculada a publicación base previa
                PublishedShiftRecord baseRecord = baseShiftsByAssignmentId.get(da.assignmentId());
                if (baseRecord != null && !baseRecord.startsAt().isAfter(now)) {
                    // El turno base ya comenzó: solo se permite si permanece estrictamente idéntico
                    boolean identical = baseRecord.employeeId().equals(da.employeeId())
                            && baseRecord.positionId().equals(da.positionId())
                            && baseRecord.startsAt().equals(da.startsAt())
                            && baseRecord.endsAt().equals(da.endsAt())
                            && arePlannedBreaksIdentical(baseRecord.plannedBreaks(), da.plannedBreaks());

                    if (!identical) {
                        blockingErrors.add(ValidationBlockingError.of(
                                BlockingErrorCode.PAST_SHIFT_MODIFICATION,
                                "No se puede modificar un turno publicado que ya ha comenzado",
                                da.id(),
                                da.employeeId(),
                                da.positionId(),
                                Map.of(
                                        "assignmentId", da.assignmentId().toString(),
                                        "publishedStartsAt", baseRecord.startsAt().toString(),
                                        "now", now.toString()
                                )
                        ));
                    }
                }
            }
        }

        // B. Validar turnos base eliminados que ya habían comenzado
        if (context.basePublication() != null) {
            Set<UUID> presentAssignmentIds = assignments.stream()
                    .map(DraftAssignment::assignmentId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());

            for (PublishedShiftRecord baseRecord : context.basePublication().publishedShifts()) {
                if (!baseRecord.startsAt().isAfter(now) && !presentAssignmentIds.contains(baseRecord.assignmentId())) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.PAST_SHIFT_MODIFICATION,
                            "No se puede eliminar un turno publicado que ya ha comenzado",
                            null,
                            baseRecord.employeeId(),
                            baseRecord.positionId(),
                            Map.of(
                                    "assignmentId", baseRecord.assignmentId().toString(),
                                    "publishedStartsAt", baseRecord.startsAt().toString(),
                                    "now", now.toString()
                            )
                    ));
                }
            }
        }
    }

    private static void validateEmployeesAndPositions(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        for (DraftAssignment da : assignments) {
            EmployeeSnapshot employee = context.employeeSnapshots().get(da.employeeId());
            if (employee == null || !employee.isActive()) {
                blockingErrors.add(ValidationBlockingError.of(
                        BlockingErrorCode.EMPLOYEE_INACTIVE,
                        "El colaborador asignado está inactivo o no existe",
                        da.id(),
                        da.employeeId(),
                        da.positionId(),
                        Map.of("employeeId", da.employeeId().toString())
                ));
            } else {
                PositionSnapshot position = context.positionSnapshots().get(da.positionId());
                if (position == null || !position.isActive()) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.POSITION_INACTIVE,
                            "El puesto asignado está inactivo o no existe",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of("positionId", da.positionId().toString())
                    ));
                } else if (!da.positionId().equals(employee.currentPositionId())) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.POSITION_MISMATCH,
                            "El puesto asignado no coincide con el puesto principal del colaborador",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of(
                                    "assignedPositionId", da.positionId().toString(),
                                    "employeePositionId", String.valueOf(employee.currentPositionId())
                            )
                    ));
                }

                if (context.siteId() != null && employee.authorizedSiteIds() != null && !employee.authorizedSiteIds().isEmpty()
                        && !employee.authorizedSiteIds().contains(context.siteId())) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.EMPLOYEE_SITE_UNAUTHORIZED,
                            "El colaborador asignado no cuenta con autorización para prestar servicios en esta sede",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of(
                                    "employeeId", da.employeeId().toString(),
                                    "siteId", context.siteId().toString()
                            )
                    ));
                }
            }
        }
    }

    private static void validateUnavailabilities(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        for (DraftAssignment da : assignments) {
            for (UnavailabilitySnapshot u : context.unavailabilities()) {
                if (u.isCancelled() || !u.employeeId().equals(da.employeeId())) {
                    continue;
                }
                // Intersección de intervalos semiabiertos: da.startsAt < u.endsAt && u.startsAt < da.endsAt
                if (da.startsAt().isBefore(u.endsAt()) && u.startsAt().isBefore(da.endsAt())) {
                    Instant conflictStart = da.startsAt().isAfter(u.startsAt()) ? da.startsAt() : u.startsAt();
                    Instant conflictEnd = da.endsAt().isBefore(u.endsAt()) ? da.endsAt() : u.endsAt();

                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.EMPLOYEE_UNAVAILABLE,
                            "El colaborador presenta una indisponibilidad activa en el intervalo del turno",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of(
                                    "unavailabilityId", u.unavailabilityId().toString(),
                                    "conflictStartsAt", conflictStart.toString(),
                                    "conflictEndsAt", conflictEnd.toString()
                            )
                    ));
                }
            }
        }
    }

    private record EvaluatedShift(
            UUID draftAssignmentId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            boolean isDraft,
            UUID siteId,
            String siteName
    ) {
    }

    private static void validateOverlapsAndRest(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        // Agrupar asignaciones del borrador por empleado
        Map<UUID, List<EvaluatedShift>> shiftsByEmployee = new HashMap<>();

        for (DraftAssignment da : assignments) {
            shiftsByEmployee.computeIfAbsent(da.employeeId(), k -> new ArrayList<>())
                    .add(new EvaluatedShift(da.id(), da.employeeId(), da.positionId(), da.startsAt(), da.endsAt(), true, context.siteId(), null));
        }

        // Agregar compromisos externos (cross-site y adyacentes) relevantes para cada empleado involucrado
        if (context.externalCommitments() != null && !context.externalCommitments().isEmpty()) {
            for (PublishedShiftRecord c : context.externalCommitments()) {
                if (shiftsByEmployee.containsKey(c.employeeId())) {
                    shiftsByEmployee.get(c.employeeId())
                            .add(new EvaluatedShift(null, c.employeeId(), c.positionId(), c.startsAt(), c.endsAt(), false, c.siteId(), c.siteName()));
                }
            }
        } else if (context.frontierShifts() != null) {
            for (PublishedShiftRecord fs : context.frontierShifts().previousWeekShifts()) {
                if (shiftsByEmployee.containsKey(fs.employeeId())) {
                    shiftsByEmployee.get(fs.employeeId())
                            .add(new EvaluatedShift(null, fs.employeeId(), fs.positionId(), fs.startsAt(), fs.endsAt(), false, fs.siteId() != null ? fs.siteId() : context.siteId(), fs.siteName()));
                }
            }
            for (PublishedShiftRecord fs : context.frontierShifts().nextWeekShifts()) {
                if (shiftsByEmployee.containsKey(fs.employeeId())) {
                    shiftsByEmployee.get(fs.employeeId())
                            .add(new EvaluatedShift(null, fs.employeeId(), fs.positionId(), fs.startsAt(), fs.endsAt(), false, fs.siteId() != null ? fs.siteId() : context.siteId(), fs.siteName()));
                }
            }
        }

        Integer minRestMinutes = context.currentPolicy() != null ? context.currentPolicy().minimumRestMinutes() : null;

        for (Map.Entry<UUID, List<EvaluatedShift>> entry : shiftsByEmployee.entrySet()) {
            UUID employeeId = entry.getKey();
            List<EvaluatedShift> shifts = entry.getValue();

            // A. Verificar Solapamientos (todas las parejas)
            for (int i = 0; i < shifts.size(); i++) {
                EvaluatedShift s1 = shifts.get(i);
                for (int j = i + 1; j < shifts.size(); j++) {
                    EvaluatedShift s2 = shifts.get(j);

                    // Si ninguno es borrador (ambos compromisos externos), ignorar
                    if (!s1.isDraft() && !s2.isDraft()) {
                        continue;
                    }

                    // Intersección de intervalos semiabiertos
                    if (s1.startsAt().isBefore(s2.endsAt()) && s2.startsAt().isBefore(s1.endsAt())) {
                        EvaluatedShift draftShift = s1.isDraft() ? s1 : s2;
                        EvaluatedShift otherShift = s1.isDraft() ? s2 : s1;

                        boolean isCrossSite = otherShift.siteId() != null && !otherShift.siteId().equals(context.siteId());
                        boolean canSeeOtherSite = context.actorHasGlobalAccess()
                                || (otherShift.siteId() != null && context.actorAuthorizedSiteIds().contains(otherShift.siteId()));

                        if (isCrossSite && !canSeeOtherSite) {
                            // Preservación estricta de privacidad: no revelar horarios, notas ni local ajeno
                            blockingErrors.add(ValidationBlockingError.of(
                                    BlockingErrorCode.CROSS_SITE_SCHEDULE_CONFLICT,
                                    "El turno propuesto presenta una incompatibilidad de disponibilidad o descanso obligatorio con un compromiso oficial preexistente del colaborador en otra sede de la organización.",
                                    draftShift.draftAssignmentId(),
                                    employeeId,
                                    draftShift.positionId(),
                                    Map.of(
                                            "candidateShiftId", draftShift.draftAssignmentId().toString(),
                                            "resolutionGuidance", "Modifique el turno propuesto o seleccione a otro colaborador disponible."
                                    )
                            ));
                        } else {
                            Instant conflictStart = s1.startsAt().isAfter(s2.startsAt()) ? s1.startsAt() : s2.startsAt();
                            Instant conflictEnd = s1.endsAt().isBefore(s2.endsAt()) ? s1.endsAt() : s2.endsAt();
                            Map<String, Object> details = new HashMap<>();
                            details.put("conflictStartsAt", conflictStart.toString());
                            details.put("conflictEndsAt", conflictEnd.toString());
                            if (otherShift.siteId() != null) {
                                details.put("conflictingSiteId", otherShift.siteId().toString());
                            }
                            if (otherShift.siteName() != null) {
                                details.put("conflictingSiteName", otherShift.siteName());
                            }

                            blockingErrors.add(ValidationBlockingError.of(
                                    BlockingErrorCode.SHIFT_OVERLAP,
                                    "El colaborador tiene dos turnos que se solapan en el tiempo",
                                    draftShift.draftAssignmentId(),
                                    employeeId,
                                    draftShift.positionId(),
                                    details
                            ));
                        }
                    }
                }
            }

            // B. Verificar Descanso Mínimo Continuo (entre turnos consecutivos ordenados cronológicamente)
            if (minRestMinutes != null && minRestMinutes > 0) {
                List<EvaluatedShift> sortedShifts = new ArrayList<>(shifts);
                sortedShifts.sort(Comparator.comparing(EvaluatedShift::startsAt).thenComparing(EvaluatedShift::endsAt));

                for (int i = 0; i < sortedShifts.size() - 1; i++) {
                    EvaluatedShift prev = sortedShifts.get(i);
                    EvaluatedShift next = sortedShifts.get(i + 1);

                    // Si ninguno es borrador, ignorar
                    if (!prev.isDraft() && !next.isDraft()) {
                        continue;
                    }

                    // Si se solapan, el error SHIFT_OVERLAP ya fue registrado
                    if (prev.startsAt().isBefore(next.endsAt()) && next.startsAt().isBefore(prev.endsAt())) {
                        continue;
                    }

                    long restMinutes = Duration.between(prev.endsAt(), next.startsAt()).toMinutes();
                    if (restMinutes >= 0 && restMinutes < minRestMinutes) {
                        EvaluatedShift draftTarget = next.isDraft() ? next : prev;
                        EvaluatedShift otherShift = next.isDraft() ? prev : next;

                        boolean isCrossSite = otherShift.siteId() != null && !otherShift.siteId().equals(context.siteId());
                        boolean canSeeOtherSite = context.actorHasGlobalAccess()
                                || (otherShift.siteId() != null && context.actorAuthorizedSiteIds().contains(otherShift.siteId()));

                        if (isCrossSite && !canSeeOtherSite) {
                            // Preservación estricta de privacidad: no revelar horas ni límites calculados
                            blockingErrors.add(ValidationBlockingError.of(
                                    BlockingErrorCode.CROSS_SITE_SCHEDULE_CONFLICT,
                                    "El turno propuesto presenta una incompatibilidad de disponibilidad o descanso obligatorio con un compromiso oficial preexistente del colaborador en otra sede de la organización.",
                                    draftTarget.draftAssignmentId(),
                                    employeeId,
                                    draftTarget.positionId(),
                                    Map.of(
                                            "candidateShiftId", draftTarget.draftAssignmentId().toString(),
                                            "resolutionGuidance", "Modifique el turno propuesto o seleccione a otro colaborador disponible."
                                    )
                            ));
                        } else {
                            Map<String, Object> details = new HashMap<>();
                            details.put("restMinutes", restMinutes);
                            details.put("requiredRestMinutes", minRestMinutes);
                            details.put("precedingShiftEnd", prev.endsAt().toString());
                            details.put("followingShiftStart", next.startsAt().toString());
                            if (otherShift.siteId() != null) {
                                details.put("conflictingSiteId", otherShift.siteId().toString());
                            }
                            if (otherShift.siteName() != null) {
                                details.put("conflictingSiteName", otherShift.siteName());
                            }

                            blockingErrors.add(ValidationBlockingError.of(
                                    BlockingErrorCode.MINIMUM_REST_VIOLATION,
                                    String.format("El descanso entre turnos (%d min) no alcanza el mínimo continuo requerido (%d min)",
                                            restMinutes, minRestMinutes),
                                    draftTarget.draftAssignmentId(),
                                    employeeId,
                                    draftTarget.positionId(),
                                    details
                            ));
                        }
                    }
                }
            }
        }
    }

    private static void validateWeeklyHoursAndSummaries(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationWarning> warnings,
            List<EmployeeWeeklySummary> employeeSummaries
    ) {
        Integer thresholdMinutes = context.currentPolicy() != null ? context.currentPolicy().weeklyWarningMinutes() : null;

        // Agrupar minutos por colaborador ordenados de forma predecible
        Map<UUID, List<DraftAssignment>> byEmployee = new LinkedHashMap<>();
        for (DraftAssignment da : assignments) {
            byEmployee.computeIfAbsent(da.employeeId(), k -> new ArrayList<>()).add(da);
        }

        // Ordenar colaboradores alfabéticamente por nombre
        List<UUID> sortedEmployeeIds = new ArrayList<>(byEmployee.keySet());
        sortedEmployeeIds.sort((e1, e2) -> {
            String n1 = context.employeeSnapshots().containsKey(e1) ? context.employeeSnapshots().get(e1).displayName() : e1.toString();
            String n2 = context.employeeSnapshots().containsKey(e2) ? context.employeeSnapshots().get(e2).displayName() : e2.toString();
            return n1.compareToIgnoreCase(n2);
        });

        for (UUID employeeId : sortedEmployeeIds) {
            List<DraftAssignment> empAssignments = byEmployee.get(employeeId);
            int plannedMinutes = empAssignments.stream().mapToInt(DraftAssignment::durationMinutes).sum();
            String employeeName = context.employeeSnapshots().containsKey(employeeId)
                    ? context.employeeSnapshots().get(employeeId).displayName()
                    : "Colaborador " + employeeId;

            int effectiveThreshold = thresholdMinutes != null ? thresholdMinutes : Integer.MAX_VALUE;
            boolean exceeded = plannedMinutes > effectiveThreshold;

            int grossPlannedMinutes = plannedMinutes;
            int nonComputableBreakMinutes = empAssignments.stream()
                    .filter(a -> a.plannedBreaks() != null)
                    .flatMap(a -> a.plannedBreaks().stream())
                    .filter(b -> !b.isComputable())
                    .mapToInt(com.turnoshift.schedule.domain.PlannedBreak::durationMinutes)
                    .sum();
            int netPlannedMinutes = Math.max(0, grossPlannedMinutes - nonComputableBreakMinutes);

            employeeSummaries.add(new EmployeeWeeklySummary(
                    employeeId,
                    employeeName,
                    plannedMinutes,
                    effectiveThreshold,
                    exceeded,
                    grossPlannedMinutes,
                    nonComputableBreakMinutes,
                    netPlannedMinutes
            ));

            if (exceeded && thresholdMinutes != null) {
                int excessMinutes = plannedMinutes - thresholdMinutes;
                byte[] warningFingerprint = WarningFingerprintCalculator.calculate(
                        context.organizationId(),
                        employeeId,
                        context.weekStart(),
                        context.weekStart().plusDays(7),
                        plannedMinutes,
                        thresholdMinutes
                );

                warnings.add(new ValidationWarning(
                        WarningCode.WEEKLY_PLANNED_MINUTES_EXCEEDED,
                        employeeId,
                        employeeName,
                        plannedMinutes,
                        thresholdMinutes,
                        excessMinutes,
                        warningFingerprint
                ));
            }
        }
    }

    private static void validateCertifications(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        if (context.positionRequiredCertifications().isEmpty()) {
            return;
        }

        Map<UUID, PublishedShiftRecord> baseShiftsByAssignmentId = new HashMap<>();
        if (context.basePublication() != null) {
            for (PublishedShiftRecord record : context.basePublication().publishedShifts()) {
                baseShiftsByAssignmentId.put(record.assignmentId(), record);
            }
        }

        Instant now = context.now();

        for (DraftAssignment da : assignments) {
            Set<UUID> requiredCertIds = context.positionRequiredCertifications().get(da.positionId());
            if (requiredCertIds == null || requiredCertIds.isEmpty()) {
                continue; // Puesto sin requisitos: 0 sobrecoste, 100% retrocompatible
            }

            // Alineación con RN-031 y política de incidencias informativas:
            // Un turno publicado de la revisión vigente que ya comenzó y se conserva estrictamente
            // idéntico en empleado, puesto y horario (inmutable) no bloquea la publicación de una nueva revisión.
            // Su aviso de incumplimiento y trazabilidad se preservan como incidencia informativa para auditoría.
            if (isStartedImmutableBaseShift(da, baseShiftsByAssignmentId, now)) {
                continue;
            }

            List<EmployeeCertificationSnapshot> empCerts = context.employeeCertifications()
                    .getOrDefault(da.employeeId(), List.of());

            for (UUID reqCertId : requiredCertIds) {
                List<EmployeeCertificationSnapshot> matchingSnapshots = empCerts.stream()
                        .filter(s -> s.certificationId().equals(reqCertId) && s.isActive())
                        .toList();

                String certCode = context.certificationCodes().getOrDefault(reqCertId, "");
                if (certCode.isEmpty() && !matchingSnapshots.isEmpty()) {
                    certCode = matchingSnapshots.get(0).certificationCode();
                }

                if (matchingSnapshots.isEmpty()) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.CERTIFICATION_MISSING,
                            "El colaborador no cuenta con la certificación obligatoria requerida por el puesto",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of(
                                    "requiredCertificationId", reqCertId.toString(),
                                    "positionId", da.positionId().toString(),
                                    "certificationCode", certCode
                            )
                    ));
                    continue;
                }

                List<CertificationValidityCalculator.UtcInterval> intervals = matchingSnapshots.stream()
                        .map(s -> new CertificationValidityCalculator.UtcInterval(s.validFromUtc(), s.validUntilUtcExclusive()))
                        .sorted(Comparator.comparing(CertificationValidityCalculator.UtcInterval::start))
                        .toList();

                List<CertificationValidityCalculator.UtcInterval> merged = CertificationValidityCalculator.mergeIntervals(intervals);

                boolean covered = false;
                for (CertificationValidityCalculator.UtcInterval interval : merged) {
                    if (interval.containsInterval(da.startsAt(), da.endsAt())) {
                        covered = true;
                        break;
                    }
                }

                if (!covered) {
                    Instant earliestStart = intervals.get(0).start();
                    if (da.startsAt().isBefore(earliestStart)) {
                        blockingErrors.add(ValidationBlockingError.of(
                                BlockingErrorCode.CERTIFICATION_NOT_YET_VALID,
                                "La certificación requerida entra en vigencia después del inicio del turno programado",
                                da.id(),
                                da.employeeId(),
                                da.positionId(),
                                Map.of(
                                        "certificationId", reqCertId.toString(),
                                        "validFromUtc", earliestStart.toString(),
                                        "shiftStartsAt", da.startsAt().toString(),
                                        "certificationCode", certCode
                                )
                        ));
                    } else {
                        Instant latestEnd = intervals.get(intervals.size() - 1).endExclusive();
                        blockingErrors.add(ValidationBlockingError.of(
                                BlockingErrorCode.CERTIFICATION_EXPIRED,
                                "La certificación requerida vence antes de que finalice el turno programado",
                                da.id(),
                                da.employeeId(),
                                da.positionId(),
                                Map.of(
                                        "certificationId", reqCertId.toString(),
                                        "validUntilUtcExclusive", latestEnd != null ? latestEnd.toString() : "none",
                                        "shiftEndsAt", da.endsAt().toString(),
                                        "certificationCode", certCode
                                )
                        ));
                    }
                }
            }
        }
    }

    private static boolean isStartedImmutableBaseShift(
            DraftAssignment da,
            Map<UUID, PublishedShiftRecord> baseShiftsByAssignmentId,
            Instant now
    ) {
        if (da.assignmentId() == null || baseShiftsByAssignmentId.isEmpty()) {
            return false;
        }
        PublishedShiftRecord baseRecord = baseShiftsByAssignmentId.get(da.assignmentId());
        if (baseRecord == null || baseRecord.startsAt().isAfter(now)) {
            return false;
        }
        return baseRecord.employeeId().equals(da.employeeId())
                && baseRecord.positionId().equals(da.positionId())
                && baseRecord.startsAt().equals(da.startsAt())
                && baseRecord.endsAt().equals(da.endsAt())
                && arePlannedBreaksIdentical(baseRecord.plannedBreaks(), da.plannedBreaks());
    }

    private static void validatePlannedBreaks(
            ValidationContext context,
            List<DraftAssignment> assignments,
            List<ValidationBlockingError> blockingErrors
    ) {
        for (DraftAssignment da : assignments) {
            if (da.plannedBreaks() == null || da.plannedBreaks().isEmpty()) {
                continue;
            }

            List<com.turnoshift.schedule.domain.PlannedBreak> breaks = da.plannedBreaks();

            // 1. Validar que cada pausa esté estrictamente contenida dentro del turno
            for (com.turnoshift.schedule.domain.PlannedBreak b : breaks) {
                boolean startsAfterOrAtShiftStart = !b.breakStart().isBefore(da.startsAt());
                boolean endsBeforeOrAtShiftEnd = !b.breakEnd().isAfter(da.endsAt());

                if (!startsAfterOrAtShiftStart || !endsBeforeOrAtShiftEnd) {
                    blockingErrors.add(ValidationBlockingError.of(
                            BlockingErrorCode.PLANNED_BREAK_OUTSIDE_SHIFT,
                            "La pausa planificada debe estar totalmente contenida dentro del horario del turno",
                            da.id(),
                            da.employeeId(),
                            da.positionId(),
                            Map.of(
                                    "breakType", b.breakType(),
                                    "breakStart", b.breakStart().toString(),
                                    "breakEnd", b.breakEnd().toString(),
                                    "shiftStartsAt", da.startsAt().toString(),
                                    "shiftEndsAt", da.endsAt().toString()
                            )
                    ));
                }
            }

            // 2. Validar que las pausas dentro del mismo turno no se solapen entre sí
            for (int i = 0; i < breaks.size(); i++) {
                com.turnoshift.schedule.domain.PlannedBreak b1 = breaks.get(i);
                for (int j = i + 1; j < breaks.size(); j++) {
                    com.turnoshift.schedule.domain.PlannedBreak b2 = breaks.get(j);
                    if (b1.overlaps(b2)) {
                        blockingErrors.add(ValidationBlockingError.of(
                                BlockingErrorCode.PLANNED_BREAKS_OVERLAP,
                                "Las pausas planificadas dentro de un mismo turno no pueden solaparse entre sí",
                                da.id(),
                                da.employeeId(),
                                da.positionId(),
                                Map.of(
                                        "break1Type", b1.breakType(),
                                        "break1Start", b1.breakStart().toString(),
                                        "break1End", b1.breakEnd().toString(),
                                        "break2Type", b2.breakType(),
                                        "break2Start", b2.breakStart().toString(),
                                        "break2End", b2.breakEnd().toString()
                            )
                        ));
                    }
                }
            }
        }
    }

    private static boolean arePlannedBreaksIdentical(
            List<com.turnoshift.schedule.domain.PlannedBreak> list1,
            List<com.turnoshift.schedule.domain.PlannedBreak> list2
    ) {
        if (list1 == null && list2 == null) return true;
        List<com.turnoshift.schedule.domain.PlannedBreak> l1 = (list1 != null) ? list1 : List.of();
        List<com.turnoshift.schedule.domain.PlannedBreak> l2 = (list2 != null) ? list2 : List.of();
        if (l1.size() != l2.size()) return false;
        List<com.turnoshift.schedule.domain.PlannedBreak> sorted1 = new ArrayList<>(l1);
        sorted1.sort(Comparator.comparing(com.turnoshift.schedule.domain.PlannedBreak::breakStart)
                .thenComparing(com.turnoshift.schedule.domain.PlannedBreak::breakEnd));
        List<com.turnoshift.schedule.domain.PlannedBreak> sorted2 = new ArrayList<>(l2);
        sorted2.sort(Comparator.comparing(com.turnoshift.schedule.domain.PlannedBreak::breakStart)
                .thenComparing(com.turnoshift.schedule.domain.PlannedBreak::breakEnd));
        for (int i = 0; i < sorted1.size(); i++) {
            com.turnoshift.schedule.domain.PlannedBreak b1 = sorted1.get(i);
            com.turnoshift.schedule.domain.PlannedBreak b2 = sorted2.get(i);
            if (!b1.breakType().equals(b2.breakType())
                    || !b1.breakStart().equals(b2.breakStart())
                    || !b1.breakEnd().equals(b2.breakEnd())
                    || b1.isComputable() != b2.isComputable()
                    || b1.reducesCoverage() != b2.reducesCoverage()) {
                return false;
            }
        }
        return true;
    }
}
