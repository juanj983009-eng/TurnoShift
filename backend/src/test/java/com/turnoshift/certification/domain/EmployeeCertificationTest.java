package com.turnoshift.certification.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: Entidad de dominio EmployeeCertification")
class EmployeeCertificationTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID certId = UUID.randomUUID();
    private final UUID adminUserId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-09T10:00:00Z");
    private final ZoneId orgZone = ZoneId.of("America/Bogota");

    @Test
    @DisplayName("Concede acreditación con vigencia definida exitosamente")
    void grantDefinedValiditySuccess() {
        LocalDate validFrom = LocalDate.of(2026, 1, 1);
        LocalDate validUntil = LocalDate.of(2026, 12, 31);

        EmployeeCertification ec = EmployeeCertification.grant(
                orgId, employeeId, certId, validFrom, validUntil, now
        );

        assertThat(ec.id()).isNotNull();
        assertThat(ec.organizationId()).isEqualTo(orgId);
        assertThat(ec.employeeId()).isEqualTo(employeeId);
        assertThat(ec.certificationId()).isEqualTo(certId);
        assertThat(ec.validFrom()).isEqualTo(validFrom);
        assertThat(ec.validUntil()).isEqualTo(validUntil);
        assertThat(ec.status()).isEqualTo(EmployeeCertificationStatus.ACTIVE);
        assertThat(ec.isActive()).isTrue();
        assertThat(ec.isRevoked()).isFalse();
        assertThat(ec.revokedAt()).isNull();
        assertThat(ec.revokedByUserId()).isNull();
        assertThat(ec.revocationReason()).isNull();
        assertThat(ec.lockVersion()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Concede acreditación con vigencia permanente (validUntil null) exitosamente")
    void grantPermanentValiditySuccess() {
        LocalDate validFrom = LocalDate.of(2026, 1, 1);

        EmployeeCertification ec = EmployeeCertification.grant(
                orgId, employeeId, certId, validFrom, null, now
        );

        assertThat(ec.validUntil()).isNull();
        assertThat(ec.isActive()).isTrue();
    }

    @Test
    @DisplayName("Rechaza acreditación si validUntil es anterior a validFrom")
    void rejectInvertedDates() {
        LocalDate validFrom = LocalDate.of(2026, 6, 1);
        LocalDate validUntil = LocalDate.of(2026, 5, 31);

        assertThatThrownBy(() -> EmployeeCertification.grant(orgId, employeeId, certId, validFrom, validUntil, now))
                .isInstanceOf(InvalidEmployeeCertificationDataException.class)
                .hasMessageContaining("no puede ser anterior");
    }

    @Test
    @DisplayName("Actualiza vigencia e incrementa lockVersion")
    void updateValiditySuccess() {
        EmployeeCertification ec = EmployeeCertification.grant(
                orgId, employeeId, certId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 30), now
        );

        LocalDate newFrom = LocalDate.of(2026, 1, 1);
        LocalDate newUntil = LocalDate.of(2026, 12, 31);
        Instant later = now.plusSeconds(3600);

        EmployeeCertification updated = ec.updateValidity(newFrom, newUntil, later);

        assertThat(updated.validUntil()).isEqualTo(newUntil);
        assertThat(updated.lockVersion()).isEqualTo(1L);
        assertThat(updated.updatedAt()).isEqualTo(later);
    }

    @Test
    @DisplayName("Revoca acreditación registrando auditoría e incrementa lockVersion")
    void revokeSuccess() {
        EmployeeCertification ec = EmployeeCertification.grant(
                orgId, employeeId, certId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), now
        );

        Instant revocationTime = now.plusSeconds(7200);
        EmployeeCertification revoked = ec.revoke(adminUserId, "Pérdida sobrevenida de licencia", revocationTime);

        assertThat(revoked.status()).isEqualTo(EmployeeCertificationStatus.REVOKED);
        assertThat(revoked.isActive()).isFalse();
        assertThat(revoked.isRevoked()).isTrue();
        assertThat(revoked.revokedAt()).isEqualTo(revocationTime);
        assertThat(revoked.revokedByUserId()).isEqualTo(adminUserId);
        assertThat(revoked.revocationReason()).isEqualTo("Pérdida sobrevenida de licencia");
        assertThat(revoked.lockVersion()).isEqualTo(1L);

        // No se puede volver a revocar ni actualizar vigencia
        assertThatThrownBy(() -> revoked.revoke(adminUserId, "Otro motivo", revocationTime))
                .isInstanceOf(InvalidEmployeeCertificationDataException.class);
        assertThatThrownBy(() -> revoked.updateValidity(LocalDate.of(2026, 1, 1), null, revocationTime))
                .isInstanceOf(InvalidEmployeeCertificationDataException.class);
    }

    @Test
    @DisplayName("Evaluación temporal continua en zona horaria organizacional para turnos diurnos y nocturnos")
    void coversIntervalEvaluation() {
        // Acreditación válida desde el 2026-11-10 hasta el 2026-11-15 inclusivo
        LocalDate validFrom = LocalDate.of(2026, 11, 10);
        LocalDate validUntil = LocalDate.of(2026, 11, 15);
        EmployeeCertification ec = EmployeeCertification.grant(orgId, employeeId, certId, validFrom, validUntil, now);

        // Turno diurno dentro del rango (2026-11-12 08:00 a 16:00 local)
        Instant diurnoStarts = LocalDate.of(2026, 11, 12).atTime(8, 0).atZone(orgZone).toInstant();
        Instant diurnoEnds = LocalDate.of(2026, 11, 12).atTime(16, 0).atZone(orgZone).toInstant();
        assertThat(ec.coversInterval(diurnoStarts, diurnoEnds, orgZone)).isTrue();

        // Turno antes de la fecha de inicio (2026-11-09 14:00 a 22:00 local)
        Instant previoStarts = LocalDate.of(2026, 11, 9).atTime(14, 0).atZone(orgZone).toInstant();
        Instant previoEnds = LocalDate.of(2026, 11, 9).atTime(22, 0).atZone(orgZone).toInstant();
        assertThat(ec.coversInterval(previoStarts, previoEnds, orgZone)).isFalse();

        // Turno nocturno el último día de vigencia (2026-11-15 22:00 a 2026-11-16 06:00 local)
        // Vence a medianoche -> NO cubre el turno completo
        Instant nocturnoStarts = LocalDate.of(2026, 11, 15).atTime(22, 0).atZone(orgZone).toInstant();
        Instant nocturnoEnds = LocalDate.of(2026, 11, 16).atTime(6, 0).atZone(orgZone).toInstant();
        assertThat(ec.coversInterval(nocturnoStarts, nocturnoEnds, orgZone)).isFalse();

        // Turno nocturno un día antes (2026-11-14 22:00 a 2026-11-15 06:00 local)
        // Ambos extremos caen dentro de la vigencia (finaliza el día 15 a las 06:00, antes de las 23:59:59)
        Instant nocturnoValidoStarts = LocalDate.of(2026, 11, 14).atTime(22, 0).atZone(orgZone).toInstant();
        Instant nocturnoValidoEnds = LocalDate.of(2026, 11, 15).atTime(6, 0).atZone(orgZone).toInstant();
        assertThat(ec.coversInterval(nocturnoValidoStarts, nocturnoValidoEnds, orgZone)).isTrue();
    }
}
