package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.application.GetMyWeeklyScheduleUseCase;
import com.turnoshift.schedule.infrastructure.icalendar.MyScheduleIcalendarExporter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Integration: MyScheduleController con SQL Server Real (Datos Aislados)")
class MyScheduleCalendarExportRealSqlServerIT {

    private JdbcTemplate jdbcTemplate;
    private MyScheduleController controller;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID changeSetId = UUID.randomUUID();
    private final UUID userId1 = UUID.randomUUID();
    private final UUID userId2 = UUID.randomUUID();
    private final UUID userId3 = UUID.randomUUID();
    private final UUID empId1 = UUID.randomUUID();
    private final UUID empId2 = UUID.randomUUID();
    private final UUID empId3 = UUID.randomUUID();
    private final UUID posId1 = UUID.randomUUID();
    private final UUID posId2 = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID publicationId = UUID.randomUUID();

    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes
    private final ZoneId zoneId = ZoneId.of("America/Bogota");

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

        // Repositorios reales conectados a SQL Server
        JdbcScheduleRepository scheduleRepository = new JdbcScheduleRepository(jdbcTemplate);
        JdbcSchedulePublicationRepository publicationRepository = new JdbcSchedulePublicationRepository(jdbcTemplate);
        JdbcOrganizationConfigurationRepository orgConfigRepository = new JdbcOrganizationConfigurationRepository(jdbcTemplate);

        GetMyWeeklyScheduleUseCase useCase = new GetMyWeeklyScheduleUseCase(
                scheduleRepository,
                publicationRepository,
                orgConfigRepository
        );

        MyScheduleIcalendarExporter exporter = new MyScheduleIcalendarExporter();
        controller = new MyScheduleController(useCase, exporter);

        // 1. Crear Organización aislada (America/Bogota)
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org iCalendar Test', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgId, "ORG-CAL-" + orgId.toString().substring(0, 6).toUpperCase());

        // 2. Usuarios
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Colaborador 1', 'COLABORADOR', NULL);
                """, userId1, orgId, "colab1." + orgId + "@test.com", "COLAB1." + orgId + "@TEST.COM");

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Colaborador 2', 'COLABORADOR', NULL);
                """, userId2, orgId, "colab2." + orgId + "@test.com", "COLAB2." + orgId + "@TEST.COM");

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Colaborador 3', 'COLABORADOR', NULL);
                """, userId3, orgId, "colab3." + orgId + "@test.com", "COLAB3." + orgId + "@TEST.COM");

        // 3. Versión de política operativa
        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica IT iCal', SYSUTCDATETIME());
                """, policyId, orgId, userId1);

        // 4. Sede
        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Central iCal', 1);
                """, siteId, orgId, "SITE-" + siteId.toString().substring(0, 6).toUpperCase());

        // 5. Puestos
        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Cajero Principal', 1);
                """, posId1, orgId, "POS1-" + posId1.toString().substring(0, 6).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Operador Nocturno', 1);
                """, posId2, orgId, "POS2-" + posId2.toString().substring(0, 6).toUpperCase());

        // 6. Empleados
        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Juan Colaborador', ?, ?, 1);
                """, empId1, orgId, "EMP1-" + empId1.toString().substring(0, 6).toUpperCase(), posId1, siteId);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Maria Colaboradora', ?, ?, 1);
                """, empId2, orgId, "EMP2-" + empId2.toString().substring(0, 6).toUpperCase(), posId2, siteId);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Pedro Sin Turnos', ?, ?, 1);
                """, empId3, orgId, "EMP3-" + empId3.toString().substring(0, 6).toUpperCase(), posId1, siteId);

        // 7. Horario Semanal
        jdbcTemplate.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, scheduleId, orgId, siteId, weekStart.toString());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (jdbcTemplate != null) {
            jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedules WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
    }

    @Test
    @DisplayName("Recorrido completo: semana sin publicación, publicación con turno diurno y nocturno, aislamiento y ausencia de turnos")
    void fullRealSqlServerExportLifecycle() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");

        // ---------------------------------------------------------------------
        // PASO 1: Semana sin publicación oficial
        // ---------------------------------------------------------------------
        authenticate(userId1, empId1);
        ResponseEntity<?> unpubResponse = controller.downloadMyScheduleIcs(weekStart.toString(), request);
        assertThat(unpubResponse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto unpubProblem = (ProblemDetailDto) unpubResponse.getBody();
        assertThat(unpubProblem).isNotNull();
        assertThat(unpubProblem.code()).isEqualTo("NO_PUBLISHED_SCHEDULE");

        // ---------------------------------------------------------------------
        // PASO 2: Publicar horario con turnos diurnos y turno nocturno con cruce de medianoche
        // ---------------------------------------------------------------------
        publishScheduleWithShifts();

        // ---------------------------------------------------------------------
        // PASO 3: Descarga de archivo real para Colaborador 1
        // Debe incluir:
        // - Turno diurno: Lunes 08:00 a 16:00
        // - Turno nocturno: Sábado 22:00 a Domingo 06:00 (cruce de medianoche)
        // ---------------------------------------------------------------------
        authenticate(userId1, empId1);
        ResponseEntity<?> colab1Response = controller.downloadMyScheduleIcs(weekStart.toString(), request);
        assertThat(colab1Response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(colab1Response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("text/calendar; charset=UTF-8");
        assertThat(colab1Response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).isEqualTo("attachment; filename=\"mi-horario-2026-11-09.ics\"");
        assertThat(colab1Response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        byte[] body1 = (byte[]) colab1Response.getBody();
        assertThat(body1).isNotNull();
        String ics1 = new String(body1, StandardCharsets.UTF_8);

        // Estructura RFC 5545
        assertThat(ics1).contains("BEGIN:VCALENDAR");
        assertThat(ics1).contains("VERSION:2.0");
        assertThat(ics1).contains("X-WR-TIMEZONE:America/Bogota");

        // Turno diurno de Colaborador 1 (Lunes 08:00-16:00 Bogota -> 13:00-21:00 UTC)
        assertThat(ics1).contains("DTSTART:20261109T130000Z");
        assertThat(ics1).contains("DTEND:20261109T210000Z");
        assertThat(ics1).contains("SUMMARY:Turno: Cajero Principal");
        assertThat(ics1).contains("LOCATION:Sede Central iCal");

        // Turno nocturno de Colaborador 1 (Sábado 22:00 a Domingo 06:00 Bogota -> Domingo 03:00 a 11:00 UTC)
        assertThat(ics1).contains("DTSTART:20261115T030000Z");
        assertThat(ics1).contains("DTEND:20261115T110000Z");
        assertThat(ics1).contains("SUMMARY:Turno: Operador Nocturno");

        // Aislamiento: No debe contener turnos de Colaborador 2 (Miércoles)
        assertThat(ics1).doesNotContain("20261111T");
        assertThat(ics1).endsWith("END:VCALENDAR\r\n");

        // ---------------------------------------------------------------------
        // PASO 4: Aislamiento entre colaboradores (Colaborador 2)
        // ---------------------------------------------------------------------
        authenticate(userId2, empId2);
        ResponseEntity<?> colab2Response = controller.downloadMyScheduleIcs(weekStart.toString(), request);
        assertThat(colab2Response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String ics2 = new String((byte[]) colab2Response.getBody(), StandardCharsets.UTF_8);

        // Colaborador 2 únicamente tiene su turno del Miércoles 09:00 a 17:00 Bogota (14:00-22:00 UTC)
        assertThat(ics2).contains("DTSTART:20261111T140000Z");
        assertThat(ics2).contains("DTEND:20261111T220000Z");
        // No debe tener los turnos del Colaborador 1
        assertThat(ics2).doesNotContain("20261109T130000Z");
        assertThat(ics2).doesNotContain("20261115T030000Z");

        // ---------------------------------------------------------------------
        // PASO 5: Ausencia de turnos (Colaborador 3 sin turnos en publicación)
        // No debe generar eventos ficticios, debe responder 409 NO_ASSIGNED_SHIFTS
        // ---------------------------------------------------------------------
        authenticate(userId3, empId3);
        ResponseEntity<?> colab3Response = controller.downloadMyScheduleIcs(weekStart.toString(), request);
        assertThat(colab3Response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto emptyProblem = (ProblemDetailDto) colab3Response.getBody();
        assertThat(emptyProblem).isNotNull();
        assertThat(emptyProblem.code()).isEqualTo("NO_ASSIGNED_SHIFTS");
        assertThat(emptyProblem.title()).isEqualTo("Sin turnos asignados");
    }

    private void authenticate(UUID userId, UUID employeeId) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "user." + userId.toString().substring(0, 6) + "@test.com",
                "Usuario Test",
                "COLABORADOR",
                employeeId,
                1L,
                "Org iCal Test",
                "America/Bogota"
        );
        Authentication auth = new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_COLABORADOR"))
        );
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    private void publishScheduleWithShifts() {
        // 1. Change Set
        jdbcTemplate.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint,
                    validation_schema_version, correlation_id, confirmed_at
                ) VALUES (?, ?, ?, 'APROBACION_INTERCAMBIO', ?, ?, NULL, 'Publicación IT iCal', 0, CONVERT(VARBINARY(32), 'dummy_fp'), 1, ?, SYSUTCDATETIME());
                """, changeSetId, orgId, scheduleId, userId1, policyId, UUID.randomUUID());

        // 2. Schedule Publication
        jdbcTemplate.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at
                ) VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME());
                """, publicationId, orgId, scheduleId, policyId, changeSetId);

        jdbcTemplate.update("""
                UPDATE schedules SET current_publication_id = ? WHERE id = ?;
                """, publicationId, scheduleId);

        // Turno 1 (Colab 1): Lunes 08:00 a 16:00
        UUID a1 = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        Instant s1Start = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, zoneId).toInstant();
        Instant s1End = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, zoneId).toInstant();
        insertPublishedShift(a1, r1, empId1, posId1, s1Start, s1End, "Juan Colaborador", "Cajero Principal");

        // Turno 2 (Colab 1): Sábado 22:00 a Domingo 06:00 (cruce de medianoche)
        UUID a2 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        Instant s2Start = ZonedDateTime.of(2026, 11, 14, 22, 0, 0, 0, zoneId).toInstant();
        Instant s2End = ZonedDateTime.of(2026, 11, 15, 6, 0, 0, 0, zoneId).toInstant();
        insertPublishedShift(a2, r2, empId1, posId2, s2Start, s2End, "Juan Colaborador", "Operador Nocturno");

        // Turno 3 (Colab 2): Miércoles 09:00 a 17:00
        UUID a3 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        Instant s3Start = ZonedDateTime.of(2026, 11, 11, 9, 0, 0, 0, zoneId).toInstant();
        Instant s3End = ZonedDateTime.of(2026, 11, 11, 17, 0, 0, 0, zoneId).toInstant();
        insertPublishedShift(a3, r3, empId2, posId2, s3Start, s3End, "Maria Colaboradora", "Operador Nocturno");
    }

    private void insertPublishedShift(
            UUID assignmentId,
            UUID revisionId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String employeeName,
            String positionName
    ) {
        jdbcTemplate.update("""
                INSERT INTO assignments (id, organization_id, schedule_id, created_at)
                VALUES (?, ?, ?, SYSUTCDATETIME());
                """, assignmentId, orgId, scheduleId);

        jdbcTemplate.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number,
                    employee_id, position_id, starts_at, ends_at,
                    employee_name_snapshot, position_name_snapshot, created_by_user_id, created_at
                ) VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """, revisionId, orgId, scheduleId, assignmentId, employeeId, positionId,
                OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC),
                employeeName, positionName, userId1);

        jdbcTemplate.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, publicationId, assignmentId, revisionId);
    }
}
