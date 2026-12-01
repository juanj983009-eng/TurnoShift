package com.turnoshift.persistence;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Migración V34→V35 Base Relacional Multisede y Compatibilidad (Entrega 1.1)")
class MultisiteRelationalBaseMigrationIT {

    private static final String MASTER_URL = "jdbc:sqlserver://localhost:11433;databaseName=master;encrypt=false";
    private static final String ISOLATED_DB_NAME = "turnoshift_v35_multisite_test";
    private static final String ISOLATED_URL = "jdbc:sqlserver://localhost:11433;databaseName=" + ISOLATED_DB_NAME + ";encrypt=false";
    private static final String DB_USER = "sa";
    private static final String DB_PASS = "ST%2EF@97CDL@JRf2XkKupVb";

    private static JdbcTemplate masterJdbc;
    private static JdbcTemplate isolatedJdbc;
    private static JdbcOrganizationConfigurationRepository configurationRepository;

    // Identificadores de prueba en Org A
    private static final UUID ORG_A_ID = UUID.randomUUID();
    private static final UUID SITE_A_ID = UUID.randomUUID();
    private static final UUID POS_A_ID = UUID.randomUUID();
    private static final UUID EMP_A1_ID = UUID.randomUUID();
    private static final UUID EMP_A2_ID = UUID.randomUUID();
    private static final UUID USER_ADMIN_A_ID = UUID.randomUUID();
    private static final UUID USER_SUP_NO_EMP_A_ID = UUID.randomUUID();
    private static final UUID USER_SUP_WITH_EMP_A_ID = UUID.randomUUID();
    private static final UUID USER_COLAB_A_ID = UUID.randomUUID();

    // Identificadores de prueba en Org B
    private static final UUID ORG_B_ID = UUID.randomUUID();
    private static final UUID SITE_B_ID = UUID.randomUUID();
    private static final UUID USER_SUP_NO_EMP_B_ID = UUID.randomUUID();

    @BeforeAll
    static void setUpAndMigrate() {
        DriverManagerDataSource masterDataSource = new DriverManagerDataSource();
        masterDataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        masterDataSource.setUrl(MASTER_URL);
        masterDataSource.setUsername(DB_USER);
        masterDataSource.setPassword(DB_PASS);
        masterJdbc = new JdbcTemplate(masterDataSource);

        // Recrear base de datos aislada
        masterJdbc.execute("IF DB_ID('" + ISOLATED_DB_NAME + "') IS NOT NULL " +
                "BEGIN ALTER DATABASE " + ISOLATED_DB_NAME + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; " +
                "DROP DATABASE " + ISOLATED_DB_NAME + "; END");
        masterJdbc.execute("CREATE DATABASE " + ISOLATED_DB_NAME);

        DriverManagerDataSource isolatedDataSource = new DriverManagerDataSource();
        isolatedDataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        isolatedDataSource.setUrl(ISOLATED_URL);
        isolatedDataSource.setUsername(DB_USER);
        isolatedDataSource.setPassword(DB_PASS);
        isolatedJdbc = new JdbcTemplate(isolatedDataSource);
        configurationRepository = new JdbcOrganizationConfigurationRepository(isolatedJdbc);

        // 1. Migrar base de datos hasta V34
        Flyway flywayV34 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("34")
                .load();
        flywayV34.migrate();

        // 2. Sembrar datos preexistentes en V34
        // Org A (max_active_sites = 1)
        isolatedJdbc.update("""
                INSERT INTO organizations (
                    id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites, lock_version
                ) VALUES (?, 'ORGA-V34', 'Organización Alfa Previa', 'ACTIVA', 'America/Bogota', 50, 1, 0);
                """, ORG_A_ID);

        isolatedJdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, lock_version)
                VALUES (?, ?, 'SITE-A-HQ', 'Sede Alfa Central', 1, 0);
                """, ORG_A_ID, SITE_A_ID);

        isolatedJdbc.update("""
                INSERT INTO positions (organization_id, id, code, name, is_active, lock_version)
                VALUES (?, ?, 'POS-MED', 'Médico', 1, 0);
                """, ORG_A_ID, POS_A_ID);

        isolatedJdbc.update("""
                INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version)
                VALUES (?, ?, 'EMP-001', 'Colaborador Uno', ?, ?, 1, 0);
                """, ORG_A_ID, EMP_A1_ID, POS_A_ID, SITE_A_ID);

        isolatedJdbc.update("""
                INSERT INTO employees (organization_id, id, code, display_name, position_id, site_id, is_active, lock_version)
                VALUES (?, ?, 'EMP-002', 'Colaborador Dos', ?, ?, 1, 0);
                """, ORG_A_ID, EMP_A2_ID, POS_A_ID, SITE_A_ID);

        // Usuarios en Org A
        isolatedJdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id)
                VALUES (?, ?, 'admin@alfa.test', 'admin@alfa.test', 'Admin Alfa', 'ADMINISTRADOR', 1, NULL);
                """, USER_ADMIN_A_ID, ORG_A_ID);

        isolatedJdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id)
                VALUES (?, ?, 'sup.noemp@alfa.test', 'sup.noemp@alfa.test', 'Supervisor Sin Empleado', 'SUPERVISOR', 1, NULL);
                """, USER_SUP_NO_EMP_A_ID, ORG_A_ID);

        isolatedJdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id)
                VALUES (?, ?, 'sup.emp@alfa.test', 'sup.emp@alfa.test', 'Supervisor Con Empleado', 'SUPERVISOR', 1, ?);
                """, USER_SUP_WITH_EMP_A_ID, ORG_A_ID, EMP_A1_ID);

        isolatedJdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id)
                VALUES (?, ?, 'colab@alfa.test', 'colab@alfa.test', 'Colaborador Alfa', 'COLABORADOR', 1, ?);
                """, USER_COLAB_A_ID, ORG_A_ID, EMP_A2_ID);

        // Org B (max_active_sites = 1)
        isolatedJdbc.update("""
                INSERT INTO organizations (
                    id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites, lock_version
                ) VALUES (?, 'ORGB-V34', 'Organización Beta Previa', 'ACTIVA', 'America/Bogota', 20, 1, 0);
                """, ORG_B_ID);

        isolatedJdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, lock_version)
                VALUES (?, ?, 'SITE-B-HQ', 'Sede Beta Central', 1, 0);
                """, ORG_B_ID, SITE_B_ID);

        isolatedJdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id)
                VALUES (?, ?, 'sup@beta.test', 'sup@beta.test', 'Supervisor Beta', 'SUPERVISOR', 1, NULL);
                """, USER_SUP_NO_EMP_B_ID, ORG_B_ID);

        // 3. Aplicar migración V35
        Flyway flywayV35 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("35")
                .load();
        flywayV35.migrate();
    }

    @AfterAll
    static void tearDown() {
        if (masterJdbc != null) {
            try {
                masterJdbc.execute("IF DB_ID('" + ISOLATED_DB_NAME + "') IS NOT NULL " +
                        "BEGIN ALTER DATABASE " + ISOLATED_DB_NAME + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; " +
                        "DROP DATABASE " + ISOLATED_DB_NAME + "; END");
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    @DisplayName("1. Conservación de datos y relaciones existentes tras aplicar V35")
    void datosPreexistentesSeConservan() {
        // Verificar organizaciones
        Map<String, Object> orgA = isolatedJdbc.queryForMap("SELECT code, max_active_sites FROM organizations WHERE id = ?", ORG_A_ID);
        assertThat(orgA.get("code")).isEqualTo("ORGA-V34");
        assertThat(((Number) orgA.get("max_active_sites")).intValue()).isEqualTo(1); // Límite comercial intacto

        Map<String, Object> orgB = isolatedJdbc.queryForMap("SELECT code, max_active_sites FROM organizations WHERE id = ?", ORG_B_ID);
        assertThat(orgB.get("code")).isEqualTo("ORGB-V34");
        assertThat(((Number) orgB.get("max_active_sites")).intValue()).isEqualTo(1);

        // Verificar empleados intactos
        Integer empCount = isolatedJdbc.queryForObject("SELECT COUNT(*) FROM employees WHERE organization_id = ?", Integer.class, ORG_A_ID);
        assertThat(empCount).isEqualTo(2);

        // Verificar usuarios intactos
        Integer userCount = isolatedJdbc.queryForObject("SELECT COUNT(*) FROM app_users WHERE organization_id = ?", Integer.class, ORG_A_ID);
        assertThat(userCount).isEqualTo(4);
    }

    @Test
    @DisplayName("2. Asignación determinista de is_primary = 1 a las sedes existentes")
    void sedesExistentesMarcadasComoPrincipales() {
        Boolean isPrimaryA = isolatedJdbc.queryForObject(
                "SELECT is_primary FROM sites WHERE id = ?", Boolean.class, SITE_A_ID);
        assertThat(isPrimaryA).isTrue();

        Boolean isPrimaryB = isolatedJdbc.queryForObject(
                "SELECT is_primary FROM sites WHERE id = ?", Boolean.class, SITE_B_ID);
        assertThat(isPrimaryB).isTrue();
    }

    @Test
    @DisplayName("3. Rechazo de dos sedes principales en la misma organización (índice único filtrado)")
    void rechazoDeDosSedesPrincipalesEnMismaOrg() {
        UUID secondPrimaryId = UUID.randomUUID();
        assertThatThrownBy(() ->
                isolatedJdbc.update("""
                        INSERT INTO sites (organization_id, id, code, name, is_active, is_primary)
                        VALUES (?, ?, 'SITE-A-DUP', 'Segunda Principal Ilegal', 1, 1);
                        """, ORG_A_ID, secondPrimaryId)
        )
                .as("uix_sites_org_single_primary debe rechazar dos sedes principales en la misma empresa")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("4. Admisión de segunda sede activa no principal en base de datos (restricciones técnicas liberadas)")
    void admisionDeSegundaSedeActivaNoPrincipal() {
        UUID secondActiveSiteId = UUID.randomUUID();
        int rows = isolatedJdbc.update("""
                INSERT INTO sites (organization_id, id, code, name, is_active, is_primary)
                VALUES (?, ?, 'SITE-A-SEC', 'Segunda Sede Activa', 1, 0);
                """, ORG_A_ID, secondActiveSiteId);
        assertThat(rows).isEqualTo(1);

        Boolean isActive = isolatedJdbc.queryForObject(
                "SELECT is_active FROM sites WHERE id = ?", Boolean.class, secondActiveSiteId);
        Boolean isPrimary = isolatedJdbc.queryForObject(
                "SELECT is_primary FROM sites WHERE id = ?", Boolean.class, secondActiveSiteId);

        assertThat(isActive).isTrue();
        assertThat(isPrimary).isFalse();
    }

    @Test
    @DisplayName("5. Migración determinista de supervisor_site_scopes: incluye supervisores con y sin employee_id")
    void supervisorSiteScopesMigradosCorrectamente() {
        // Supervisor Sin Employee (USER_SUP_NO_EMP_A_ID) en Org A
        List<Map<String, Object>> scopesSup1 = isolatedJdbc.queryForList("""
                SELECT organization_id, user_id, site_id
                FROM supervisor_site_scopes
                WHERE user_id = ?;
                """, USER_SUP_NO_EMP_A_ID);
        assertThat(scopesSup1).hasSize(1);
        assertThat(UUID.fromString(scopesSup1.get(0).get("organization_id").toString())).isEqualTo(ORG_A_ID);
        assertThat(UUID.fromString(scopesSup1.get(0).get("site_id").toString())).isEqualTo(SITE_A_ID);

        // Supervisor Con Employee (USER_SUP_WITH_EMP_A_ID) en Org A
        List<Map<String, Object>> scopesSup2 = isolatedJdbc.queryForList("""
                SELECT organization_id, user_id, site_id
                FROM supervisor_site_scopes
                WHERE user_id = ?;
                """, USER_SUP_WITH_EMP_A_ID);
        assertThat(scopesSup2).hasSize(1);
        assertThat(UUID.fromString(scopesSup2.get(0).get("organization_id").toString())).isEqualTo(ORG_A_ID);
        assertThat(UUID.fromString(scopesSup2.get(0).get("site_id").toString())).isEqualTo(SITE_A_ID);

        // Supervisor en Org B (USER_SUP_NO_EMP_B_ID)
        List<Map<String, Object>> scopesSupB = isolatedJdbc.queryForList("""
                SELECT organization_id, user_id, site_id
                FROM supervisor_site_scopes
                WHERE user_id = ?;
                """, USER_SUP_NO_EMP_B_ID);
        assertThat(scopesSupB).hasSize(1);
        assertThat(UUID.fromString(scopesSupB.get(0).get("organization_id").toString())).isEqualTo(ORG_B_ID);
        assertThat(UUID.fromString(scopesSupB.get(0).get("site_id").toString())).isEqualTo(SITE_B_ID);

        // Administrador y Colaborador NO deben tener registros en supervisor_site_scopes
        Integer adminScopes = isolatedJdbc.queryForObject(
                "SELECT COUNT(*) FROM supervisor_site_scopes WHERE user_id = ?", Integer.class, USER_ADMIN_A_ID);
        assertThat(adminScopes).isEqualTo(0);

        Integer colabScopes = isolatedJdbc.queryForObject(
                "SELECT COUNT(*) FROM supervisor_site_scopes WHERE user_id = ?", Integer.class, USER_COLAB_A_ID);
        assertThat(colabScopes).isEqualTo(0);
    }

    @Test
    @DisplayName("6. Migración determinista de employee_site_authorizations para colaboradores existentes")
    void employeeSiteAuthorizationsMigradasCorrectamente() {
        List<Map<String, Object>> auths = isolatedJdbc.queryForList("""
                SELECT organization_id, employee_id, site_id
                FROM employee_site_authorizations
                WHERE organization_id = ?
                ORDER BY employee_id;
                """, ORG_A_ID);

        assertThat(auths).hasSize(2);
        assertThat(auths.stream().map(m -> UUID.fromString(m.get("employee_id").toString())))
                .containsExactlyInAnyOrder(EMP_A1_ID, EMP_A2_ID);
        assertThat(auths.stream().map(m -> UUID.fromString(m.get("site_id").toString())))
                .containsOnly(SITE_A_ID);
    }

    @Test
    @DisplayName("7. Rechazo de referencias cruzadas entre organizaciones distintas (Multi-Tenant Isolation)")
    void rechazoDeReferenciasCruzadasEntreOrganizaciones() {
        // Intentar autorizar colaborador de Org A en sede de Org B
        assertThatThrownBy(() ->
                isolatedJdbc.update("""
                        INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id)
                        VALUES (?, ?, ?);
                        """, ORG_A_ID, EMP_A1_ID, SITE_B_ID)
        )
                .as("fk_employee_site_auth_site debe impedir asociar sede de otra organización")
                .isInstanceOf(DataIntegrityViolationException.class);

        // Intentar asignar alcance de supervisor de Org A sobre sede de Org B
        assertThatThrownBy(() ->
                isolatedJdbc.update("""
                        INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id)
                        VALUES (?, ?, ?);
                        """, ORG_A_ID, USER_SUP_NO_EMP_A_ID, SITE_B_ID)
        )
                .as("fk_supervisor_scopes_site debe impedir asignar sede de otra organización")
                .isInstanceOf(DataIntegrityViolationException.class);

        // Intentar registrar alcance en Org A para un usuario de Org B
        assertThatThrownBy(() ->
                isolatedJdbc.update("""
                        INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id)
                        VALUES (?, ?, ?);
                        """, ORG_A_ID, USER_SUP_NO_EMP_B_ID, SITE_A_ID)
        )
                .as("fk_supervisor_scopes_user debe impedir asignar usuario de otra organización")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("8. Resolución compatible de findActiveSiteByOrganizationId hacia la sede principal activa")
    void findActiveSiteResuelveSedePrincipalActiva() {
        // Org A tiene SITE_A_ID (principal) y además SITE-A-SEC (creada en test 4, activa pero no principal)
        Optional<ActiveSiteView> resolvedSite = configurationRepository.findActiveSiteByOrganizationId(ORG_A_ID);
        assertThat(resolvedSite).isPresent();
        assertThat(resolvedSite.get().id()).isEqualTo(SITE_A_ID);
        assertThat(resolvedSite.get().code()).isEqualTo("SITE-A-HQ");

        Optional<ActiveSiteView> resolvedSiteWithLock = configurationRepository.findActiveSiteByOrganizationIdWithLock(ORG_A_ID);
        assertThat(resolvedSiteWithLock).isPresent();
        assertThat(resolvedSiteWithLock.get().id()).isEqualTo(SITE_A_ID);

        // updateActiveSiteName actualiza estrictamente la sede principal
        Optional<ActiveSiteView> updated = configurationRepository.updateActiveSiteName(ORG_A_ID, "Sede Alfa Renovada", 0L);
        assertThat(updated).isPresent();
        assertThat(updated.get().id()).isEqualTo(SITE_A_ID);
        assertThat(updated.get().name()).isEqualTo("Sede Alfa Renovada");
        assertThat(updated.get().lockVersion()).isEqualTo(1L);

        // La segunda sede activa no principal permanece intacta con su nombre original
        String secName = isolatedJdbc.queryForObject(
                "SELECT name FROM sites WHERE organization_id = ? AND is_primary = 0", String.class, ORG_A_ID);
        assertThat(secName).isEqualTo("Segunda Sede Activa");
    }
}
