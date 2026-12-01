package com.turnoshift.certification.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Calculador de dominio para evaluación de vigencias temporales en instantes UTC
 * según la zona horaria de la organización.
 *
 * <p>Aplica las reglas formales de conversión de fechas inclusivas:
 * <ul>
 *   <li>{@code validFrom} comienza en el primer instante del día (00:00:00 local).</li>
 *   <li>{@code validUntil} (inclusivo) termina en el primer instante del día siguiente (medianoche siguiente local).</li>
 *   <li>{@code validUntil} nulo equivale a vigencia indefinida (+infinito).</li>
 * </ul>
 *
 * <p>Soporta cobertura continua mediante unión de periodos consecutivos sin huecos
 * (donde {@code T_until_exclusive} del periodo anterior coincide exactamente con {@code T_from} del periodo siguiente).
 */
public final class CertificationValidityCalculator {

    private CertificationValidityCalculator() {}

    /**
     * Intervalo continuo de instantes UTC semiabierto {@code [start, endExclusive)}.
     * Si {@code endExclusive} es nulo, representa vigencia indefinida {@code [start, +infinito)}.
     */
    public record UtcInterval(Instant start, Instant endExclusive) {
        public UtcInterval {
            Objects.requireNonNull(start, "start no puede ser nulo");
            if (endExclusive != null && endExclusive.isBefore(start)) {
                throw new IllegalArgumentException("endExclusive no puede ser anterior a start");
            }
        }

        public boolean isIndefinite() {
            return endExclusive == null;
        }

        public boolean contains(Instant t) {
            Objects.requireNonNull(t, "t no puede ser nulo");
            boolean afterOrAtStart = !t.isBefore(start);
            boolean beforeEnd = isIndefinite() || t.isBefore(endExclusive);
            return afterOrAtStart && beforeEnd;
        }

        public boolean containsInterval(Instant startsAt, Instant endsAt) {
            Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
            Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
            if (!endsAt.isAfter(startsAt)) {
                throw new IllegalArgumentException("endsAt debe ser posterior a startsAt");
            }
            boolean startCovered = !startsAt.isBefore(start);
            boolean endCovered = isIndefinite() || !endsAt.isAfter(endExclusive);
            return startCovered && endCovered;
        }
    }

    /**
     * Convierte fechas locales inclusivas a un intervalo continuo UTC semiabierto {@code [from, untilExclusive)}.
     */
    public static UtcInterval toUtcInterval(LocalDate validFrom, LocalDate validUntil, ZoneId orgZone) {
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");

        Instant from = validFrom.atStartOfDay(orgZone).toInstant();
        Instant untilExclusive = validUntil != null
                ? validUntil.plusDays(1).atStartOfDay(orgZone).toInstant()
                : null;

        return new UtcInterval(from, untilExclusive);
    }

    /**
     * Evalúa si un turno {@code [startsAt, endsAt)} está 100% cubierto por una única acreditación.
     */
    public static boolean isCovered(
            Instant startsAt,
            Instant endsAt,
            EmployeeCertification accreditation,
            ZoneId orgZone
    ) {
        if (accreditation == null || !accreditation.isActive()) {
            return false;
        }
        UtcInterval interval = toUtcInterval(accreditation.validFrom(), accreditation.validUntil(), orgZone);
        return interval.containsInterval(startsAt, endsAt);
    }

    /**
     * Evalúa si un turno {@code [startsAt, endsAt)} está 100% cubierto por el conjunto de acreditaciones activas
     * de una certificación, fusionando periodos solapados o consecutivos sin huecos (Seamless Coverage).
     */
    public static boolean isCoveredByActiveAccreditations(
            Instant startsAt,
            Instant endsAt,
            List<EmployeeCertification> accreditations,
            ZoneId orgZone
    ) {
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(orgZone, "orgZone no puede ser nulo");

        if (accreditations == null || accreditations.isEmpty()) {
            return false;
        }

        List<UtcInterval> activeIntervals = accreditations.stream()
                .filter(Objects::nonNull)
                .filter(EmployeeCertification::isActive)
                .map(a -> toUtcInterval(a.validFrom(), a.validUntil(), orgZone))
                .sorted(Comparator.comparing(UtcInterval::start))
                .toList();

        if (activeIntervals.isEmpty()) {
            return false;
        }

        List<UtcInterval> merged = mergeIntervals(activeIntervals);

        for (UtcInterval interval : merged) {
            if (interval.containsInterval(startsAt, endsAt)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fusiona una lista ordenada de intervalos UTC, uniendo aquellos que se solapan o son exactamente consecutivos.
     */
    public static List<UtcInterval> mergeIntervals(List<UtcInterval> sortedIntervals) {
        if (sortedIntervals.isEmpty()) {
            return List.of();
        }

        List<UtcInterval> result = new ArrayList<>();
        UtcInterval current = sortedIntervals.get(0);

        for (int i = 1; i < sortedIntervals.size(); i++) {
            UtcInterval next = sortedIntervals.get(i);

            if (current.isIndefinite()) {
                break;
            }

            // Si next empieza en o antes de current.endExclusive (incluye continuidad exacta a medianoche)
            if (!next.start().isAfter(current.endExclusive())) {
                Instant newEndExclusive;
                if (next.isIndefinite()) {
                    newEndExclusive = null;
                } else if (next.endExclusive().isAfter(current.endExclusive())) {
                    newEndExclusive = next.endExclusive();
                } else {
                    newEndExclusive = current.endExclusive();
                }
                current = new UtcInterval(current.start(), newEndExclusive);
            } else {
                result.add(current);
                current = next;
            }
        }
        result.add(current);
        return result;
    }

    /**
     * Verifica si dos intervalos de fechas [from1, until1] y [from2, until2] se solapan en calendario.
     * Si until es nulo, se considera infinito.
     */
    public static boolean doDatesOverlap(
            LocalDate from1, LocalDate until1,
            LocalDate from2, LocalDate until2
    ) {
        Objects.requireNonNull(from1, "from1 no puede ser nulo");
        Objects.requireNonNull(from2, "from2 no puede ser nulo");

        // [from1, until1] y [from2, until2] se solapan si:
        // max(from1, from2) <= min(until1, until2)
        LocalDate startMax = from1.isAfter(from2) ? from1 : from2;

        LocalDate endMin;
        if (until1 == null && until2 == null) {
            endMin = null;
        } else if (until1 == null) {
            endMin = until2;
        } else if (until2 == null) {
            endMin = until1;
        } else {
            endMin = until1.isBefore(until2) ? until1 : until2;
        }

        if (endMin == null) {
            return true;
        }
        return !startMax.isAfter(endMin);
    }
}
