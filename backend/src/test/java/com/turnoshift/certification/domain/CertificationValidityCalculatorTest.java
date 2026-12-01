package com.turnoshift.certification.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: CertificationValidityCalculator — Evaluación Temporal Pura y Cobertura Continua")
class CertificationValidityCalculatorTest {

    private final ZoneId bogotaZone = ZoneId.of("America/Bogota");
    private final ZoneId madridZone = ZoneId.of("Europe/Madrid");
    private final UUID orgId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID certId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-09T12:00:00Z");

    @Test
    @DisplayName("1. Conversión de fechas inclusivas a instantes UTC en zona horaria organizacional")
    void toUtcIntervalConversion() {
        LocalDate validFrom = LocalDate.of(2026, 11, 10);
        LocalDate validUntil = LocalDate.of(2026, 11, 15);

        CertificationValidityCalculator.UtcInterval interval =
                CertificationValidityCalculator.toUtcInterval(validFrom, validUntil, bogotaZone);

        // Bogota is UTC-5
        // 2026-11-10 00:00:00 Bogota = 2026-11-10 05:00:00Z
        assertThat(interval.start()).isEqualTo(Instant.parse("2026-11-10T05:00:00Z"));
        // 2026-11-15 inclusivo -> cota superior exclusiva 2026-11-16 00:00:00 Bogota = 2026-11-16 05:00:00Z
        assertThat(interval.endExclusive()).isEqualTo(Instant.parse("2026-11-16T05:00:00Z"));
        assertThat(interval.isIndefinite()).isFalse();
    }

    @Test
    @DisplayName("2. Vigencia permanente con validUntil nulo produce intervalo semiabierto indefinido")
    void permanentValidityIndefiniteInterval() {
        LocalDate validFrom = LocalDate.of(2026, 1, 1);

        CertificationValidityCalculator.UtcInterval interval =
                CertificationValidityCalculator.toUtcInterval(validFrom, null, bogotaZone);

        assertThat(interval.start()).isEqualTo(Instant.parse("2026-01-01T05:00:00Z"));
        assertThat(interval.endExclusive()).isNull();
        assertThat(interval.isIndefinite()).isTrue();

        Instant farFuture = Instant.parse("2050-01-01T00:00:00Z");
        assertThat(interval.contains(farFuture)).isTrue();
    }

    @Test
    @DisplayName("3. Turno diurno estándar: cubierto vs anterior vs posterior")
    void daytimeShiftEvaluation() {
        LocalDate validFrom = LocalDate.of(2026, 11, 10);
        LocalDate validUntil = LocalDate.of(2026, 11, 15);
        EmployeeCertification ec = EmployeeCertification.grant(orgId, empId, certId, validFrom, validUntil, now);

        // Turno dentro de vigencia (2026-11-12 08:00 a 16:00 Bogota)
        Instant s1 = LocalDate.of(2026, 11, 12).atTime(8, 0).atZone(bogotaZone).toInstant();
        Instant e1 = LocalDate.of(2026, 11, 12).atTime(16, 0).atZone(bogotaZone).toInstant();
        assertThat(CertificationValidityCalculator.isCovered(s1, e1, ec, bogotaZone)).isTrue();

        // Turno antes de validFrom (2026-11-09 08:00 a 16:00 Bogota)
        Instant s2 = LocalDate.of(2026, 11, 9).atTime(8, 0).atZone(bogotaZone).toInstant();
        Instant e2 = LocalDate.of(2026, 11, 9).atTime(16, 0).atZone(bogotaZone).toInstant();
        assertThat(CertificationValidityCalculator.isCovered(s2, e2, ec, bogotaZone)).isFalse();

        // Turno después de validUntil (2026-11-16 08:00 a 16:00 Bogota)
        Instant s3 = LocalDate.of(2026, 11, 16).atTime(8, 0).atZone(bogotaZone).toInstant();
        Instant e3 = LocalDate.of(2026, 11, 16).atTime(16, 0).atZone(bogotaZone).toInstant();
        assertThat(CertificationValidityCalculator.isCovered(s3, e3, ec, bogotaZone)).isFalse();
    }

    @Test
    @DisplayName("4. Turno nocturno con vencimiento el mismo día de inicio: rechazado por expirar a medianoche")
    void nightShiftExpiringAtMidnightRejected() {
        // Válido hasta el 15 de noviembre inclusivo
        LocalDate validFrom = LocalDate.of(2026, 11, 1);
        LocalDate validUntil = LocalDate.of(2026, 11, 15);
        EmployeeCertification ec = EmployeeCertification.grant(orgId, empId, certId, validFrom, validUntil, now);

        // Turno nocturno del 15 de noviembre: 22:00 a 06:00 del 16 de noviembre
        Instant startsAt = LocalDate.of(2026, 11, 15).atTime(22, 0).atZone(bogotaZone).toInstant();
        Instant endsAt = LocalDate.of(2026, 11, 16).atTime(6, 0).atZone(bogotaZone).toInstant();

        // Expira a las 00:00 del 16 -> el turno queda desprotegido de 00:00 a 06:00
        assertThat(CertificationValidityCalculator.isCovered(startsAt, endsAt, ec, bogotaZone)).isFalse();
    }

    @Test
    @DisplayName("5. Seamless Coverage: Renovación consecutiva sin huecos cubre turno nocturno de fin de año")
    void seamlessCoverageConsecutiveRenewals() {
        // Acreditación 1: año 2026 completo (hasta 2026-12-31 inclusivo)
        EmployeeCertification a1 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), now
        );

        // Acreditación 2 (Renovación futura): año 2027 completo (desde 2027-01-01)
        EmployeeCertification a2 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), now
        );

        // Turno nocturno de Nochevieja: 31 de diciembre 22:00 a 1 de enero 06:00
        Instant startsAt = LocalDate.of(2026, 12, 31).atTime(22, 0).atZone(bogotaZone).toInstant();
        Instant endsAt = LocalDate.of(2027, 1, 1).atTime(6, 0).atZone(bogotaZone).toInstant();

        // Individualmente ninguna de las dos cubre el turno completo:
        assertThat(CertificationValidityCalculator.isCovered(startsAt, endsAt, a1, bogotaZone)).isFalse();
        assertThat(CertificationValidityCalculator.isCovered(startsAt, endsAt, a2, bogotaZone)).isFalse();

        // En conjunto, la unión continua cubre el turno completo sin huecos:
        assertThat(CertificationValidityCalculator.isCoveredByActiveAccreditations(
                startsAt, endsAt, List.of(a1, a2), bogotaZone
        )).isTrue();
    }

    @Test
    @DisplayName("6. Periodos con hueco de 1 día: turno nocturno que cruza el hueco es rechazado")
    void gapBetweenAccreditationsRejectsCrossingShift() {
        // Acreditación 1 vence el 30 de diciembre
        EmployeeCertification a1 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 30), now
        );

        // Acreditación 2 empieza el 1 de enero (hay un hueco el 31 de diciembre)
        EmployeeCertification a2 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), now
        );

        Instant startsAt = LocalDate.of(2026, 12, 30).atTime(22, 0).atZone(bogotaZone).toInstant();
        Instant endsAt = LocalDate.of(2026, 12, 31).atTime(6, 0).atZone(bogotaZone).toInstant();

        assertThat(CertificationValidityCalculator.isCoveredByActiveAccreditations(
                startsAt, endsAt, List.of(a1, a2), bogotaZone
        )).isFalse();
    }

    @Test
    @DisplayName("7. Acreditación revocada no contribuye a la cobertura continua")
    void revokedAccreditationDoesNotContributeToCoverage() {
        EmployeeCertification a1 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), now
        );
        EmployeeCertification revokedA1 = a1.revoke(UUID.randomUUID(), "Revocada", now.plusSeconds(10));

        EmployeeCertification a2 = EmployeeCertification.grant(
                orgId, empId, certId,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), now
        );

        Instant startsAt = LocalDate.of(2026, 12, 31).atTime(22, 0).atZone(bogotaZone).toInstant();
        Instant endsAt = LocalDate.of(2027, 1, 1).atTime(6, 0).atZone(bogotaZone).toInstant();

        assertThat(CertificationValidityCalculator.isCoveredByActiveAccreditations(
                startsAt, endsAt, List.of(revokedA1, a2), bogotaZone
        )).isFalse();
    }

    @Test
    @DisplayName("8. Transición de horario de verano (DST) en Europe/Madrid se calcula con exactitud")
    void daylightSavingTimeTransitionHandledCorrectly() {
        // En Madrid, el cambio de hora de otoño ocurre el último domingo de octubre (2026-10-25).
        LocalDate validFrom = LocalDate.of(2026, 10, 20);
        LocalDate validUntil = LocalDate.of(2026, 10, 26);

        CertificationValidityCalculator.UtcInterval interval =
                CertificationValidityCalculator.toUtcInterval(validFrom, validUntil, madridZone);

        // Inicio: 2026-10-20 00:00 Madrid (CEST = UTC+2) -> 2026-10-19 22:00:00Z
        assertThat(interval.start()).isEqualTo(Instant.parse("2026-10-19T22:00:00Z"));
        // Fin inclusivo 26 -> cota exclusiva 2026-10-27 00:00 Madrid (CET = UTC+1 tras el cambio) -> 2026-10-26 23:00:00Z
        assertThat(interval.endExclusive()).isEqualTo(Instant.parse("2026-10-26T23:00:00Z"));

        // Turno el día 25 (día de 25 horas) cubierto perfectamente
        Instant shiftStarts = LocalDate.of(2026, 10, 25).atTime(10, 0).atZone(madridZone).toInstant();
        Instant shiftEnds = LocalDate.of(2026, 10, 25).atTime(18, 0).atZone(madridZone).toInstant();
        assertThat(interval.containsInterval(shiftStarts, shiftEnds)).isTrue();
    }

    @Test
    @DisplayName("9. Detección de solapamiento de fechas con doDatesOverlap")
    void datesOverlapDetection() {
        LocalDate f1 = LocalDate.of(2026, 1, 1);
        LocalDate u1 = LocalDate.of(2026, 12, 31);

        // Consecutivas sin hueco: [2026-01-01, 2026-12-31] y [2027-01-01, 2027-12-31] -> NO se solapan
        assertThat(CertificationValidityCalculator.doDatesOverlap(
                f1, u1, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31)
        )).isFalse();

        // Solapadas: [2026-01-01, 2026-12-31] y [2026-06-01, 2027-06-01] -> SÍ se solapan
        assertThat(CertificationValidityCalculator.doDatesOverlap(
                f1, u1, LocalDate.of(2026, 6, 1), LocalDate.of(2027, 6, 1)
        )).isTrue();

        // Indefinida solapada con rango futuro
        assertThat(CertificationValidityCalculator.doDatesOverlap(
                f1, null, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31)
        )).isTrue();

        // Rango pasado y nuevo rango futuro disjuntos
        assertThat(CertificationValidityCalculator.doDatesOverlap(
                LocalDate.of(2025, 1, 1), LocalDate.of(2025, 6, 30),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)
        )).isFalse();
    }
}
