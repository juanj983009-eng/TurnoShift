package com.turnoshift.certification.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: Entidad de dominio Certification")
class CertificationTest {

    private final UUID orgId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-09T10:00:00Z");

    @Test
    @DisplayName("Crea exitosamente una certificación con datos válidos normalizados")
    void createSuccess() {
        Certification cert = Certification.create(
                orgId,
                "  san-01_a  ",
                "  Carné de Manipulador de Alimentos  ",
                "  Requerido por sanidad para personal de cocina  ",
                now
        );

        assertThat(cert.id()).isNotNull();
        assertThat(cert.organizationId()).isEqualTo(orgId);
        assertThat(cert.code()).isEqualTo("SAN-01_A");
        assertThat(cert.name()).isEqualTo("Carné de Manipulador de Alimentos");
        assertThat(cert.description()).isEqualTo("Requerido por sanidad para personal de cocina");
        assertThat(cert.isActive()).isTrue();
        assertThat(cert.lockVersion()).isEqualTo(0L);
        assertThat(cert.createdAt()).isEqualTo(now);
        assertThat(cert.updatedAt()).isEqualTo(now);
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "", "   ", "CODIGO_CON_MAS_DE_TREINTA_Y_DOS_CARACTERES_INVALIDOS"})
    @DisplayName("Rechaza códigos con longitud fuera de rango (2 a 32)")
    void invalidCodeLength(String invalidCode) {
        assertThatThrownBy(() -> Certification.create(orgId, invalidCode, "Nombre Válido", null, now))
                .isInstanceOf(InvalidCertificationDataException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SAN 01", "SAN.01", "SAN/01", "SAN@01", "SAN#01"})
    @DisplayName("Rechaza códigos con caracteres especiales no permitidos")
    void invalidCodeCharacters(String invalidCode) {
        assertThatThrownBy(() -> Certification.create(orgId, invalidCode, "Nombre Válido", null, now))
                .isInstanceOf(InvalidCertificationDataException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AB", "  ab  ", "SAN-01", "MANIP_ALIM_2026", "CPR-LEVEL-1"})
    @DisplayName("Acepta códigos alfanuméricos válidos con guiones y guiones bajos")
    void validCodes(String validCode) {
        Certification cert = Certification.create(orgId, validCode, "Nombre Válido", null, now);
        assertThat(cert.code()).isEqualTo(validCode.trim().toUpperCase());
    }

    @Test
    @DisplayName("Actualiza nombre y descripción incrementando lock_version")
    void updateSuccess() {
        Certification cert = Certification.create(orgId, "SAN-01", "Nombre Original", "Desc Original", now);
        Instant later = now.plusSeconds(3600);

        Certification updated = cert.update("Nuevo Nombre", "Nueva Descripción", later);

        assertThat(updated.id()).isEqualTo(cert.id());
        assertThat(updated.name()).isEqualTo("Nuevo Nombre");
        assertThat(updated.description()).isEqualTo("Nueva Descripción");
        assertThat(updated.lockVersion()).isEqualTo(1L);
        assertThat(updated.updatedAt()).isEqualTo(later);
        assertThat(updated.createdAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("Alterna estado activo/inactivo incrementando lock_version")
    void changeStatusSuccess() {
        Certification cert = Certification.create(orgId, "SAN-01", "Nombre", null, now);
        Instant later = now.plusSeconds(3600);

        Certification deactivated = cert.changeStatus(false, later);
        assertThat(deactivated.isActive()).isFalse();
        assertThat(deactivated.lockVersion()).isEqualTo(1L);

        Certification reactivated = deactivated.changeStatus(true, later.plusSeconds(60));
        assertThat(reactivated.isActive()).isTrue();
        assertThat(reactivated.lockVersion()).isEqualTo(2L);
    }
}
