package com.turnoshift.persistence;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración focalizada: verifica que TurnoShift puede crear su esquema
 * completo desde una base de datos completamente vacía, aplicando la secuencia continua
 * de migraciones Flyway V1 a V20 en un contenedor efímero aislado.
 *
 * <p><b>Qué demuestra esta prueba:</b>
 * <ol>
 *   <li>Una base de datos limpia sin tablas previas aplica V1–V20 en orden secuencial sin fallos.</li>
 *   <li>{@code flyway_schema_history} registra exactamente 20 migraciones exitosas (versiones 1 a 20).</li>
 *   <li>Todas las tablas de la arquitectura TurnoShift (incluyendo las tablas V20 de intercambios) existen.</li>
 *   <li>La ejecución subsecuente de {@code flyway.migrate()} es estrictamente idempotente (0 migraciones nuevas).</li>
 * </ol>
 *
 * <p><b>Aislamiento estricto:</b> Se ejecuta sobre Testcontainers SQL Server 2022 efímero.
 * No utiliza, modifica ni reinicia la base de desarrollo local {@code turnoshift_dev}.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("IT: Creación limpia de esquema desde base vacía (Flyway V1 a V20)")
class CleanSchemaV1ToV20MigrationIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    static DriverManagerDataSource dataSource;
    static Flyway flyway;
    static JdbcTemplate jdbc;
    static MigrateResult initialMigrateResult;

    @BeforeAll
    static void inicializarYMigrarBaseLimpia() {
        dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl(SQL_SERVER.getJdbcUrl());
        dataSource.setUsername(SQL_SERVER.getUsername());
        dataSource.setPassword(SQL_SERVER.getPassword());

        flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .validateOnMigrate(true)
                .target("20")
                .load();

        // Aplicación continua desde base completamente vacía
        initialMigrateResult = flyway.migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    // =========================================================================
    // Test 1: Exactamente 20 migraciones ejecutadas en la migración inicial
    // =========================================================================

    @Test
    @Order(1)
    @DisplayName("Flyway aplica exactamente 20 migraciones (V1 a V20) desde una base vacía")
    void exactamente20MigracionesEjecutadas() {
        assertThat(initialMigrateResult.migrationsExecuted)
                .as("La base limpia debió ejecutar exactamente 20 migraciones")
                .isEqualTo(20);

        assertThat(initialMigrateResult.success)
                .as("La migración global debe haber concluido con éxito")
                .isTrue();
    }

    // =========================================================================
    // Test 2: flyway_schema_history contiene exactamente las versiones 1 a 20 con éxito
    // =========================================================================

    @Test
    @Order(2)
    @DisplayName("flyway_schema_history contiene en orden las versiones 1 a 20 con éxito")
    void historialContieneVersionesV1aV20() {
        List<String> versiones = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank",
                String.class
        );

        assertThat(versiones)
                .as("El historial de migraciones debe registrar V1 hasta V20 en orden de instalación")
                .containsExactly(
                        "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                        "11", "12", "13", "14", "15", "16", "17", "18", "19", "20"
                );

        Integer fallidas = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0",
                Integer.class
        );
        assertThat(fallidas)
                .as("No debe haber ninguna migración fallida en el historial")
                .isZero();
    }

    // =========================================================================
    // Test 3: Todas las tablas del sistema (incluyendo V20) existen
    // =========================================================================

    @Test
    @Order(3)
    @DisplayName("Todas las tablas de los módulos MVP (incluyendo V20 de intercambios) existen")
    void tablasDelSistemaExisten() {
        List<String> tablasEsperadas = List.of(
                // V1 - V3: Organizaciones y Sedes
                "organizations", "sites",
                // V4 - V8: Identidad, Roles, Usuarios, Tokens
                "roles", "app_users", "password_reset_tokens",
                // V9: Spring Session
                "SPRING_SESSION", "SPRING_SESSION_ATTRIBUTES",
                // V10: Operadores de Plataforma
                "platform_operators",
                // V11: Idempotencia de Operaciones
                "api_operations",
                // V12: Puestos de Trabajo
                "positions",
                // V13 - V14: Empleados y relación con usuarios
                "employees",
                // V15 - V16: Políticas de Planificación
                "planning_policy_versions",
                // V17: Indisponibilidades
                "employee_unavailabilities",
                // V18 - V19: Planificación semanal, borradores y publicaciones
                "schedules", "schedule_drafts", "assignments", "assignment_revisions",
                "draft_assignments", "planning_change_sets", "planning_warning_acknowledgements",
                "schedule_publications", "publication_assignments",
                // V20: Intercambios supervisados de turnos (MVP-07)
                "swap_requests", "swap_assignment_reservations", "swap_events"
        );

        for (String tabla : tablasEsperadas) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ? AND TABLE_TYPE = 'BASE TABLE'",
                    Integer.class, tabla);
            assertThat(count)
                    .as("La tabla '" + tabla + "' debe existir tras la migración V1 a V20")
                    .isEqualTo(1);
        }
    }

    // =========================================================================
    // Test 4: Idempotencia: una segunda ejecución aplica 0 migraciones
    // =========================================================================

    @Test
    @Order(4)
    @DisplayName("Segunda llamada a flyway.migrate() es idempotente (aplica 0 migraciones adicionales)")
    void migracionSubsecuenteEsIdempotente() {
        MigrateResult segundoResultado = flyway.migrate();
        assertThat(segundoResultado.migrationsExecuted)
                .as("No deben ejecutarse migraciones adicionales en un esquema ya migrado a V20")
                .isZero();
    }
}
