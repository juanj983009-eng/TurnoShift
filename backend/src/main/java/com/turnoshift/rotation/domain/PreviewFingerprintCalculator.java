package com.turnoshift.rotation.domain;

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
 * Calculador determinista de la huella de previsualización para la proyección de ciclos rotativos (SHA-256).
 *
 * Invariante de seguridad y concurrencia:
 * 1. Orden canónico estricto de asignaciones y pausas.
 * 2. Exclusión estricta de UUIDs efímeros recién generados (id de DraftAssignment / PlannedBreak)
 *    y marcas de tiempo de ejecución (createdAt, updatedAt).
 * 3. Incorporación de organización, sede, semana, versión del borrador y contadores de preservados/proyectados.
 */
public final class PreviewFingerprintCalculator {

    private static final Comparator<DraftAssignment> ASSIGNMENT_COMPARATOR = Comparator
            .comparing(DraftAssignment::employeeId)
            .thenComparing(DraftAssignment::startsAt)
            .thenComparing(DraftAssignment::endsAt)
            .thenComparing(DraftAssignment::positionId);

    private static final Comparator<PlannedBreak> BREAK_COMPARATOR = Comparator
            .comparing(PlannedBreak::breakStart)
            .thenComparing(PlannedBreak::breakEnd)
            .thenComparing(PlannedBreak::breakType);

    private PreviewFingerprintCalculator() {
    }

    public static byte[] calculate(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            long draftLockVersion,
            List<DraftAssignment> assignments,
            int preservedCount,
            int projectedCount
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");

        StringBuilder sb = new StringBuilder();
        sb.append("rot_preview_v1|")
                .append("org:").append(organizationId).append("|")
                .append("site:").append(siteId).append("|")
                .append("week:").append(weekStart).append("|")
                .append("draftVer:").append(draftLockVersion).append("|")
                .append("preserved:").append(preservedCount).append("|")
                .append("projected:").append(projectedCount).append("||");

        if (assignments != null && !assignments.isEmpty()) {
            List<DraftAssignment> sortedAssignments = new ArrayList<>(assignments);
            sortedAssignments.sort(ASSIGNMENT_COMPARATOR);

            for (DraftAssignment a : sortedAssignments) {
                sb.append("shift:")
                        .append(a.employeeId()).append(":")
                        .append(a.positionId()).append(":")
                        .append(a.startsAt()).append(":")
                        .append(a.endsAt());

                if (a.plannedBreaks() != null && !a.plannedBreaks().isEmpty()) {
                    List<PlannedBreak> sortedBreaks = new ArrayList<>(a.plannedBreaks());
                    sortedBreaks.sort(BREAK_COMPARATOR);
                    for (PlannedBreak b : sortedBreaks) {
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
            List<DraftAssignment> assignments,
            int preservedCount,
            int projectedCount
    ) {
        byte[] hash = calculate(organizationId, siteId, weekStart, draftLockVersion, assignments, preservedCount, projectedCount);
        return HexFormat.of().formatHex(hash);
    }
}
