package com.turnoshift.schedule.infrastructure.persistence;

import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.TemplateNameAlreadyExistsException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcPlanningTemplateRepository implements PlanningTemplateRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcPlanningTemplateRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final RowMapper<PlanningTemplateHeader> HEADER_ROW_MAPPER = (rs, rowNum) -> new PlanningTemplateHeader(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("site_id")),
            rs.getString("name"),
            rs.getString("description"),
            toUuid(rs.getString("source_publication_id")),
            rs.getInt("shift_count"),
            toUuid(rs.getString("created_by_user_id")),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final RowMapper<PlanningTemplateShift> SHIFT_ROW_MAPPER = (rs, rowNum) -> {
        Time startTimeSql = rs.getTime("start_time");
        LocalTime startTime = startTimeSql != null ? startTimeSql.toLocalTime() : LocalTime.MIDNIGHT;
        Time endTimeSql = rs.getTime("end_time");
        LocalTime endTime = endTimeSql != null ? endTimeSql.toLocalTime() : LocalTime.MIDNIGHT;

        return new PlanningTemplateShift(
                toUuid(rs.getString("id")),
                toUuid(rs.getString("organization_id")),
                toUuid(rs.getString("template_id")),
                rs.getInt("start_day_offset"),
                startTime,
                rs.getInt("end_day_offset"),
                endTime,
                rs.getInt("duration_minutes"),
                toUuid(rs.getString("employee_id")),
                toUuid(rs.getString("position_id")),
                toInstant(rs, "created_at")
        );
    };

    @Override
    public PlanningTemplate createTemplate(PlanningTemplate template) {
        Objects.requireNonNull(template, "template no puede ser nulo");

        String sqlHeader = """
                INSERT INTO planning_templates (
                    id, organization_id, site_id, name, description,
                    source_publication_id, shift_count, created_by_user_id,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME());
                """;

        try {
            jdbcTemplate.update(
                    sqlHeader,
                    template.id(),
                    template.organizationId(),
                    template.siteId(),
                    template.name(),
                    template.description(),
                    template.sourcePublicationId(),
                    template.shifts().size(),
                    template.createdByUserId()
            );
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new TemplateNameAlreadyExistsException("Ya existe una plantilla con el nombre '" + template.name() + "' en esta sede.");
        }

        String sqlShift = """
                INSERT INTO planning_template_shifts (
                    id, organization_id, template_id, start_day_offset,
                    start_time, end_day_offset, end_time, duration_minutes,
                    employee_id, position_id, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        List<Object[]> batchArgs = new ArrayList<>();
        for (PlanningTemplateShift s : template.shifts()) {
            batchArgs.add(new Object[]{
                    s.id(),
                    template.organizationId(),
                    template.id(),
                    s.startDayOffset(),
                    Time.valueOf(s.startTime()),
                    s.endDayOffset(),
                    Time.valueOf(s.endTime()),
                    s.durationMinutes(),
                    s.employeeId(),
                    s.positionId()
            });
        }

        if (!batchArgs.isEmpty()) {
            jdbcTemplate.batchUpdate(sqlShift, batchArgs);
        }

        String sqlBreaks = """
                INSERT INTO planning_template_shift_breaks (
                    id, organization_id, template_shift_id, break_type,
                    start_offset_minutes, duration_minutes, is_computable, reduces_coverage, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        List<Object[]> breakBatchArgs = new ArrayList<>();
        for (PlanningTemplateShift s : template.shifts()) {
            if (s.breaks() != null) {
                for (PlanningTemplateShiftBreak b : s.breaks()) {
                    breakBatchArgs.add(new Object[]{
                            b.id() != null ? b.id() : UUID.randomUUID(),
                            template.organizationId(),
                            s.id(),
                            b.breakType(),
                            b.startOffsetMinutes(),
                            b.durationMinutes(),
                            b.isComputable(),
                            b.reducesCoverage()
                    });
                }
            }
        }

        if (!breakBatchArgs.isEmpty()) {
            jdbcTemplate.batchUpdate(sqlBreaks, breakBatchArgs);
        }

        return findById(template.organizationId(), template.id()).orElse(template);
    }

    @Override
    public Optional<PlanningTemplate> findById(UUID organizationId, UUID templateId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");

        String sqlHeader = """
                SELECT id, organization_id, site_id, name, description,
                       source_publication_id, shift_count, created_by_user_id,
                       created_at, updated_at
                FROM planning_templates
                WHERE organization_id = ? AND id = ?;
                """;

        List<PlanningTemplateHeader> headers = jdbcTemplate.query(sqlHeader, HEADER_ROW_MAPPER, organizationId, templateId);
        if (headers.isEmpty()) {
            return Optional.empty();
        }

        PlanningTemplateHeader header = headers.get(0);
        List<PlanningTemplateShift> shifts = findShiftsByTemplateId(organizationId, templateId);

        return Optional.of(new PlanningTemplate(
                header.id(),
                header.organizationId(),
                header.siteId(),
                header.name(),
                header.description(),
                header.sourcePublicationId(),
                shifts.size(),
                header.createdByUserId(),
                header.createdAt(),
                header.updatedAt(),
                shifts
        ));
    }

    @Override
    public List<PlanningTemplate> findAllBySite(UUID organizationId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, name, description,
                       source_publication_id, shift_count, created_by_user_id,
                       created_at, updated_at
                FROM planning_templates
                WHERE organization_id = ? AND site_id = ?
                ORDER BY name ASC;
                """;

        List<PlanningTemplateHeader> headers = jdbcTemplate.query(sql, HEADER_ROW_MAPPER, organizationId, siteId);
        List<PlanningTemplate> templates = new ArrayList<>();
        for (PlanningTemplateHeader h : headers) {
            templates.add(new PlanningTemplate(
                    h.id(),
                    h.organizationId(),
                    h.siteId(),
                    h.name(),
                    h.description(),
                    h.sourcePublicationId(),
                    h.shiftCount(),
                    h.createdByUserId(),
                    h.createdAt(),
                    h.updatedAt(),
                    List.of() // List view without eager shift loading
            ));
        }
        return templates;
    }

    @Override
    public Optional<PlanningTemplate> findByName(UUID organizationId, UUID siteId, String name) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, name, description,
                       source_publication_id, shift_count, created_by_user_id,
                       created_at, updated_at
                FROM planning_templates
                WHERE organization_id = ? AND site_id = ? AND LOWER(name) = LOWER(?);
                """;

        List<PlanningTemplateHeader> headers = jdbcTemplate.query(sql, HEADER_ROW_MAPPER, organizationId, siteId, name.trim());
        if (headers.isEmpty()) {
            return Optional.empty();
        }
        return findById(organizationId, headers.get(0).id());
    }

    @Override
    public boolean deleteTemplate(UUID organizationId, UUID templateId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");

        jdbcTemplate.update(
                "DELETE FROM planning_template_shift_breaks WHERE organization_id = ? AND template_shift_id IN (SELECT id FROM planning_template_shifts WHERE organization_id = ? AND template_id = ?)",
                organizationId, organizationId, templateId
        );
        jdbcTemplate.update(
                "DELETE FROM planning_template_shifts WHERE organization_id = ? AND template_id = ?",
                organizationId, templateId
        );
        int rows = jdbcTemplate.update(
                "DELETE FROM planning_templates WHERE organization_id = ? AND id = ?",
                organizationId, templateId
        );
        return rows > 0;
    }

    private List<PlanningTemplateShift> findShiftsByTemplateId(UUID organizationId, UUID templateId) {
        String sql = """
                SELECT id, organization_id, template_id, start_day_offset,
                       start_time, end_day_offset, end_time, duration_minutes,
                       employee_id, position_id, created_at
                FROM planning_template_shifts
                WHERE organization_id = ? AND template_id = ?
                ORDER BY start_day_offset ASC, start_time ASC;
                """;

        List<PlanningTemplateShift> rawShifts = jdbcTemplate.query(sql, SHIFT_ROW_MAPPER, organizationId, templateId);
        if (rawShifts.isEmpty()) {
            return List.of();
        }

        String sqlBreaks = """
                SELECT b.id, b.template_shift_id, b.break_type, b.start_offset_minutes,
                       b.duration_minutes, b.is_computable, b.reduces_coverage
                FROM planning_template_shift_breaks b
                JOIN planning_template_shifts s ON b.template_shift_id = s.id
                WHERE b.organization_id = ? AND s.template_id = ?
                ORDER BY b.start_offset_minutes ASC;
                """;

        Map<UUID, List<PlanningTemplateShiftBreak>> breaksByShift = new HashMap<>();
        jdbcTemplate.query(sqlBreaks, (rs) -> {
            UUID shiftId = toUuid(rs.getString("template_shift_id"));
            PlanningTemplateShiftBreak b = new PlanningTemplateShiftBreak(
                    toUuid(rs.getString("id")),
                    rs.getString("break_type"),
                    rs.getInt("start_offset_minutes"),
                    rs.getInt("duration_minutes"),
                    rs.getBoolean("is_computable"),
                    rs.getBoolean("reduces_coverage")
            );
            breaksByShift.computeIfAbsent(shiftId, k -> new ArrayList<>()).add(b);
        }, organizationId, templateId);

        List<PlanningTemplateShift> shifts = new ArrayList<>(rawShifts.size());
        for (PlanningTemplateShift s : rawShifts) {
            List<PlanningTemplateShiftBreak> shiftBreaks = breaksByShift.getOrDefault(s.id(), List.of());
            shifts.add(new PlanningTemplateShift(
                    s.id(),
                    s.organizationId(),
                    s.templateId(),
                    s.startDayOffset(),
                    s.startTime(),
                    s.endDayOffset(),
                    s.endTime(),
                    s.durationMinutes(),
                    s.employeeId(),
                    s.positionId(),
                    s.createdAt(),
                    shiftBreaks
            ));
        }

        return shifts;
    }

    private static UUID toUuid(String val) {
        return val != null ? UUID.fromString(val) : null;
    }

    private static Instant toInstant(ResultSet rs, String columnLabel) throws SQLException {
        Object obj = rs.getObject(columnLabel);
        if (obj == null) return null;
        if (obj instanceof OffsetDateTime odt) return odt.toInstant();
        if (obj instanceof java.sql.Timestamp ts) return ts.toInstant();
        try {
            OffsetDateTime odt = rs.getObject(columnLabel, OffsetDateTime.class);
            if (odt != null) return odt.toInstant();
        } catch (Exception ignored) {}
        java.sql.Timestamp ts = rs.getTimestamp(columnLabel);
        return ts != null ? ts.toInstant() : null;
    }

    private record PlanningTemplateHeader(
            UUID id,
            UUID organizationId,
            UUID siteId,
            String name,
            String description,
            UUID sourcePublicationId,
            int shiftCount,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt
    ) {}
}
