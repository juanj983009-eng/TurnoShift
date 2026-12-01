package com.turnoshift.certification.infrastructure.persistence;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationCodeAlreadyExistsException;
import com.turnoshift.certification.domain.EmployeeCertification;
import com.turnoshift.certification.domain.EmployeeCertificationStatus;
import com.turnoshift.certification.domain.PositionCertificationRequirement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@DisplayName("IT: Persistencia JDBC de Certificaciones, Requisitos y Acreditaciones (Entrega 2.1)")
class JdbcCertificationRepositoryIT {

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
    private JdbcCertificationRepository certificationRepository;

    @Autowired
    private JdbcPositionCertificationRequirementRepository requirementRepository;

    @Autowired
    private JdbcEmployeeCertificationRepository employeeCertificationRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID orgA;
    private UUID orgB;
    private UUID userAdminA;
    private UUID siteA;
    private UUID positionA1;
    private UUID positionA2;
    private UUID employeeA;
    private final Instant now = Instant.parse("2026-11-09T12:00:00Z");

    @BeforeEach
    void setUpData() {
        orgA = UUID.randomUUID();
        orgB = UUID.randomUUID();
        userAdminA = UUID.randomUUID();
        siteA = UUID.randomUUID();
        positionA1 = UUID.randomUUID();
        positionA2 = UUID.randomUUID();
        employeeA = UUID.randomUUID();

        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        // Crear organizaciones
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Empresa Cert A', 'ACTIVA', 'America/Bogota', 20, 2)
                """, orgA, "ORG-A-" + suffix);
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Empresa Cert B', 'ACTIVA', 'America/Bogota', 20, 2)
                """, orgB, "ORG-B-" + suffix);

        // Usuario admin
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code)
                VALUES (?, ?, ?, ?, 'Admin Test', 'ADMINISTRADOR')
                """, userAdminA, orgA, "admin_" + suffix + "@test.com", "admin_" + suffix + "@test.com");

        // Sede
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, 'SED-1', 'Sede Central', 1, 1)
                """, siteA, orgA);

        // Puestos
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name)
                VALUES (?, ?, 'COC-01', 'Cocinero')
                """, positionA1, orgA);
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name)
                VALUES (?, ?, 'REP-01', 'Repartidor')
                """, positionA2, orgA);

        // Colaborador
        jdbc.update("""
                INSERT INTO employees (id, organization_id, site_id, position_id, code, display_name)
                VALUES (?, ?, ?, ?, 'EMP-01', 'Carlos Gómez')
                """, employeeA, orgA, siteA, positionA1);
    }

    // =========================================================================
    // 1. Pruebas de JdbcCertificationRepository
    // =========================================================================

    @Test
    @DisplayName("Insertar y consultar certificación por ID y por código con aislamiento multi-tenant")
    void insertAndFindCertification() {
        Certification cert = Certification.create(orgA, "SAN-01", "Carné de Sanidad", "Descripción opcional", now);
        certificationRepository.insert(cert);

        Optional<Certification> foundById = certificationRepository.findById(orgA, cert.id());
        assertThat(foundById).isPresent();
        assertThat(foundById.get().code()).isEqualTo("SAN-01");
        assertThat(foundById.get().name()).isEqualTo("Carné de Sanidad");
        assertThat(foundById.get().description()).isEqualTo("Descripción opcional");
        assertThat(foundById.get().isActive()).isTrue();
        assertThat(foundById.get().lockVersion()).isEqualTo(0L);

        Optional<Certification> foundByCode = certificationRepository.findByCode(orgA, "SAN-01");
        assertThat(foundByCode).isPresent();
        assertThat(foundByCode.get().id()).isEqualTo(cert.id());

        // Aislamiento: Org B no puede consultar la certificación de Org A
        assertThat(certificationRepository.findById(orgB, cert.id())).isEmpty();
        assertThat(certificationRepository.findByCode(orgB, "SAN-01")).isEmpty();
    }

    @Test
    @DisplayName("Rechaza inserción duplicada de código en la misma organización lanzando CertificationCodeAlreadyExistsException")
    void duplicateCodeInSameOrg() {
        Certification cert1 = Certification.create(orgA, "SAN-01", "Carné de Sanidad", null, now);
        certificationRepository.insert(cert1);

        Certification cert2 = Certification.create(orgA, "SAN-01", "Otro Título", null, now);
        assertThatThrownBy(() -> certificationRepository.insert(cert2))
                .isInstanceOf(CertificationCodeAlreadyExistsException.class);
    }

    @Test
    @DisplayName("Actualización con control de concurrencia optimista en certificaciones")
    void updateCertificationOptimisticLocking() {
        Certification cert = Certification.create(orgA, "SAN-01", "Carné de Sanidad", null, now);
        certificationRepository.insert(cert);

        Instant later = now.plusSeconds(300);
        Certification updated = cert.update("Carné Sanitario Actualizado", "Nueva Desc", later);

        // Intento con expectedLockVersion errónea (stale version)
        Optional<Certification> failed = certificationRepository.update(updated, 999L);
        assertThat(failed).isEmpty();

        // Intento con expectedLockVersion correcta (0L)
        Optional<Certification> success = certificationRepository.update(updated, 0L);
        assertThat(success).isPresent();
        assertThat(success.get().name()).isEqualTo("Carné Sanitario Actualizado");
        assertThat(success.get().lockVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Listado de certificaciones con filtro de estado activo/inactivo")
    void listCertificationsWithActiveFilter() {
        Certification c1 = Certification.create(orgA, "CERT-01", "Cert 1", null, now);
        Certification c2 = Certification.create(orgA, "CERT-02", "Cert 2", null, now).changeStatus(false, now);
        certificationRepository.insert(c1);
        certificationRepository.insert(c2);

        List<Certification> all = certificationRepository.findAll(orgA, null);
        assertThat(all).hasSize(2);

        List<Certification> activeOnly = certificationRepository.findAll(orgA, true);
        assertThat(activeOnly).hasSize(1);
        assertThat(activeOnly.get(0).code()).isEqualTo("CERT-01");

        List<Certification> inactiveOnly = certificationRepository.findAll(orgA, false);
        assertThat(inactiveOnly).hasSize(1);
        assertThat(inactiveOnly.get(0).code()).isEqualTo("CERT-02");
    }

    // =========================================================================
    // 2. Pruebas de JdbcPositionCertificationRequirementRepository
    // =========================================================================

    @Test
    @DisplayName("Gestión de requisitos por puesto: adición, listado, reemplazo atómico y consulta inversa")
    void positionRequirementsManagement() {
        Certification c1 = Certification.create(orgA, "REQ-01", "Req 1", null, now);
        Certification c2 = Certification.create(orgA, "REQ-02", "Req 2", null, now);
        certificationRepository.insert(c1);
        certificationRepository.insert(c2);

        // Puesto sin requisitos retorna lista vacía
        List<PositionCertificationRequirement> emptyReqs = requirementRepository.findByPositionId(orgA, positionA1);
        assertThat(emptyReqs).isEmpty();

        // Agregar requisito individual
        PositionCertificationRequirement req1 = PositionCertificationRequirement.create(orgA, positionA1, c1.id(), userAdminA, now);
        requirementRepository.addRequirement(req1);

        List<PositionCertificationRequirement> reqs = requirementRepository.findByPositionId(orgA, positionA1);
        assertThat(reqs).hasSize(1);
        assertThat(reqs.get(0).certificationId()).isEqualTo(c1.id());

        // Consulta agrupada por puestos
        Map<UUID, Set<UUID>> grouped = requirementRepository.findRequirementsByPositionIds(orgA, Set.of(positionA1, positionA2));
        assertThat(grouped).containsOnlyKeys(positionA1);
        assertThat(grouped.get(positionA1)).containsExactly(c1.id());

        // Reemplazo atómico de requisitos
        requirementRepository.replaceRequirements(orgA, positionA1, Set.of(c1.id(), c2.id()), userAdminA, now);
        List<PositionCertificationRequirement> replaced = requirementRepository.findByPositionId(orgA, positionA1);
        assertThat(replaced).hasSize(2);

        // Consulta inversa: puestos que requieren c1
        List<UUID> posForC1 = requirementRepository.findPositionIdsByCertificationId(orgA, c1.id());
        assertThat(posForC1).containsExactly(positionA1);

        // Remoción individual
        requirementRepository.removeRequirement(orgA, positionA1, c2.id());
        List<PositionCertificationRequirement> remaining = requirementRepository.findByPositionId(orgA, positionA1);
        assertThat(remaining).hasSize(1);
        assertThat(remaining.get(0).certificationId()).isEqualTo(c1.id());
    }

    // =========================================================================
    // 3. Pruebas de JdbcEmployeeCertificationRepository
    // =========================================================================

    @Test
    @DisplayName("Persistencia de acreditación actual y renovación futura sin perder historial ni invalidar anticipadamente la actual")
    void currentAccreditationAndFutureRenewalCoexistence() {
        Certification cert = Certification.create(orgA, "CPR-01", "Primeros Auxilios", null, now);
        certificationRepository.insert(cert);

        LocalDate period1From = LocalDate.of(2026, 1, 1);
        LocalDate period1Until = LocalDate.of(2026, 12, 31);
        EmployeeCertification currentCert = EmployeeCertification.grant(
                orgA, employeeA, cert.id(), period1From, period1Until, now
        );
        employeeCertificationRepository.insert(currentCert);

        // Registrar renovación futura para el año 2027 sin tocar ni revocar la actual
        LocalDate period2From = LocalDate.of(2027, 1, 1);
        LocalDate period2Until = LocalDate.of(2027, 12, 31);
        EmployeeCertification futureRenewal = EmployeeCertification.grant(
                orgA, employeeA, cert.id(), period2From, period2Until, now.plusSeconds(60)
        );
        employeeCertificationRepository.insert(futureRenewal);

        // Ambas existen simultáneamente con estado ACTIVE
        List<EmployeeCertification> activeCerts = employeeCertificationRepository.findActiveByEmployeeAndCertification(
                orgA, employeeA, cert.id()
        );
        assertThat(activeCerts).hasSize(2);
        assertThat(activeCerts.get(0).validFrom()).isEqualTo(period1From);
        assertThat(activeCerts.get(0).validUntil()).isEqualTo(period1Until);
        assertThat(activeCerts.get(0).status()).isEqualTo(EmployeeCertificationStatus.ACTIVE);

        assertThat(activeCerts.get(1).validFrom()).isEqualTo(period2From);
        assertThat(activeCerts.get(1).validUntil()).isEqualTo(period2Until);
        assertThat(activeCerts.get(1).status()).isEqualTo(EmployeeCertificationStatus.ACTIVE);

        // Historial total del empleado
        List<EmployeeCertification> allHistory = employeeCertificationRepository.findByEmployeeId(orgA, employeeA);
        assertThat(allHistory).hasSize(2);
    }

    @Test
    @DisplayName("Actualización de vigencia y revocación con auditoría completa y concurrencia optimista")
    void employeeCertificationUpdateAndRevocation() {
        Certification cert = Certification.create(orgA, "FORK-01", "Operador de Montacargas", null, now);
        certificationRepository.insert(cert);

        EmployeeCertification ec = EmployeeCertification.grant(
                orgA, employeeA, cert.id(), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 30), now
        );
        employeeCertificationRepository.insert(ec);

        // 1. Extender vigencia bajo versión 0L
        EmployeeCertification extended = ec.updateValidity(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), now.plusSeconds(100)
        );
        Optional<EmployeeCertification> updatedOpt = employeeCertificationRepository.update(extended, 0L);
        assertThat(updatedOpt).isPresent();
        assertThat(updatedOpt.get().validUntil()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(updatedOpt.get().lockVersion()).isEqualTo(1L);

        // 2. Revocar bajo versión 1L
        Instant revokeTime = now.plusSeconds(500);
        EmployeeCertification revoked = updatedOpt.get().revoke(userAdminA, "Retiro judicial de carné", revokeTime);

        // Conflicto de versión si enviamos versión antigua (0L)
        Optional<EmployeeCertification> staleRevoke = employeeCertificationRepository.update(revoked, 0L);
        assertThat(staleRevoke).isEmpty();

        // Revocación exitosa con versión correcta (1L)
        Optional<EmployeeCertification> successfulRevoke = employeeCertificationRepository.update(revoked, 1L);
        assertThat(successfulRevoke).isPresent();
        assertThat(successfulRevoke.get().status()).isEqualTo(EmployeeCertificationStatus.REVOKED);
        assertThat(successfulRevoke.get().revokedByUserId()).isEqualTo(userAdminA);
        assertThat(successfulRevoke.get().revocationReason()).isEqualTo("Retiro judicial de carné");
        assertThat(successfulRevoke.get().lockVersion()).isEqualTo(2L);

        // Ya no aparece en las activas
        List<EmployeeCertification> activeAfterRevoke = employeeCertificationRepository.findActiveByEmployeeId(orgA, employeeA);
        assertThat(activeAfterRevoke).isEmpty();

        // Pero se conserva intacta en el historial general
        List<EmployeeCertification> fullHistory = employeeCertificationRepository.findByEmployeeId(orgA, employeeA);
        assertThat(fullHistory).hasSize(1);
        assertThat(fullHistory.get(0).status()).isEqualTo(EmployeeCertificationStatus.REVOKED);
    }
}
