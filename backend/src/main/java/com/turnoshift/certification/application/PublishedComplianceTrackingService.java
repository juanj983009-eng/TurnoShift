package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio determinista para rastrear el impacto y compromisos pendientes de regularización
 * sobre publicaciones oficiales vigentes ({@code schedule_publications} enlazadas a {@code current_publication_id}).
 *
 * <p><b>Invariantes del Bloque 2:</b>
 * <ul>
 *   <li>Las publicaciones oficiales históricas y vigentes jamás son mutadas ni borradas.</li>
 *   <li>Las deficiencias se evalúan en caliente sobre los compromisos vigentes. Al renovarse
 *       la acreditación o al publicarse una nueva revisión que sustituya al colaborador,
 *       las incidencias se resuelven automáticamente.</li>
 *   <li>Turnos iniciados ({@code startsAt <= now}): conforme a la regla RN-031, no pueden modificarse
 *       ni cancelarse; se informan como auditoría regulatoria ({@code INFORMATIVE_AUDIT_STARTED_SHIFT}).</li>
 *   <li>Turnos futuros ({@code startsAt > now}): requieren regularización operativa
 *       ({@code SUBSTITUTION_OR_RENEWAL_REQUIRED}) antes de publicar futuras revisiones.</li>
 *   <li>Aislamiento multisede: el rol SUPERVISOR únicamente recibe compromisos correspondientes
 *       a sus sedes asignadas ({@code supervisor_site_scopes}).</li>
 * </ul>
 */
@Service
public class PublishedComplianceTrackingService {

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public PublishedComplianceTrackingService(
            NamedParameterJdbcTemplate jdbcTemplate,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    /**
     * Evalúa el impacto de cumplimiento sobre turnos publicados para un colaborador específico
     * (e.g. tras revocar o acortar una acreditación).
     */
    public ComplianceImpact evaluateEmployeeImpact(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Instant now = clock.instant();
        ZoneId zoneId = resolveZoneId(organizationId);

        String sql = """
                SELECT a.id AS assignment_id, ar.id AS revision_id, ar.employee_id, ar.position_id,
                       ar.starts_at, ar.ends_at, ar.employee_name_snapshot, ar.position_name_snapshot,
                       s.id AS schedule_id, s.site_id, s.week_start, si.name AS site_name
                FROM publication_assignments pa
                JOIN schedule_publications p
                  ON pa.organization_id = p.organization_id AND pa.publication_id = p.id
                JOIN schedules s
                  ON p.organization_id = s.organization_id AND p.schedule_id = s.id
                JOIN sites si
                  ON s.organization_id = si.organization_id AND s.site_id = si.id
                JOIN assignments a
                  ON pa.organization_id = a.organization_id AND pa.assignment_id = a.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE s.organization_id = :organizationId
                  AND s.current_publication_id = p.id
                  AND ar.employee_id = :employeeId
                  AND ar.ends_at > :now
                ORDER BY ar.starts_at;
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("employeeId", employeeId)
                .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));

        List<PublishedShiftRow> shifts = jdbcTemplate.query(sql, params, (rs, rn) -> mapShiftRow(rs));
        List<AffectedPublishedShiftDetail> affected = evaluateDeficiencies(organizationId, shifts, now, zoneId);
        return ComplianceImpact.of(affected);
    }

    /**
     * Evalúa el impacto de cumplimiento sobre turnos publicados para un puesto de trabajo
     * (e.g. tras añadir nuevos requisitos de certificación).
     */
    public ComplianceImpact evaluatePositionImpact(UUID organizationId, UUID positionId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");

        Instant now = clock.instant();
        ZoneId zoneId = resolveZoneId(organizationId);

        String sql = """
                SELECT a.id AS assignment_id, ar.id AS revision_id, ar.employee_id, ar.position_id,
                       ar.starts_at, ar.ends_at, ar.employee_name_snapshot, ar.position_name_snapshot,
                       s.id AS schedule_id, s.site_id, s.week_start, si.name AS site_name
                FROM publication_assignments pa
                JOIN schedule_publications p
                  ON pa.organization_id = p.organization_id AND pa.publication_id = p.id
                JOIN schedules s
                  ON p.organization_id = s.organization_id AND p.schedule_id = s.id
                JOIN sites si
                  ON s.organization_id = si.organization_id AND s.site_id = si.id
                JOIN assignments a
                  ON pa.organization_id = a.organization_id AND pa.assignment_id = a.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE s.organization_id = :organizationId
                  AND s.current_publication_id = p.id
                  AND ar.position_id = :positionId
                  AND ar.ends_at > :now
                ORDER BY ar.starts_at;
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("positionId", positionId)
                .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));

        List<PublishedShiftRow> shifts = jdbcTemplate.query(sql, params, (rs, rn) -> mapShiftRow(rs));
        List<AffectedPublishedShiftDetail> affected = evaluateDeficiencies(organizationId, shifts, now, zoneId);
        return ComplianceImpact.of(affected);
    }

    /**
     * Evalúa el impacto de cumplimiento ante cambios de estado de una certificación de catálogo.
     */
    public ComplianceImpact evaluateCertificationImpact(UUID organizationId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        Instant now = clock.instant();
        ZoneId zoneId = resolveZoneId(organizationId);

        String posSql = """
                SELECT position_id
                FROM position_certification_requirements
                WHERE organization_id = :organizationId AND certification_id = :certificationId;
                """;
        List<UUID> positionIds = jdbcTemplate.query(
                posSql,
                new MapSqlParameterSource().addValue("organizationId", organizationId).addValue("certificationId", certificationId),
                (rs, rn) -> UUID.fromString(rs.getString("position_id"))
        );

        if (positionIds.isEmpty()) {
            return ComplianceImpact.empty();
        }

        String sql = """
                SELECT a.id AS assignment_id, ar.id AS revision_id, ar.employee_id, ar.position_id,
                       ar.starts_at, ar.ends_at, ar.employee_name_snapshot, ar.position_name_snapshot,
                       s.id AS schedule_id, s.site_id, s.week_start, si.name AS site_name
                FROM publication_assignments pa
                JOIN schedule_publications p
                  ON pa.organization_id = p.organization_id AND pa.publication_id = p.id
                JOIN schedules s
                  ON p.organization_id = s.organization_id AND p.schedule_id = s.id
                JOIN sites si
                  ON s.organization_id = si.organization_id AND s.site_id = si.id
                JOIN assignments a
                  ON pa.organization_id = a.organization_id AND pa.assignment_id = a.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE s.organization_id = :organizationId
                  AND s.current_publication_id = p.id
                  AND ar.position_id IN (:positionIds)
                  AND ar.ends_at > :now
                ORDER BY ar.starts_at;
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("positionIds", positionIds)
                .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));

        List<PublishedShiftRow> shifts = jdbcTemplate.query(sql, params, (rs, rn) -> mapShiftRow(rs));
        List<AffectedPublishedShiftDetail> affected = evaluateDeficiencies(organizationId, shifts, now, zoneId);
        return ComplianceImpact.of(affected);
    }

    /**
     * Consulta centralizada de compromisos publicados con regularización pendiente,
     * filtrada según permisos RBAC y alcance multisede del usuario solicitante.
     */
    public PendingRegularizationsResponse findPendingRegularizations(
            UUID organizationId,
            UUID requestingUserId,
            String requestingUserRole
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requestingUserId, "requestingUserId no puede ser nulo");
        Objects.requireNonNull(requestingUserRole, "requestingUserRole no puede ser nulo");

        boolean isAdmin = "ROLE_ADMINISTRADOR".equalsIgnoreCase(requestingUserRole)
                || "ADMINISTRADOR".equalsIgnoreCase(requestingUserRole);
        boolean isSupervisor = "ROLE_SUPERVISOR".equalsIgnoreCase(requestingUserRole)
                || "SUPERVISOR".equalsIgnoreCase(requestingUserRole);

        if (!isAdmin && !isSupervisor) {
            throw new AccessDeniedException("No tiene permisos para consultar compromisos de cumplimiento.");
        }

        Instant now = clock.instant();
        ZoneId zoneId = resolveZoneId(organizationId);

        StringBuilder sql = new StringBuilder("""
                SELECT a.id AS assignment_id, ar.id AS revision_id, ar.employee_id, ar.position_id,
                       ar.starts_at, ar.ends_at, ar.employee_name_snapshot, ar.position_name_snapshot,
                       s.id AS schedule_id, s.site_id, s.week_start, si.name AS site_name
                FROM publication_assignments pa
                JOIN schedule_publications p
                  ON pa.organization_id = p.organization_id AND pa.publication_id = p.id
                JOIN schedules s
                  ON p.organization_id = s.organization_id AND p.schedule_id = s.id
                JOIN sites si
                  ON s.organization_id = si.organization_id AND s.site_id = si.id
                JOIN assignments a
                  ON pa.organization_id = a.organization_id AND pa.assignment_id = a.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE s.organization_id = :organizationId
                  AND s.current_publication_id = p.id
                  AND ar.ends_at > :now
                """);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));

        if (isSupervisor) {
            List<UUID> authorizedSiteIds = findSupervisorAuthorizedSites(organizationId, requestingUserId);
            if (authorizedSiteIds.isEmpty()) {
                return PendingRegularizationsResponse.of(List.of());
            }
            sql.append(" AND s.site_id IN (:authorizedSiteIds)");
            params.addValue("authorizedSiteIds", authorizedSiteIds);
        }

        sql.append(" ORDER BY ar.starts_at");

        List<PublishedShiftRow> shifts = jdbcTemplate.query(sql.toString(), params, (rs, rn) -> mapShiftRow(rs));
        List<AffectedPublishedShiftDetail> affected = evaluateDeficiencies(organizationId, shifts, now, zoneId);
        return PendingRegularizationsResponse.of(affected);
    }

    private List<UUID> findSupervisorAuthorizedSites(UUID organizationId, UUID supervisorUserId) {
        String sql = """
                SELECT site_id
                FROM supervisor_site_scopes
                WHERE organization_id = :organizationId AND user_id = :supervisorUserId;
                """;
        return jdbcTemplate.query(
                sql,
                new MapSqlParameterSource()
                        .addValue("organizationId", organizationId)
                        .addValue("supervisorUserId", supervisorUserId),
                (rs, rn) -> UUID.fromString(rs.getString("site_id"))
        );
    }

    private List<AffectedPublishedShiftDetail> evaluateDeficiencies(
            UUID organizationId,
            List<PublishedShiftRow> shifts,
            Instant now,
            ZoneId zoneId
    ) {
        if (shifts.isEmpty()) {
            return List.of();
        }

        Set<UUID> positionIds = shifts.stream().map(PublishedShiftRow::positionId).collect(Collectors.toSet());

        // 1. Requisitos de puesto
        String reqSql = """
                SELECT pcr.position_id, pcr.certification_id, c.code AS certification_code
                FROM position_certification_requirements pcr
                JOIN certifications c
                  ON pcr.organization_id = c.organization_id AND pcr.certification_id = c.id
                WHERE pcr.organization_id = :organizationId AND pcr.position_id IN (:positionIds);
                """;
        MapSqlParameterSource reqParam = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("positionIds", positionIds);

        Map<UUID, Map<UUID, String>> positionRequirements = new HashMap<>();
        jdbcTemplate.query(reqSql, reqParam, rs -> {
            UUID posId = UUID.fromString(rs.getString("position_id"));
            UUID certId = UUID.fromString(rs.getString("certification_id"));
            String code = rs.getString("certification_code");
            positionRequirements.computeIfAbsent(posId, k -> new HashMap<>()).put(certId, code);
        });

        if (positionRequirements.isEmpty()) {
            return List.of();
        }

        // 2. Filtrar turnos cuyos puestos tengan requisitos
        List<PublishedShiftRow> shiftsWithRequirements = shifts.stream()
                .filter(s -> positionRequirements.containsKey(s.positionId()) && !positionRequirements.get(s.positionId()).isEmpty())
                .toList();

        if (shiftsWithRequirements.isEmpty()) {
            return List.of();
        }

        Set<UUID> employeeIds = shiftsWithRequirements.stream().map(PublishedShiftRow::employeeId).collect(Collectors.toSet());
        Set<UUID> requiredCertIds = positionRequirements.values().stream()
                .flatMap(m -> m.keySet().stream())
                .collect(Collectors.toSet());

        // 3. Acreditaciones de los empleados involucrados
        String certSql = """
                SELECT employee_id, certification_id, valid_from, valid_until
                FROM employee_certifications
                WHERE organization_id = :organizationId
                  AND status = 'ACTIVE'
                  AND employee_id IN (:employeeIds)
                  AND certification_id IN (:requiredCertIds);
                """;
        MapSqlParameterSource certParam = new MapSqlParameterSource()
                .addValue("organizationId", organizationId)
                .addValue("employeeIds", employeeIds)
                .addValue("requiredCertIds", requiredCertIds);

        Map<UUID, Map<UUID, List<CertificationValidityCalculator.UtcInterval>>> employeeCertIntervals = new HashMap<>();
        jdbcTemplate.query(certSql, certParam, rs -> {
            UUID empId = UUID.fromString(rs.getString("employee_id"));
            UUID certId = UUID.fromString(rs.getString("certification_id"));
            LocalDate from = rs.getDate("valid_from").toLocalDate();
            java.sql.Date untilDate = rs.getDate("valid_until");
            LocalDate until = untilDate != null ? untilDate.toLocalDate() : null;

            CertificationValidityCalculator.UtcInterval interval =
                    CertificationValidityCalculator.toUtcInterval(from, until, zoneId);

            employeeCertIntervals.computeIfAbsent(empId, k -> new HashMap<>())
                    .computeIfAbsent(certId, k -> new ArrayList<>())
                    .add(interval);
        });

        // 4. Evaluar cada turno contra cada requisito de su puesto
        List<AffectedPublishedShiftDetail> affected = new ArrayList<>();

        for (PublishedShiftRow shift : shiftsWithRequirements) {
            Map<UUID, String> reqs = positionRequirements.get(shift.positionId());
            if (reqs == null || reqs.isEmpty()) {
                continue;
            }

            for (Map.Entry<UUID, String> entry : reqs.entrySet()) {
                UUID certId = entry.getKey();
                String certCode = entry.getValue();

                List<CertificationValidityCalculator.UtcInterval> rawIntervals = employeeCertIntervals
                        .getOrDefault(shift.employeeId(), Map.of())
                        .getOrDefault(certId, List.of());

                List<CertificationValidityCalculator.UtcInterval> merged =
                        CertificationValidityCalculator.mergeIntervals(rawIntervals);

                boolean covered = false;
                for (CertificationValidityCalculator.UtcInterval interval : merged) {
                    if (interval.containsInterval(shift.startsAt(), shift.endsAt())) {
                        covered = true;
                        break;
                    }
                }

                if (!covered) {
                    String violationCode = determineViolationCode(merged, shift.startsAt(), shift.endsAt());
                    boolean isStarted = !shift.startsAt().isAfter(now);
                    boolean requiresRegularization = !isStarted;
                    String actionRequired = isStarted
                            ? "INFORMATIVE_AUDIT_STARTED_SHIFT"
                            : "SUBSTITUTION_OR_RENEWAL_REQUIRED";

                    affected.add(new AffectedPublishedShiftDetail(
                            shift.scheduleId(),
                            shift.siteId(),
                            shift.siteName(),
                            shift.weekStart(),
                            shift.assignmentId(),
                            shift.employeeId(),
                            shift.employeeName(),
                            shift.positionId(),
                            shift.positionName(),
                            shift.startsAt(),
                            shift.endsAt(),
                            isStarted,
                            requiresRegularization,
                            actionRequired,
                            violationCode,
                            certId,
                            certCode
                    ));
                }
            }
        }

        return affected;
    }

    private String determineViolationCode(
            List<CertificationValidityCalculator.UtcInterval> merged,
            Instant shiftStart,
            Instant shiftEnd
    ) {
        if (merged.isEmpty()) {
            return "CERTIFICATION_MISSING";
        }
        Instant earliestStart = merged.stream().map(CertificationValidityCalculator.UtcInterval::start).min(Instant::compareTo).orElse(shiftStart);
        Instant latestEnd = merged.stream().map(CertificationValidityCalculator.UtcInterval::endExclusive).max(Instant::compareTo).orElse(shiftEnd);

        if (earliestStart.isAfter(shiftStart)) {
            return "CERTIFICATION_NOT_YET_VALID";
        }
        if (latestEnd.isBefore(shiftEnd)) {
            return "CERTIFICATION_EXPIRED";
        }
        return "CERTIFICATION_MISSING";
    }

    private ZoneId resolveZoneId(UUID organizationId) {
        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organización no encontrada: " + organizationId));
        return ZoneId.of(org.timezoneId());
    }

    private PublishedShiftRow mapShiftRow(ResultSet rs) throws SQLException {
        return new PublishedShiftRow(
                UUID.fromString(rs.getString("assignment_id")),
                UUID.fromString(rs.getString("revision_id")),
                UUID.fromString(rs.getString("employee_id")),
                UUID.fromString(rs.getString("position_id")),
                toInstant(rs, "starts_at"),
                toInstant(rs, "ends_at"),
                rs.getString("employee_name_snapshot"),
                rs.getString("position_name_snapshot"),
                UUID.fromString(rs.getString("schedule_id")),
                UUID.fromString(rs.getString("site_id")),
                rs.getString("site_name"),
                rs.getDate("week_start").toLocalDate()
        );
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime odt = rs.getObject(column, OffsetDateTime.class);
        if (odt != null) {
            return odt.toInstant();
        }
        java.sql.Timestamp ts = rs.getTimestamp(column);
        return ts != null ? ts.toInstant() : null;
    }

    private record PublishedShiftRow(
            UUID assignmentId,
            UUID revisionId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String employeeName,
            String positionName,
            UUID scheduleId,
            UUID siteId,
            String siteName,
            LocalDate weekStart
    ) {}
}
