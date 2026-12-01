package com.turnoshift.assisted.domain;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Calculador determinista y canónico de la huella SHA-256 para la asignación asistida de horarios (Bloque 7).
 *
 * <p>Invariantes de integridad y concurrencia:
 * <ol>
 *   <li>Orden canónico estricto de asignaciones propuestas y sus pausas intrajornada.</li>
 *   <li>Exclusión estricta de UUIDs efímeros (como el id de la asignación) y marcas de tiempo
 *       de ejecución (createdAt, updatedAt) para garantizar estabilidad funcional ante recálculos idénticos.</li>
 *   <li>Incorporación de la organización, sede, semana de planificación, versión del borrador
 *       y conteos exactos de turnos preservados y turnos asignados por el motor.</li>
 * </ol>
 */
public final class AssistedAssignmentFingerprintCalculator {

    private static final Comparator<DraftAssignment> ASSIGNMENT_COMPARATOR = Comparator
            .comparing(DraftAssignment::employeeId)
            .thenComparing(DraftAssignment::startsAt)
            .thenComparing(DraftAssignment::endsAt)
            .thenComparing(DraftAssignment::positionId);

    private static final Comparator<PlannedBreak> BREAK_COMPARATOR = Comparator
            .comparing(PlannedBreak::breakStart)
            .thenComparing(PlannedBreak::breakEnd)
            .thenComparing(PlannedBreak::breakType);

    private AssistedAssignmentFingerprintCalculator() {
    }

    public static byte[] calculate(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            long draftLockVersion,
            List<DraftAssignment> proposedAssignments,
            int preservedExistingCount,
            int newlyAssignedCount
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");

        StringBuilder sb = new StringBuilder();
        sb.append("assisted_preview_v1|")
                .append("org:").append(organizationId).append("|")
                .append("site:").append(siteId).append("|")
                .append("week:").append(weekStart).append("|")
                .append("draftVer:").append(draftLockVersion).append("|")
                .append("preserved:").append(preservedExistingCount).append("|")
                .append("newlyAssigned:").append(newlyAssignedCount).append("||");

        if (proposedAssignments != null && !proposedAssignments.isEmpty()) {
            List<DraftAssignment> sortedAssignments = new ArrayList<>(proposedAssignments);
            sortedAssignments.sort(ASSIGNMENT_COMPARATOR);

            for (DraftAssignment a : sortedAssignments) {
                sb.append("shift:")
                        .append(a.employeeId()).append(":")
                        .append(a.positionId()).append(":")
                        .append(a.startsAt().toEpochMilli()).append(":")
                        .append(a.endsAt().toEpochMilli());

                if (a.plannedBreaks() != null && !a.plannedBreaks().isEmpty()) {
                    List<PlannedBreak> sortedBreaks = new ArrayList<>(a.plannedBreaks());
                    sortedBreaks.sort(BREAK_COMPARATOR);
                    for (PlannedBreak b : sortedBreaks) {
                        sb.append("|brk:")
                                .append(b.breakType()).append(":")
                                .append(b.breakStart().toEpochMilli()).append(":")
                                .append(b.breakEnd().toEpochMilli()).append(":")
                                .append(b.reducesCoverage());
                    }
                }
                sb.append(";");
            }
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", e);
        }
    }

    public static String calculateHex(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            long draftLockVersion,
            List<DraftAssignment> proposedAssignments,
            int preservedExistingCount,
            int newlyAssignedCount
    ) {
        return HexFormat.of().formatHex(calculate(
                organizationId,
                siteId,
                weekStart,
                draftLockVersion,
                proposedAssignments,
                preservedExistingCount,
                newlyAssignedCount
        ));
    }
}
