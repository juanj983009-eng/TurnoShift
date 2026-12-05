package com.turnoshift.swap.infrastructure.persistence;

import com.turnoshift.swap.domain.SwapAssignmentReservation;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapCandidateRecord;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapDomainException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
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

@Repository
public class JdbcSwapRequestRepository implements SwapRequestRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcSwapRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID toUuid(String val) {
        return val == null ? null : UUID.fromString(val);
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static final RowMapper<SwapRequest> SWAP_REQUEST_ROW_MAPPER = (rs, rn) -> new SwapRequest(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("requester_user_id")),
            toUuid(rs.getString("recipient_user_id")),
            toUuid(rs.getString("source_schedule_id")),
            toUuid(rs.getString("source_publication_id")),
            toUuid(rs.getString("source_assignment_id")),
            toUuid(rs.getString("source_revision_id")),
            toUuid(rs.getString("target_schedule_id")),
            toUuid(rs.getString("target_publication_id")),
            toUuid(rs.getString("target_assignment_id")),
            toUuid(rs.getString("target_revision_id")),
            SwapStatus.valueOf(rs.getString("status")),
            toInstant(rs, "expires_at"),
            toInstant(rs, "resolved_at"),
            rs.getString("resolution_code"),
            rs.getString("resolution_note"),
            toUuid(rs.getString("applied_change_set_id")),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final RowMapper<SwapEvent> SWAP_EVENT_ROW_MAPPER = (rs, rn) -> new SwapEvent(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("swap_request_id")),
            rs.getInt("sequence_number"),
            rs.getString("previous_status") == null ? null : SwapStatus.valueOf(rs.getString("previous_status")),
            SwapStatus.valueOf(rs.getString("new_status")),
            rs.getString("actor_type"),
            toUuid(rs.getString("actor_user_id")),
            rs.getString("system_actor_code"),
            rs.getString("reason_code"),
            rs.getString("reason_note"),
            toUuid(rs.getString("correlation_id")),
            toInstant(rs, "occurred_at")
    );

    @Override
    public Optional<SwapRequest> findById(UUID organizationId, UUID swapId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, requester_user_id, recipient_user_id,
                       source_schedule_id, source_publication_id, source_assignment_id, source_revision_id,
                       target_schedule_id, target_publication_id, target_assignment_id, target_revision_id,
                       status, expires_at, resolved_at, resolution_code, resolution_note,
                       applied_change_set_id, lock_version, created_at, updated_at
                FROM swap_requests
                WHERE organization_id = ? AND id = ?;
                """;
        try {
            List<SwapRequest> list = jdbcTemplate.query(sql, SWAP_REQUEST_ROW_MAPPER, organizationId, swapId);
            return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar solicitud de intercambio", e);
        }
    }

    @Override
    public List<SwapRequest> findByUser(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, requester_user_id, recipient_user_id,
                       source_schedule_id, source_publication_id, source_assignment_id, source_revision_id,
                       target_schedule_id, target_publication_id, target_assignment_id, target_revision_id,
                       status, expires_at, resolved_at, resolution_code, resolution_note,
                       applied_change_set_id, lock_version, created_at, updated_at
                FROM swap_requests
                WHERE organization_id = ? AND (requester_user_id = ? OR recipient_user_id = ?)
                ORDER BY created_at DESC;
                """;
        try {
            return jdbcTemplate.query(sql, SWAP_REQUEST_ROW_MAPPER, organizationId, userId, userId);
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar solicitudes del usuario", e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PagedSwapRequests findPageByUser(
            UUID organizationId,
            UUID userId,
            java.util.Set<SwapStatus> statusFilters,
            String directionFilter,
            String searchQuery,
            int page,
            int size
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        StringBuilder fromJoin = new StringBuilder("""
                 FROM swap_requests sr
                 LEFT JOIN app_users req_u ON req_u.id = sr.requester_user_id AND req_u.organization_id = sr.organization_id
                 LEFT JOIN app_users rec_u ON rec_u.id = sr.recipient_user_id AND rec_u.organization_id = sr.organization_id
                """);
        StringBuilder where = new StringBuilder(" WHERE sr.organization_id = ? ");
        List<Object> baseParams = new ArrayList<>();
        baseParams.add(organizationId);

        if ("SENT".equalsIgnoreCase(directionFilter)) {
            where.append(" AND sr.requester_user_id = ? ");
            baseParams.add(userId);
        } else if ("RECEIVED".equalsIgnoreCase(directionFilter)) {
            where.append(" AND sr.recipient_user_id = ? ");
            baseParams.add(userId);
        } else {
            where.append(" AND (sr.requester_user_id = ? OR sr.recipient_user_id = ?) ");
            baseParams.add(userId);
            baseParams.add(userId);
        }

        if (searchQuery != null && !searchQuery.isBlank()) {
            String likePattern = "%" + searchQuery.trim().toLowerCase(java.util.Locale.ROOT) + "%";
            where.append(" AND (LOWER(COALESCE(req_u.display_name, '')) LIKE ? OR LOWER(COALESCE(rec_u.display_name, '')) LIKE ? OR LOWER(COALESCE(sr.resolution_note, '')) LIKE ?) ");
            baseParams.add(likePattern);
            baseParams.add(likePattern);
            baseParams.add(likePattern);
        }

        String countSql = "SELECT sr.status, COUNT(*) AS cnt " + fromJoin + where + " GROUP BY sr.status";

        StringBuilder pageSql = new StringBuilder("""
                SELECT sr.id, sr.organization_id, sr.requester_user_id, sr.recipient_user_id,
                       sr.source_schedule_id, sr.source_publication_id, sr.source_assignment_id, sr.source_revision_id,
                       sr.target_schedule_id, sr.target_publication_id, sr.target_assignment_id, sr.target_revision_id,
                       sr.status, sr.expires_at, sr.resolved_at, sr.resolution_code, sr.resolution_note,
                       sr.applied_change_set_id, sr.lock_version, sr.created_at, sr.updated_at
                """);
        pageSql.append(fromJoin).append(where);

        List<Object> pageParams = new ArrayList<>(baseParams);
        if (statusFilters != null && !statusFilters.isEmpty()) {
            String placeholders = String.join(", ", java.util.Collections.nCopies(statusFilters.size(), "?"));
            pageSql.append(" AND sr.status IN (").append(placeholders).append(") ");
            for (SwapStatus st : statusFilters) {
                pageParams.add(st.name());
            }
        }
        pageSql.append(" ORDER BY sr.created_at DESC, sr.id DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY ");
        pageParams.add(page * size);
        pageParams.add(size);

        try {
            java.util.Map<SwapStatus, Long> counts = new java.util.EnumMap<>(SwapStatus.class);
            jdbcTemplate.query(countSql, rs -> {
                String st = rs.getString("status");
                long cnt = rs.getLong("cnt");
                try {
                    counts.put(SwapStatus.valueOf(st), cnt);
                } catch (IllegalArgumentException ignored) {
                }
            }, baseParams.toArray());

            List<SwapRequest> items = jdbcTemplate.query(pageSql.toString(), SWAP_REQUEST_ROW_MAPPER, pageParams.toArray());
            return new PagedSwapRequests(items, counts);
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar página de solicitudes del usuario", e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findActiveSourceAssignmentIdsByUser(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        String sql = """
                SELECT DISTINCT source_assignment_id
                FROM swap_requests
                WHERE organization_id = ?
                  AND (requester_user_id = ? OR recipient_user_id = ?)
                  AND status IN ('PENDIENTE_COMPANERO', 'PENDIENTE_SUPERVISOR')
                """;
        try {
            return jdbcTemplate.query(
                    sql,
                    (rs, rowNum) -> UUID.fromString(rs.getString("source_assignment_id")),
                    organizationId,
                    userId,
                    userId
            );
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar turnos con intercambio activo", e);
        }
    }

    @Override
    public List<SwapRequest> findAllByOrganization(UUID organizationId, SwapStatus statusFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, requester_user_id, recipient_user_id,
                       source_schedule_id, source_publication_id, source_assignment_id, source_revision_id,
                       target_schedule_id, target_publication_id, target_assignment_id, target_revision_id,
                       status, expires_at, resolved_at, resolution_code, resolution_note,
                       applied_change_set_id, lock_version, created_at, updated_at
                FROM swap_requests
                WHERE organization_id = ?
                  AND (? IS NULL OR status = ?)
                ORDER BY created_at DESC;
                """;
        try {
            String filter = statusFilter == null ? null : statusFilter.name();
            return jdbcTemplate.query(sql, SWAP_REQUEST_ROW_MAPPER, organizationId, filter, filter);
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar solicitudes de la organización", e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PagedSwapRequests findPageByOrganization(
            UUID organizationId,
            java.util.Set<UUID> authorizedSiteIds,
            SwapStatus statusFilter,
            int page,
            int size
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (authorizedSiteIds != null && authorizedSiteIds.isEmpty()) {
            return new PagedSwapRequests(List.of(), java.util.Map.of());
        }

        StringBuilder fromJoin = new StringBuilder(" FROM swap_requests sr ");
        StringBuilder where = new StringBuilder(" WHERE sr.organization_id = ? ");
        List<Object> baseParams = new ArrayList<>();
        baseParams.add(organizationId);

        if (authorizedSiteIds != null) {
            fromJoin.append(" JOIN schedules sc ON sc.id = sr.source_schedule_id AND sc.organization_id = sr.organization_id ");
            String placeholders = String.join(", ", java.util.Collections.nCopies(authorizedSiteIds.size(), "?"));
            where.append(" AND sc.site_id IN (").append(placeholders).append(") ");
            baseParams.addAll(authorizedSiteIds);
        }

        String countSql = "SELECT sr.status, COUNT(*) AS cnt " + fromJoin + where + " GROUP BY sr.status";

        StringBuilder pageSql = new StringBuilder("""
                SELECT sr.id, sr.organization_id, sr.requester_user_id, sr.recipient_user_id,
                       sr.source_schedule_id, sr.source_publication_id, sr.source_assignment_id, sr.source_revision_id,
                       sr.target_schedule_id, sr.target_publication_id, sr.target_assignment_id, sr.target_revision_id,
                       sr.status, sr.expires_at, sr.resolved_at, sr.resolution_code, sr.resolution_note,
                       sr.applied_change_set_id, sr.lock_version, sr.created_at, sr.updated_at
                """);
        pageSql.append(fromJoin).append(where);

        List<Object> pageParams = new ArrayList<>(baseParams);
        if (statusFilter != null) {
            pageSql.append(" AND sr.status = ? ");
            pageParams.add(statusFilter.name());
        }
        pageSql.append(" ORDER BY sr.created_at DESC, sr.id DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY ");
        pageParams.add(page * size);
        pageParams.add(size);

        try {
            java.util.Map<SwapStatus, Long> counts = new java.util.EnumMap<>(SwapStatus.class);
            jdbcTemplate.query(countSql, rs -> {
                String st = rs.getString("status");
                long cnt = rs.getLong("cnt");
                try {
                    counts.put(SwapStatus.valueOf(st), cnt);
                } catch (IllegalArgumentException ignored) {
                }
            }, baseParams.toArray());

            List<SwapRequest> items = jdbcTemplate.query(pageSql.toString(), SWAP_REQUEST_ROW_MAPPER, pageParams.toArray());
            return new PagedSwapRequests(items, counts);
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar página de solicitudes de intercambio", e);
        }
    }

    @Override
    public boolean isAssignmentReserved(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = """
                SELECT COUNT(1)
                FROM swap_assignment_reservations
                WHERE organization_id = ? AND assignment_id = ?;
                """;
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, assignmentId);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al verificar reserva de asignación", e);
        }
    }

    @Override
    @Transactional
    public SwapRequest createSwapAtomic(
            SwapRequest swapRequest,
            List<SwapAssignmentReservation> reservations,
            SwapEvent initialEvent
    ) {
        Objects.requireNonNull(swapRequest, "swapRequest no puede ser nulo");
        Objects.requireNonNull(reservations, "reservations no puede ser nulo");
        Objects.requireNonNull(initialEvent, "initialEvent no puede ser nulo");

        String insertReqSql = """
                INSERT INTO swap_requests (
                    id, organization_id, requester_user_id, recipient_user_id,
                    source_schedule_id, source_publication_id, source_assignment_id, source_revision_id,
                    target_schedule_id, target_publication_id, target_assignment_id, target_revision_id,
                    status, expires_at, resolved_at, resolution_code, resolution_note,
                    applied_change_set_id, lock_version, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME());
                """;

        String insertResSql = """
                INSERT INTO swap_assignment_reservations (
                    organization_id, assignment_id, swap_request_id, side, created_at
                )
                VALUES (?, ?, ?, ?, SYSUTCDATETIME());
                """;

        String insertEventSql = """
                INSERT INTO swap_events (
                    id, organization_id, swap_request_id, sequence_number, previous_status,
                    new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                    reason_note, correlation_id, occurred_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        try {
            // 1. Insertar solicitud
            jdbcTemplate.update(
                    insertReqSql,
                    swapRequest.id(),
                    swapRequest.organizationId(),
                    swapRequest.requesterUserId(),
                    swapRequest.recipientUserId(),
                    swapRequest.sourceScheduleId(),
                    swapRequest.sourcePublicationId(),
                    swapRequest.sourceAssignmentId(),
                    swapRequest.sourceRevisionId(),
                    swapRequest.targetScheduleId(),
                    swapRequest.targetPublicationId(),
                    swapRequest.targetAssignmentId(),
                    swapRequest.targetRevisionId(),
                    swapRequest.status().name(),
                    OffsetDateTime.ofInstant(swapRequest.expiresAt(), ZoneOffset.UTC),
                    swapRequest.resolvedAt() == null ? null : OffsetDateTime.ofInstant(swapRequest.resolvedAt(), ZoneOffset.UTC),
                    swapRequest.resolutionCode(),
                    swapRequest.resolutionNote(),
                    swapRequest.appliedChangeSetId(),
                    swapRequest.lockVersion()
            );

            // 2. Insertar reservas exclusivas de asignación
            for (SwapAssignmentReservation res : reservations) {
                try {
                    jdbcTemplate.update(
                            insertResSql,
                            res.organizationId(),
                            res.assignmentId(),
                            res.swapRequestId(),
                            res.side()
                    );
                } catch (DuplicateKeyException dke) {
                    throw new SwapAssignmentReservedException(res.assignmentId());
                }
            }

            // 3. Insertar evento inicial
            jdbcTemplate.update(
                    insertEventSql,
                    initialEvent.id(),
                    initialEvent.organizationId(),
                    initialEvent.swapRequestId(),
                    initialEvent.sequenceNumber(),
                    initialEvent.previousStatus() == null ? null : initialEvent.previousStatus().name(),
                    initialEvent.newStatus().name(),
                    initialEvent.actorType(),
                    initialEvent.actorUserId(),
                    initialEvent.systemActorCode(),
                    initialEvent.reasonCode(),
                    initialEvent.reasonNote(),
                    initialEvent.correlationId()
            );

            return findById(swapRequest.organizationId(), swapRequest.id())
                    .orElseThrow(() -> new SwapDomainException("No se pudo recuperar la solicitud creada"));

        } catch (DataAccessException e) {
            if (e instanceof DuplicateKeyException) {
                throw new SwapConflictException("Conflicto al crear solicitud de intercambio: una de las asignaciones ya está reservada");
            }
            throw new SwapDomainException("Error al crear solicitud de intercambio", e);
        }
    }

    @Override
    @Transactional
    public SwapRequest updateStatusAtomic(
            SwapRequest swapRequest,
            boolean releaseReservations,
            SwapEvent event
    ) {
        Objects.requireNonNull(swapRequest, "swapRequest no puede ser nulo");
        Objects.requireNonNull(event, "event no puede ser nulo");

        String updateSql = """
                UPDATE swap_requests
                SET status = ?,
                    resolved_at = ?,
                    resolution_code = ?,
                    resolution_note = ?,
                    applied_change_set_id = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ? AND lock_version = ?;
                """;

        String insertEventSql = """
                INSERT INTO swap_events (
                    id, organization_id, swap_request_id, sequence_number, previous_status,
                    new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                    reason_note, correlation_id, occurred_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        try {
            int rows = jdbcTemplate.update(
                    updateSql,
                    swapRequest.status().name(),
                    swapRequest.resolvedAt() == null ? null : OffsetDateTime.ofInstant(swapRequest.resolvedAt(), ZoneOffset.UTC),
                    swapRequest.resolutionCode(),
                    swapRequest.resolutionNote(),
                    swapRequest.appliedChangeSetId(),
                    swapRequest.organizationId(),
                    swapRequest.id(),
                    swapRequest.lockVersion() - 1 // La versión anterior esperada
            );

            if (rows == 0) {
                throw new SwapConflictException("Conflicto de concurrencia al actualizar solicitud de intercambio: " + swapRequest.id());
            }

            if (releaseReservations) {
                String deleteResSql = """
                        DELETE FROM swap_assignment_reservations
                        WHERE organization_id = ? AND swap_request_id = ?;
                        """;
                jdbcTemplate.update(deleteResSql, swapRequest.organizationId(), swapRequest.id());
            }

            jdbcTemplate.update(
                    insertEventSql,
                    event.id(),
                    event.organizationId(),
                    event.swapRequestId(),
                    event.sequenceNumber(),
                    event.previousStatus() == null ? null : event.previousStatus().name(),
                    event.newStatus().name(),
                    event.actorType(),
                    event.actorUserId(),
                    event.systemActorCode(),
                    event.reasonCode(),
                    event.reasonNote(),
                    event.correlationId()
            );

            return findById(swapRequest.organizationId(), swapRequest.id())
                    .orElseThrow(() -> new SwapDomainException("No se pudo recuperar la solicitud actualizada"));

        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al actualizar estado de solicitud de intercambio", e);
        }
    }

    @Override
    public List<SwapCandidateRecord> findEligibleCandidates(
            UUID organizationId,
            UUID sourceAssignmentId,
            UUID positionId,
            UUID siteId,
            UUID excludeEmployeeId,
            Instant from,
            Instant toExclusive
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(sourceAssignmentId, "sourceAssignmentId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(excludeEmployeeId, "excludeEmployeeId no puede ser nulo");
        Objects.requireNonNull(from, "from no puede ser nulo");
        Objects.requireNonNull(toExclusive, "toExclusive no puede ser nulo");

        String sql = """
                SELECT a.id AS assignment_id, ar.id AS revision_id, s.id AS schedule_id, p.id AS publication_id,
                       ar.employee_id, ar.employee_name_snapshot, ar.position_id, ar.position_name_snapshot,
                       ar.starts_at, ar.ends_at
                FROM publication_assignments pa
                JOIN schedule_publications p
                  ON pa.organization_id = p.organization_id AND pa.publication_id = p.id
                JOIN schedules s
                  ON p.organization_id = s.organization_id AND p.schedule_id = s.id AND s.current_publication_id = p.id
                JOIN assignments a
                  ON pa.organization_id = a.organization_id AND pa.assignment_id = a.id
                JOIN assignment_revisions ar
                  ON pa.organization_id = ar.organization_id AND pa.assignment_revision_id = ar.id
                JOIN employees e
                  ON ar.organization_id = e.organization_id AND ar.employee_id = e.id
                JOIN app_users u
                  ON e.organization_id = u.organization_id AND u.employee_id = e.id
                WHERE pa.organization_id = ?
                  AND s.site_id = ?
                  AND ar.position_id = ?
                  AND ar.employee_id <> ?
                  AND e.is_active = 1
                  AND u.is_active = 1
                  AND ar.starts_at >= ?
                  AND ar.starts_at < ?
                  AND ar.starts_at > SYSUTCDATETIME()
                  AND a.id <> ?
                  AND NOT EXISTS (
                      SELECT 1 FROM swap_assignment_reservations r
                      WHERE r.organization_id = pa.organization_id AND r.assignment_id = a.id
                  )
                ORDER BY ar.starts_at;
                """;

        try {
            return jdbcTemplate.query(
                    sql,
                    (rs, rn) -> new SwapCandidateRecord(
                            toUuid(rs.getString("assignment_id")),
                            toUuid(rs.getString("revision_id")),
                            toUuid(rs.getString("schedule_id")),
                            toUuid(rs.getString("publication_id")),
                            toUuid(rs.getString("employee_id")),
                            rs.getString("employee_name_snapshot"),
                            toUuid(rs.getString("position_id")),
                            rs.getString("position_name_snapshot"),
                            toInstant(rs, "starts_at"),
                            toInstant(rs, "ends_at")
                    ),
                    organizationId,
                    siteId,
                    positionId,
                    excludeEmployeeId,
                    OffsetDateTime.ofInstant(from, ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(toExclusive, ZoneOffset.UTC),
                    sourceAssignmentId
            );
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar candidatos elegibles para intercambio", e);
        }
    }

    @Override
    public List<SwapEvent> findEventsBySwapId(UUID organizationId, UUID swapId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, swap_request_id, sequence_number, previous_status,
                       new_status, actor_type, actor_user_id, system_actor_code, reason_code,
                       reason_note, correlation_id, occurred_at
                FROM swap_events
                WHERE organization_id = ? AND swap_request_id = ?
                ORDER BY sequence_number ASC;
                """;
        try {
            return jdbcTemplate.query(sql, SWAP_EVENT_ROW_MAPPER, organizationId, swapId);
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al consultar eventos del intercambio", e);
        }
    }

    @Override
    @Transactional
    public int expireOverduePendingSwaps(UUID organizationId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = """
                SELECT id, organization_id, requester_user_id, recipient_user_id,
                       source_schedule_id, source_publication_id, source_assignment_id, source_revision_id,
                       target_schedule_id, target_publication_id, target_assignment_id, target_revision_id,
                       status, expires_at, resolved_at, resolution_code, resolution_note,
                       applied_change_set_id, lock_version, created_at, updated_at
                FROM swap_requests
                WHERE organization_id = ?
                  AND status IN ('PENDIENTE_COMPANERO', 'PENDIENTE_SUPERVISOR')
                  AND expires_at <= ?;
                """;
        try {
            List<SwapRequest> overdue = jdbcTemplate.query(
                    sql,
                    SWAP_REQUEST_ROW_MAPPER,
                    organizationId,
                    OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
            );
            int expiredCount = 0;
            for (SwapRequest swap : overdue) {
                try {
                    List<SwapEvent> events = findEventsBySwapId(organizationId, swap.id());
                    SwapRequest expired = swap.expire(now);
                    SwapEvent expEvent = new SwapEvent(
                            UUID.randomUUID(),
                            organizationId,
                            swap.id(),
                            events.size() + 1,
                            swap.status(),
                            SwapStatus.VENCIDA,
                            "SYSTEM",
                            null,
                            "EXPIRATION_CHECK",
                            "EXPIRED",
                            "Solicitud vencida porque uno de los turnos ha comenzado",
                            UUID.randomUUID(),
                            now
                    );
                    updateStatusAtomic(expired, true, expEvent);
                    expiredCount++;
                } catch (SwapConflictException ignored) {
                    // Concurrent transition already updated this swap request
                }
            }
            return expiredCount;
        } catch (DataAccessException e) {
            throw new SwapDomainException("Error al expirar solicitudes de intercambio vencidas", e);
        }
    }
}
