package com.turnoshift.shiftdrop.infrastructure.persistence;

import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropDomainException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropPublishedAssignmentView;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservation;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador Spring JDBC para persistencia de solicitudes de cesión unilateral,
 * reservas y eventos de auditoría (Bloque 5 / V41).
 */
@Repository
public class JdbcShiftDropRequestRepository implements ShiftDropRequestRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcShiftDropRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID toUuid(String val) {
        return val == null ? null : UUID.fromString(val);
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static final RowMapper<ShiftDropRequest> DROP_REQUEST_ROW_MAPPER = (rs, rn) -> new ShiftDropRequest(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("schedule_id")),
            toUuid(rs.getString("site_id")),
            toUuid(rs.getString("assignment_id")),
            toUuid(rs.getString("source_publication_id")),
            toUuid(rs.getString("source_revision_id")),
            toUuid(rs.getString("titular_employee_id")),
            toUuid(rs.getString("position_id")),
            toInstant(rs, "starts_at"),
            toInstant(rs, "ends_at"),
            ShiftDropStatus.valueOf(rs.getString("status")),
            rs.getString("reason_note"),
            toInstant(rs, "expires_at"),
            toInstant(rs, "resolved_at"),
            rs.getString("resolution_note"),
            toUuid(rs.getString("adjudicated_claim_id")),
            toUuid(rs.getString("applied_change_set_id")),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final RowMapper<ShiftDropReservation> RESERVATION_ROW_MAPPER = (rs, rn) -> new ShiftDropReservation(
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("assignment_id")),
            toUuid(rs.getString("shift_drop_id")),
            toInstant(rs, "created_at")
    );

    private static final RowMapper<ShiftDropEvent> EVENT_ROW_MAPPER = (rs, rn) -> new ShiftDropEvent(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("shift_drop_id")),
            rs.getInt("sequence_number"),
            rs.getString("previous_status") == null ? null : ShiftDropStatus.valueOf(rs.getString("previous_status")),
            ShiftDropStatus.valueOf(rs.getString("new_status")),
            rs.getString("actor_type"),
            toUuid(rs.getString("actor_user_id")),
            rs.getString("system_actor_code"),
            rs.getString("reason_code"),
            rs.getString("reason_note"),
            toUuid(rs.getString("correlation_id")),
            toInstant(rs, "occurred_at")
    );

    @Override
    public Optional<ShiftDropRequest> findById(UUID organizationId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ? AND id = ?;
                """;

        List<ShiftDropRequest> results = jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, dropId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<ShiftDropPublishedAssignmentView> findCurrentPublishedAssignment(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = """
                SELECT pa.assignment_id, pa.assignment_revision_id, pa.schedule_id, pa.publication_id,
                       s.site_id, ar.employee_id, ar.position_id, ar.starts_at, ar.ends_at,
                       ar.employee_name_snapshot, ar.position_name_snapshot
                FROM publication_assignments pa
                JOIN schedules s
                  ON pa.organization_id = s.organization_id AND pa.schedule_id = s.id
                JOIN schedule_publications p
                  ON s.organization_id = p.organization_id AND s.current_publication_id = p.id AND pa.publication_id = p.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                WHERE pa.organization_id = ? AND pa.assignment_id = ?;
                """;

        List<ShiftDropPublishedAssignmentView> list = jdbcTemplate.query(
                sql,
                (rs, rn) -> {
                    UUID revId = toUuid(rs.getString("assignment_revision_id"));
                    List<PlannedBreak> breaks = findBreaksForRevision(organizationId, revId);
                    return new ShiftDropPublishedAssignmentView(
                            organizationId,
                            toUuid(rs.getString("schedule_id")),
                            toUuid(rs.getString("site_id")),
                            toUuid(rs.getString("assignment_id")),
                            toUuid(rs.getString("publication_id")),
                            revId,
                            toUuid(rs.getString("employee_id")),
                            toUuid(rs.getString("position_id")),
                            toInstant(rs, "starts_at"),
                            toInstant(rs, "ends_at"),
                            rs.getString("employee_name_snapshot"),
                            rs.getString("position_name_snapshot"),
                            breaks
                    );
                },
                organizationId,
                assignmentId
        );

        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    @Override
    public List<PlannedBreak> findBreaksForRevision(UUID organizationId, UUID revisionId) {
        String sql = """
                SELECT id, break_type, break_start, break_end, is_computable, reduces_coverage
                FROM assignment_revision_breaks
                WHERE organization_id = ? AND assignment_revision_id = ?
                ORDER BY break_start;
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rn) -> new PlannedBreak(
                        toUuid(rs.getString("id")),
                        rs.getString("break_type"),
                        toInstant(rs, "break_start"),
                        toInstant(rs, "break_end"),
                        rs.getBoolean("is_computable"),
                        rs.getBoolean("reduces_coverage")
                ),
                organizationId,
                revisionId
        );
    }

    @Override
    public Optional<ShiftDropRequest> findByAssignmentId(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ? AND assignment_id = ?
                ORDER BY created_at DESC;
                """;

        List<ShiftDropRequest> results = jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, assignmentId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<ShiftDropRequest> findByTitularEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ? AND titular_employee_id = ?
                ORDER BY created_at DESC;
                """;

        return jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    public List<ShiftDropRequest> findAvailableInPool(UUID organizationId, UUID siteId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ?
                  AND status = 'DISPONIBLE_EN_BOLSA'
                  AND expires_at > ?
                  AND (? IS NULL OR site_id = ?)
                ORDER BY starts_at ASC;
                """;

        OffsetDateTime nowOdt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        return jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, nowOdt, siteId, siteId);
    }

    @Override
    public List<ShiftDropRequest> findBySchedule(UUID organizationId, UUID scheduleId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ? AND schedule_id = ?
                ORDER BY starts_at ASC;
                """;

        return jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, scheduleId);
    }

    @Override
    public List<ShiftDropRequest> findAllByOrganization(UUID organizationId, ShiftDropStatus statusFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                WHERE organization_id = ?
                  AND (? IS NULL OR status = ?)
                ORDER BY starts_at DESC;
                """;

        String statusStr = statusFilter == null ? null : statusFilter.name();
        return jdbcTemplate.query(sql, DROP_REQUEST_ROW_MAPPER, organizationId, statusStr, statusStr);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedShiftDropRequests findPageByOrganization(
            UUID organizationId,
            java.util.Set<UUID> authorizedSiteIds,
            UUID siteIdFilter,
            ShiftDropStatus statusFilter,
            int page,
            int size
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (authorizedSiteIds != null && authorizedSiteIds.isEmpty()) {
            return new PagedShiftDropRequests(List.of(), java.util.Map.of());
        }
        if (siteIdFilter != null && authorizedSiteIds != null && !authorizedSiteIds.contains(siteIdFilter)) {
            return new PagedShiftDropRequests(List.of(), java.util.Map.of());
        }

        StringBuilder where = new StringBuilder(" WHERE organization_id = ? ");
        List<Object> baseParams = new ArrayList<>();
        baseParams.add(organizationId);

        if (siteIdFilter != null) {
            where.append(" AND site_id = ? ");
            baseParams.add(siteIdFilter);
        } else if (authorizedSiteIds != null) {
            String placeholders = String.join(", ", java.util.Collections.nCopies(authorizedSiteIds.size(), "?"));
            where.append(" AND site_id IN (").append(placeholders).append(") ");
            baseParams.addAll(authorizedSiteIds);
        }

        String countSql = "SELECT status, COUNT(*) AS cnt FROM shift_drop_requests " + where + " GROUP BY status";

        StringBuilder pageSql = new StringBuilder("""
                SELECT id, organization_id, schedule_id, site_id, assignment_id,
                       source_publication_id, source_revision_id, titular_employee_id, position_id,
                       starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                       resolution_note, adjudicated_claim_id, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM shift_drop_requests
                """);
        pageSql.append(where);

        List<Object> pageParams = new ArrayList<>(baseParams);
        if (statusFilter != null) {
            pageSql.append(" AND status = ? ");
            pageParams.add(statusFilter.name());
        }
        pageSql.append(" ORDER BY created_at DESC, id DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY ");
        pageParams.add(page * size);
        pageParams.add(size);

        java.util.Map<ShiftDropStatus, Long> counts = new java.util.EnumMap<>(ShiftDropStatus.class);
        jdbcTemplate.query(countSql, rs -> {
            String st = rs.getString("status");
            long cnt = rs.getLong("cnt");
            try {
                counts.put(ShiftDropStatus.valueOf(st), cnt);
            } catch (IllegalArgumentException ignored) {
            }
        }, baseParams.toArray());

        List<ShiftDropRequest> items = jdbcTemplate.query(pageSql.toString(), DROP_REQUEST_ROW_MAPPER, pageParams.toArray());
        return new PagedShiftDropRequests(items, counts);
    }

    @Override
    @Transactional
    public ShiftDropRequest createShiftDropAtomic(
            ShiftDropRequest dropRequest,
            ShiftDropReservation reservation,
            ShiftDropEvent initialEvent
    ) {
        Objects.requireNonNull(dropRequest, "dropRequest no puede ser nulo");
        Objects.requireNonNull(reservation, "reservation no puede ser nulo");
        Objects.requireNonNull(initialEvent, "initialEvent no puede ser nulo");

        String insertReqSql = """
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id,
                    source_publication_id, source_revision_id, titular_employee_id, position_id,
                    starts_at, ends_at, status, reason_note, expires_at, resolved_at,
                    resolution_note, adjudicated_claim_id, applied_change_set_id,
                    lock_version, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        String insertResSql = """
                INSERT INTO shift_drop_reservations (
                    organization_id, assignment_id, shift_drop_id, created_at
                )
                VALUES (?, ?, ?, ?);
                """;

        String insertEventSql = """
                INSERT INTO shift_drop_events (
                    id, organization_id, shift_drop_id, sequence_number, previous_status,
                    new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                    reason_note, correlation_id, occurred_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        try {
            // 1. Insertar solicitud de cesión
            jdbcTemplate.update(
                    insertReqSql,
                    dropRequest.id(),
                    dropRequest.organizationId(),
                    dropRequest.scheduleId(),
                    dropRequest.siteId(),
                    dropRequest.assignmentId(),
                    dropRequest.sourcePublicationId(),
                    dropRequest.sourceRevisionId(),
                    dropRequest.titularEmployeeId(),
                    dropRequest.positionId(),
                    OffsetDateTime.ofInstant(dropRequest.startsAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(dropRequest.endsAt(), ZoneOffset.UTC),
                    dropRequest.status().name(),
                    dropRequest.reasonNote(),
                    OffsetDateTime.ofInstant(dropRequest.expiresAt(), ZoneOffset.UTC),
                    dropRequest.resolvedAt() == null ? null : OffsetDateTime.ofInstant(dropRequest.resolvedAt(), ZoneOffset.UTC),
                    dropRequest.resolutionNote(),
                    dropRequest.adjudicatedClaimId(),
                    dropRequest.appliedChangeSetId(),
                    dropRequest.lockVersion(),
                    OffsetDateTime.ofInstant(dropRequest.createdAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(dropRequest.updatedAt(), ZoneOffset.UTC)
            );

            // 2. Insertar reserva exclusiva de asignación
            try {
                jdbcTemplate.update(
                        insertResSql,
                        reservation.organizationId(),
                        reservation.assignmentId(),
                        reservation.shiftDropId(),
                        OffsetDateTime.ofInstant(reservation.createdAt(), ZoneOffset.UTC)
                );
            } catch (DuplicateKeyException dke) {
                throw new ShiftDropReservationConflictException(reservation.assignmentId());
            }

            // 3. Insertar evento inicial de auditoría
            jdbcTemplate.update(
                    insertEventSql,
                    initialEvent.id(),
                    initialEvent.organizationId(),
                    initialEvent.shiftDropId(),
                    initialEvent.sequenceNumber(),
                    initialEvent.previousStatus() == null ? null : initialEvent.previousStatus().name(),
                    initialEvent.newStatus().name(),
                    initialEvent.actorType(),
                    initialEvent.actorUserId(),
                    initialEvent.systemActorCode(),
                    initialEvent.reasonCode(),
                    initialEvent.reasonNote(),
                    initialEvent.correlationId(),
                    OffsetDateTime.ofInstant(initialEvent.occurredAt(), ZoneOffset.UTC)
            );

            return findById(dropRequest.organizationId(), dropRequest.id())
                    .orElseThrow(() -> new ShiftDropDomainException("No se pudo recuperar la solicitud creada"));

        } catch (DataAccessException e) {
            if (e instanceof DuplicateKeyException) {
                throw new ShiftDropConflictException("Conflicto al crear solicitud de cesión: el registro ya existe", e);
            }
            throw new ShiftDropDomainException("Error al crear solicitud de cesión", e);
        }
    }

    @Override
    @Transactional
    public ShiftDropRequest updateStatusWithOptimisticLock(
            ShiftDropRequest dropRequest,
            boolean releaseReservation,
            ShiftDropEvent event
    ) {
        Objects.requireNonNull(dropRequest, "dropRequest no puede ser nulo");
        Objects.requireNonNull(event, "event no puede ser nulo");

        String updateSql = """
                UPDATE shift_drop_requests
                SET status = ?,
                    reason_note = ?,
                    resolved_at = ?,
                    resolution_note = ?,
                    adjudicated_claim_id = ?,
                    applied_change_set_id = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ? AND lock_version = ?;
                """;

        String insertEventSql = """
                INSERT INTO shift_drop_events (
                    id, organization_id, shift_drop_id, sequence_number, previous_status,
                    new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                    reason_note, correlation_id, occurred_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        try {
            int rows = jdbcTemplate.update(
                    updateSql,
                    dropRequest.status().name(),
                    dropRequest.reasonNote(),
                    dropRequest.resolvedAt() == null ? null : OffsetDateTime.ofInstant(dropRequest.resolvedAt(), ZoneOffset.UTC),
                    dropRequest.resolutionNote(),
                    dropRequest.adjudicatedClaimId(),
                    dropRequest.appliedChangeSetId(),
                    dropRequest.organizationId(),
                    dropRequest.id(),
                    dropRequest.lockVersion() - 1
            );

            if (rows == 0) {
                throw new ShiftDropConflictException(
                        "La solicitud de cesión fue modificada concurrentemente o no existe (lock_version mismatch)"
                );
            }

            if (releaseReservation) {
                String deleteResSql = """
                        DELETE FROM shift_drop_reservations
                        WHERE organization_id = ? AND shift_drop_id = ?;
                        """;
                jdbcTemplate.update(deleteResSql, dropRequest.organizationId(), dropRequest.id());
            }

            jdbcTemplate.update(
                    insertEventSql,
                    event.id(),
                    event.organizationId(),
                    event.shiftDropId(),
                    event.sequenceNumber(),
                    event.previousStatus() == null ? null : event.previousStatus().name(),
                    event.newStatus().name(),
                    event.actorType(),
                    event.actorUserId(),
                    event.systemActorCode(),
                    event.reasonCode(),
                    event.reasonNote(),
                    event.correlationId(),
                    OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC)
            );

            return findById(dropRequest.organizationId(), dropRequest.id())
                    .orElseThrow(() -> new ShiftDropDomainException("No se pudo recuperar la solicitud actualizada"));

        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al actualizar estado de la solicitud de cesión", e);
        }
    }

    @Override
    public boolean isAssignmentReserved(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = """
                SELECT COUNT(1)
                FROM shift_drop_reservations
                WHERE organization_id = ? AND assignment_id = ?;
                """;
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, assignmentId);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al verificar reserva de asignación en cesión", e);
        }
    }

    @Override
    public Optional<ShiftDropReservation> findReservationByAssignment(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = """
                SELECT organization_id, assignment_id, shift_drop_id, created_at
                FROM shift_drop_reservations
                WHERE organization_id = ? AND assignment_id = ?;
                """;
        List<ShiftDropReservation> results = jdbcTemplate.query(sql, RESERVATION_ROW_MAPPER, organizationId, assignmentId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public int getNextEventSequenceNumber(UUID organizationId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        String sql = """
                SELECT ISNULL(MAX(sequence_number), 0) + 1
                FROM shift_drop_events
                WHERE organization_id = ? AND shift_drop_id = ?;
                """;
        try {
            Integer nextSeq = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, dropId);
            return nextSeq == null ? 1 : nextSeq;
        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al obtener siguiente número de secuencia de evento", e);
        }
    }

    @Override
    public List<ShiftDropEvent> findEventsByDropId(UUID organizationId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, shift_drop_id, sequence_number, previous_status,
                       new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                       reason_note, correlation_id, occurred_at
                FROM shift_drop_events
                WHERE organization_id = ? AND shift_drop_id = ?
                ORDER BY sequence_number ASC;
                """;

        return jdbcTemplate.query(sql, EVENT_ROW_MAPPER, organizationId, dropId);
    }
}
