package com.turnoshift.schedule.infrastructure.persistence;

import com.turnoshift.schedule.domain.ports.TemplateNameAlreadyExistsException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Integration: JdbcPlanningTemplateRepository con SQL Server Real (Datos Aislados)")
class JdbcPlanningTemplateRepositoryRealSqlServerIT {

    private JdbcTemplate jdbcTemplate;
    private JdbcPlanningTemplateRepository repository;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @BeforeEach
    void setUp() throws Exception {
        String dbUrl = System.getenv().getOrDefault(
                "TURNOSHIFT_DB_URL",
                "jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false"
        );
        String dbUser = System.getenv().getOrDefault("TURNOSHIFT_DB_USER", "sa");
        String dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
        if (dbPass == null || dbPass.isBlank()) {
            Path envPath = Path.of("../infra/.env.dev");
            if (!Files.exists(envPath)) {
                envPath = Path.of("infra/.env.dev");
            }
            if (Files.exists(envPath)) {
                String content = Files.readString(envPath);
                Matcher m = Pattern.compile("MSSQL_SA_PASSWORD=(.+)").matcher(content);
                if (m.find()) {
                    dbPass = m.group(1).trim();
                }
            }
        }
        if (dbPass == null || dbPass.isBlank()) {
            dbPass = "ST.F@97CDL@JRf2XkKupVb";
        }

        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbcTemplate = new JdbcTemplate(dataSource);
        repository = new JdbcPlanningTemplateRepository(jdbcTemplate);

        // Crear datos padre aislados respetando el esquema real (sin tocar DEMO-2026 ni BETA-2026)
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Aislada IT', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Admin IT Test', 'ADMINISTRADOR', NULL);
                """, userId, orgId, "admin." + userId.toString().substring(0, 8) + "@isolated.test", "ADMIN." + userId.toString().substring(0, 8) + "@ISOLATED.TEST");

        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Aislada IT', 1);
                """, siteId, orgId, "SITE-" + siteId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto 1', 1);
                """, pos1, orgId, "POS1-" + pos1.toString().substring(0, 6).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto 2', 1);
                """, pos2, orgId, "POS2-" + pos2.toString().substring(0, 6).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Emp 1 IT', ?, ?, 1);
                """, emp1, orgId, "EMP1-" + emp1.toString().substring(0, 6).toUpperCase(), pos1, siteId);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Emp 2 IT', ?, ?, 1);
                """, emp2, orgId, "EMP2-" + emp2.toString().substring(0, 6).toUpperCase(), pos2, siteId);
    }

    @AfterEach
    void tearDown() {
        if (jdbcTemplate != null) {
            jdbcTemplate.update("DELETE FROM planning_template_shifts WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_templates WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
    }

    @Test
    @DisplayName("Persiste y recupera plantilla con turnos diurnos y nocturnos con cruce de medianoche")
    void persistsAndRetrievesTemplateWithOvernightShift() {
        UUID tplId = UUID.randomUUID();

        // Turno diurno: Lunes (offset 0) 08:00 a 16:00
        PlanningTemplateShift dayShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, tplId,
                0, LocalTime.of(8, 0),
                0, LocalTime.of(16, 0),
                480, emp1, pos1, now
        );

        // Turno nocturno: Sábado (offset 5) 22:00 a Domingo (offset 6) 06:00
        PlanningTemplateShift nightShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, tplId,
                5, LocalTime.of(22, 0),
                6, LocalTime.of(6, 0),
                480, emp2, pos2, now
        );

        PlanningTemplate template = new PlanningTemplate(
                tplId, orgId, siteId, "Plantilla Real SQL Server", "Descripción IT",
                null, 2, userId, now, now, List.of(dayShift, nightShift)
        );

        // 1. Guardar en base de datos real
        PlanningTemplate created = repository.createTemplate(template);
        assertThat(created).isNotNull();
        assertThat(created.id()).isEqualTo(tplId);

        // 2. Consultar por ID con sus turnos asociados
        Optional<PlanningTemplate> loadedOpt = repository.findById(orgId, tplId);
        assertThat(loadedOpt).isPresent();
        PlanningTemplate loaded = loadedOpt.get();
        assertThat(loaded.name()).isEqualTo("Plantilla Real SQL Server");
        assertThat(loaded.description()).isEqualTo("Descripción IT");
        assertThat(loaded.shiftCount()).isEqualTo(2);
        assertThat(loaded.shifts()).hasSize(2);

        // Verificar turno diurno
        PlanningTemplateShift s1 = loaded.shifts().stream()
                .filter(s -> s.employeeId().equals(emp1))
                .findFirst().orElseThrow();
        assertThat(s1.startDayOffset()).isEqualTo(0);
        assertThat(s1.startTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(s1.endDayOffset()).isEqualTo(0);
        assertThat(s1.endTime()).isEqualTo(LocalTime.of(16, 0));
        assertThat(s1.durationMinutes()).isEqualTo(480);

        // Verificar turno nocturno con cruce de medianoche
        PlanningTemplateShift s2 = loaded.shifts().stream()
                .filter(s -> s.employeeId().equals(emp2))
                .findFirst().orElseThrow();
        assertThat(s2.startDayOffset()).isEqualTo(5); // Sábado
        assertThat(s2.startTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(s2.endDayOffset()).isEqualTo(6);   // Domingo
        assertThat(s2.endTime()).isEqualTo(LocalTime.of(6, 0));
        assertThat(s2.durationMinutes()).isEqualTo(480);

        // 3. Consultar por Sede
        List<PlanningTemplate> siteTemplates = repository.findAllBySite(orgId, siteId);
        assertThat(siteTemplates).hasSize(1);
        assertThat(siteTemplates.get(0).name()).isEqualTo("Plantilla Real SQL Server");

        // 4. Unicidad de nombre por sede: intentar insertar otra plantilla con mismo nombre lanza excepción
        PlanningTemplate duplicate = new PlanningTemplate(
                UUID.randomUUID(), orgId, siteId, "Plantilla Real SQL Server", "Otra",
                null, 0, userId, now, now, List.of()
        );
        assertThatThrownBy(() -> repository.createTemplate(duplicate))
                .isInstanceOf(TemplateNameAlreadyExistsException.class);

        // 5. Eliminar plantilla y comprobar borrado en cascada
        boolean deleted = repository.deleteTemplate(orgId, tplId);
        assertThat(deleted).isTrue();
        assertThat(repository.findById(orgId, tplId)).isEmpty();

        Integer remainingShifts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM planning_template_shifts WHERE template_id = ?",
                Integer.class,
                tplId
        );
        assertThat(remainingShifts).isEqualTo(0);
    }
}
