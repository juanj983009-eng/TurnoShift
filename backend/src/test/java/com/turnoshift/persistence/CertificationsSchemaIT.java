package com.turnoshift.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prueba de integración del esquema relacional: verifica que la migración V36 se aplica
 * correctamente en despliegue con Testcontainers SQL Server y que se cumplen todas las
 * restricciones de integridad, claves compuestas multi-tenant y chequeos de vigencia.
 */
@SpringBootTest
@Testcontainers
@Transactional
@Rollback
@DisplayName("IT: Schema Certificaciones y Requisitos (V36)")
class CertificationsSchemaIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    @DynamicPropertySource
    static void configurarDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL_SERVER::getJdbcUrl);
        registry.add("spring.datasource.username", SQL_SERVER::getUsername);
        registry.add("spring.datasource.password", SQL_SERVER::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
    }

    @Autowired
    private JdbcTemplate jdbc;

    // Helpers
    private String insertarOrganizacion(String code, String displayName) {
        String orgId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, ?, 'ACTIVA', 'America/Bogota', 10, 2)
                """, orgId, code, displayName);
        return orgId;
    }

    private String insertarSede(String orgId, String code, String name) {
        String siteId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, ?, ?, 1, 1)
                """, siteId, orgId, code, name);
        return siteId;
    }

    private String insertarPuesto(String orgId, String code, String name) {
        String posId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name)
                VALUES (?, ?, ?, ?)
                """, posId, orgId, code, name);
        return posId;
    }

    private String insertarColaborador(String orgId, String siteId, String posId, String code, String name) {
        String empId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, site_id, position_id, code, display_name)
                VALUES (?, ?, ?, ?, ?, ?)
                """, empId, orgId, siteId, posId, code, name);
        return empId;
    }

    private String insertarUsuario(String orgId, String email, String role) {
        String userId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code)
                VALUES (?, ?, ?, ?, ?, ?)
                """, userId, orgId, email, email.toLowerCase(), "Usuario Test", role);
        return userId;
    }

    @Test
    @DisplayName("Tablas certifications, position_certification_requirements y employee_certifications existen con tipos y collation BIN2")
    void tablasYCollationExisten() {
        Integer certsTable = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'certifications' AND TABLE_TYPE = 'BASE TABLE'",
                Integer.class);
        assertThat(certsTable).isEqualTo(1);

        Integer reqsTable = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'position_certification_requirements' AND TABLE_TYPE = 'BASE TABLE'",
                Integer.class);
        assertThat(reqsTable).isEqualTo(1);

        Integer empCertsTable = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'employee_certifications' AND TABLE_TYPE = 'BASE TABLE'",
                Integer.class);
        assertThat(empCertsTable).isEqualTo(1);

        String collation = jdbc.queryForObject("""
                SELECT collation_name
                FROM sys.columns
                WHERE object_id = OBJECT_ID('certifications')
                  AND name = 'code'
                """, String.class);
        assertThat(collation).isEqualTo("Latin1_General_100_BIN2");
    }

    @Test
    @DisplayName("Unicidad de código de certificación por organización y aislamiento multi-tenant")
    void unicidadCodigoYAislamiento() {
        String orgA = insertarOrganizacion("ORG-CERT-A", "Empresa Cert A");
        String orgB = insertarOrganizacion("ORG-CERT-B", "Empresa Cert B");

        String certA = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'MANIP-01', 'Manipulación de Alimentos')
                """, certA, orgA);

        // Misma organización con el mismo código -> Violación de clave única
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'MANIP-01', 'Otro Nombre')
                """, UUID.randomUUID().toString(), orgA))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Otra organización con el mismo código -> Permitido
        String certB = UUID.randomUUID().toString();
        int inserted = jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'MANIP-01', 'Manipulación en Org B')
                """, certB, orgB);
        assertThat(inserted).isEqualTo(1);
    }

    @Test
    @DisplayName("Restricciones de formato en código y nombre de certificación")
    void restriccionesFormatoCertificacion() {
        String orgId = insertarOrganizacion("ORG-FMT", "Empresa Formato");

        // Código menor a 2 caracteres
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'A', 'Nombre Válido')
                """, UUID.randomUUID().toString(), orgId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Código con espacios
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'SAN 01', 'Nombre Válido')
                """, UUID.randomUUID().toString(), orgId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Nombre vacío o muy corto
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'SAN-01', '  ')
                """, UUID.randomUUID().toString(), orgId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("Clave foránea compuesta en position_certification_requirements impide cruces de organización")
    void fkCompuestaRequisitosPuesto() {
        String orgA = insertarOrganizacion("ORG-REQ-A", "Empresa Req A");
        String orgB = insertarOrganizacion("ORG-REQ-B", "Empresa Req B");

        String posA = insertarPuesto(orgA, "POS-A", "Puesto A");
        String userA = insertarUsuario(orgA, "adminA@test.com", "ADMINISTRADOR");

        String certB = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'CERT-B', 'Certificación en Org B')
                """, certB, orgB);

        // Intentar exigir en puesto de Org A una certificación perteneciente a Org B
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO position_certification_requirements (organization_id, position_id, certification_id, created_by_user_id)
                VALUES (?, ?, ?, ?)
                """, orgA, posA, certB, userA))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("employee_certifications valida que valid_until >= valid_from y coherencia de revocación")
    void restriccionesFechasYRevocacionAcreditacion() {
        String orgId = insertarOrganizacion("ORG-EMP-CERT", "Empresa Acreditaciones");
        String siteId = insertarSede(orgId, "SED-1", "Sede Central");
        String posId = insertarPuesto(orgId, "COC-01", "Cocinero");
        String empId = insertarColaborador(orgId, siteId, posId, "EMP-001", "Juan Pérez");
        String userId = insertarUsuario(orgId, "admin@test.com", "ADMINISTRADOR");

        String certId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO certifications (id, organization_id, code, name)
                VALUES (?, ?, 'SAN-01', 'Sanidad')
                """, certId, orgId);

        // 1. Fecha fin menor a fecha inicio -> Rechazo
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_certifications (id, organization_id, employee_id, certification_id, valid_from, valid_until)
                VALUES (?, ?, ?, ?, '2026-12-31', '2026-01-01')
                """, UUID.randomUUID().toString(), orgId, empId, certId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 2. Estado ACTIVE con campos de revocación -> Rechazo por chk_emp_cert_revocation_consistency
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_certifications (id, organization_id, employee_id, certification_id, valid_from, status, revoked_at, revoked_by_user_id)
                VALUES (?, ?, ?, ?, '2026-01-01', 'ACTIVE', SYSUTCDATETIME(), ?)
                """, UUID.randomUUID().toString(), orgId, empId, certId, userId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 3. Estado REVOKED sin usuario de revocación -> Rechazo por chk_emp_cert_revocation_consistency
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_certifications (id, organization_id, employee_id, certification_id, valid_from, status, revoked_at)
                VALUES (?, ?, ?, ?, '2026-01-01', 'REVOKED', SYSUTCDATETIME())
                """, UUID.randomUUID().toString(), orgId, empId, certId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 4. Inserción válida de acreditación activa con fechas correctas
        int inserted = jdbc.update("""
                INSERT INTO employee_certifications (id, organization_id, employee_id, certification_id, valid_from, valid_until)
                VALUES (?, ?, ?, ?, '2026-01-01', '2026-12-31')
                """, UUID.randomUUID().toString(), orgId, empId, certId);
        assertThat(inserted).isEqualTo(1);
    }
}
