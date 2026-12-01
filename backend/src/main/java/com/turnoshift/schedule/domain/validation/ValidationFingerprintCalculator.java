package com.turnoshift.schedule.domain.validation;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Calculador determinista de la huella criptográfica SHA-256 (32 bytes) para la previsualización de validación.
 * Normaliza y ordena canónicamente todas las asignaciones del borrador, turnos de frontera, advertencias,
 * requisitos obligatorios por puesto y acreditaciones relevantes.
 */
public final class ValidationFingerprintCalculator {

    private static final Comparator<DraftAssignment> DRAFT_ASSIGNMENT_COMPARATOR = Comparator
            .comparing(DraftAssignment::startsAt)
            .thenComparing(DraftAssignment::endsAt)
            .thenComparing(DraftAssignment::employeeId)
            .thenComparing(DraftAssignment::positionId);

    private static final Comparator<PublishedShiftRecord> FRONTIER_SHIFT_COMPARATOR = Comparator
            .comparing(PublishedShiftRecord::startsAt)
            .thenComparing(PublishedShiftRecord::endsAt)
            .thenComparing(PublishedShiftRecord::employeeId)
            .thenComparing(PublishedShiftRecord::positionId);

    private static final Comparator<ValidationWarning> WARNING_COMPARATOR = Comparator
            .comparing(ValidationWarning::warningFingerprintHex);

    private ValidationFingerprintCalculator() {
    }

    public static byte[] calculate(
            UUID organizationId,
            UUID scheduleId,
            UUID policyVersionId,
            long draftLockVersion,
            List<DraftAssignment> assignments,
            FrontierShiftsSnapshot frontierShifts,
            List<ValidationWarning> warnings
    ) {
        return calculate(organizationId, scheduleId, policyVersionId, draftLockVersion, assignments, frontierShifts, null, warnings, Map.of(), Map.of());
    }

    public static byte[] calculate(
            UUID organizationId,
            UUID scheduleId,
            UUID policyVersionId,
            long draftLockVersion,
            List<DraftAssignment> assignments,
            FrontierShiftsSnapshot frontierShifts,
            List<PublishedShiftRecord> externalCommitments,
            List<ValidationWarning> warnings
    ) {
        return calculate(organizationId, scheduleId, policyVersionId, draftLockVersion, assignments, frontierShifts, externalCommitments, warnings, Map.of(), Map.of());
    }

    public static byte[] calculate(
            UUID organizationId,
            UUID scheduleId,
            UUID policyVersionId,
            long draftLockVersion,
            List<DraftAssignment> assignments,
            FrontierShiftsSnapshot frontierShifts,
            List<PublishedShiftRecord> externalCommitments,
            List<ValidationWarning> warnings,
            Map<UUID, Set<UUID>> positionRequiredCertifications,
            Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");

        StringBuilder sb = new StringBuilder();
        sb.append("v1|")
                .append(organizationId).append("|")
                .append(scheduleId).append("|")
                .append(policyVersionId != null ? policyVersionId.toString() : "null").append("|")
                .append(draftLockVersion).append("|");

        if (assignments != null && !assignments.isEmpty()) {
            List<DraftAssignment> sortedAssignments = new ArrayList<>(assignments);
            sortedAssignments.sort(DRAFT_ASSIGNMENT_COMPARATOR);
            for (DraftAssignment a : sortedAssignments) {
                sb.append("shift:")
                        .append(a.employeeId()).append(":")
                        .append(a.positionId()).append(":")
                        .append(a.startsAt()).append(":")
                        .append(a.endsAt());
                if (a.plannedBreaks() != null && !a.plannedBreaks().isEmpty()) {
                    List<com.turnoshift.schedule.domain.PlannedBreak> sortedBreaks = new ArrayList<>(a.plannedBreaks());
                    sortedBreaks.sort(Comparator.comparing(com.turnoshift.schedule.domain.PlannedBreak::breakStart)
                            .thenComparing(com.turnoshift.schedule.domain.PlannedBreak::breakEnd));
                    for (com.turnoshift.schedule.domain.PlannedBreak b : sortedBreaks) {
                        sb.append("|brk:")
                                .append(b.breakType()).append(":")
                                .append(b.breakStart()).append(":")
                                .append(b.breakEnd()).append(":")
                                .append(b.isComputable()).append(":")
                                .append(b.reducesCoverage());
                    }
                }
                sb.append(";");
            }
        }

        if (externalCommitments != null && !externalCommitments.isEmpty()) {
            List<PublishedShiftRecord> sortedCommitments = new ArrayList<>(externalCommitments);
            sortedCommitments.sort(Comparator
                    .comparing(PublishedShiftRecord::startsAt)
                    .thenComparing(PublishedShiftRecord::endsAt)
                    .thenComparing(PublishedShiftRecord::employeeId)
                    .thenComparing(PublishedShiftRecord::positionId)
                    .thenComparing(r -> r.siteId() != null ? r.siteId() : new UUID(0, 0)));
            for (PublishedShiftRecord c : sortedCommitments) {
                sb.append("commit:")
                        .append(c.employeeId()).append(":")
                        .append(c.siteId() != null ? c.siteId() : "none").append(":")
                        .append(c.startsAt()).append(":")
                        .append(c.endsAt()).append(";");
            }
        } else if (frontierShifts != null) {
            List<PublishedShiftRecord> combinedFrontier = new ArrayList<>();
            combinedFrontier.addAll(frontierShifts.previousWeekShifts());
            combinedFrontier.addAll(frontierShifts.nextWeekShifts());
            combinedFrontier.sort(FRONTIER_SHIFT_COMPARATOR);
            for (PublishedShiftRecord fs : combinedFrontier) {
                sb.append("frontier:")
                        .append(fs.employeeId()).append(":")
                        .append(fs.startsAt()).append(":")
                        .append(fs.endsAt()).append(";");
            }
        }

        if (warnings != null && !warnings.isEmpty()) {
            List<ValidationWarning> sortedWarnings = new ArrayList<>(warnings);
            sortedWarnings.sort(WARNING_COMPARATOR);
            for (ValidationWarning w : sortedWarnings) {
                sb.append("warn:")
                        .append(w.warningFingerprintHex()).append(";");
            }
        }

        if (positionRequiredCertifications != null && !positionRequiredCertifications.isEmpty()) {
            List<Map.Entry<UUID, Set<UUID>>> sortedPos = new ArrayList<>(positionRequiredCertifications.entrySet());
            sortedPos.sort(Comparator.comparing(e -> e.getKey().toString()));
            for (Map.Entry<UUID, Set<UUID>> entry : sortedPos) {
                if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                    List<UUID> certIds = new ArrayList<>(entry.getValue());
                    certIds.sort(Comparator.comparing(UUID::toString));
                    for (UUID certId : certIds) {
                        sb.append("req:")
                                .append(entry.getKey()).append(":")
                                .append(certId).append(";");
                    }
                }
            }
        }

        if (employeeCertifications != null && !employeeCertifications.isEmpty()) {
            List<Map.Entry<UUID, List<EmployeeCertificationSnapshot>>> sortedEmps = new ArrayList<>(employeeCertifications.entrySet());
            sortedEmps.sort(Comparator.comparing(e -> e.getKey().toString()));
            for (Map.Entry<UUID, List<EmployeeCertificationSnapshot>> entry : sortedEmps) {
                if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                    List<EmployeeCertificationSnapshot> snapshots = new ArrayList<>(entry.getValue());
                    snapshots.sort(Comparator
                            .comparing((EmployeeCertificationSnapshot s) -> s.certificationId().toString())
                            .thenComparing(EmployeeCertificationSnapshot::validFromUtc)
                            .thenComparing(s -> s.validUntilUtcExclusive() != null ? s.validUntilUtcExclusive() : Instant.MAX)
                    );
                    for (EmployeeCertificationSnapshot s : snapshots) {
                        sb.append("cert:")
                                .append(entry.getKey()).append(":")
                                .append(s.certificationId()).append(":")
                                .append(s.validFromUtc()).append(":")
                                .append(s.validUntilUtcExclusive() != null ? s.validUntilUtcExclusive() : "none").append(":")
                                .append(s.isActive()).append(";");
                    }
                }
            }
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", e);
        }
    }
}
