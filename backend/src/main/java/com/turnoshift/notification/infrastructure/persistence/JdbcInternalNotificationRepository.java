package com.turnoshift.notification.infrastructure.persistence;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcInternalNotificationRepository implements InternalNotificationRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcInternalNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final RowMapper<InternalNotification> ROW_MAPPER = new RowMapper<>() {
        @Override
        public InternalNotification mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = rs.getObject("id", UUID.class);
            UUID orgId = rs.getObject("organization_id", UUID.class);
            UUID empId = rs.getObject("recipient_employee_id", UUID.class);
            UUID recipientUserId = null;
            try {
                recipientUserId = rs.getObject("recipient_user_id", UUID.class);
            } catch (SQLException ignored) {
            }
            String title = rs.getString("title");
            String message = rs.getString("message");
            NotificationType type = NotificationType.valueOf(rs.getString("type"));
            UUID scheduleId = rs.getObject("schedule_id", UUID.class);
            java.sql.Date ws = rs.getDate("week_start");
            LocalDate weekStart = ws != null ? ws.toLocalDate() : null;
            UUID publicationId = rs.getObject("publication_id", UUID.class);
            Integer pubNumber = rs.getObject("publication_number", Integer.class);
            UUID referenceId = null;
            try {
                referenceId = rs.getObject("reference_id", UUID.class);
            } catch (SQLException ignored) {
            }
            boolean isRead = rs.getBoolean("is_read");
            Instant readAt = toInstant(rs.getObject("read_at", OffsetDateTime.class));
            Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));

            return new InternalNotification(
                    id, orgId, empId, recipientUserId, title, message, type, scheduleId,
                    weekStart, publicationId, pubNumber, referenceId, isRead, readAt,
                    createdAt != null ? createdAt : Instant.now()
            );
        }
    };

    private static Instant toInstant(OffsetDateTime odt) {
        return odt != null ? odt.toInstant() : null;
    }

    @Override
    public void saveAllIdempotent(List<InternalNotification> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return;
        }

        String insertPublicationSql = """
                IF NOT EXISTS (
                    SELECT 1 FROM internal_notifications
                    WHERE organization_id = ? AND publication_id = ? AND recipient_employee_id = ? AND reference_id IS NULL
                )
                BEGIN
                    INSERT INTO internal_notifications (
                        id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                        schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                END
                """;

        String insertUserRequestSql = """
                IF NOT EXISTS (
                    SELECT 1 FROM internal_notifications
                    WHERE organization_id = ? AND recipient_user_id = ? AND reference_id = ? AND type = ?
                )
                BEGIN
                    INSERT INTO internal_notifications (
                        id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                        schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                END
                """;

        String insertEmployeeRequestSql = """
                IF NOT EXISTS (
                    SELECT 1 FROM internal_notifications
                    WHERE organization_id = ? AND recipient_employee_id = ? AND reference_id = ? AND type = ?
                )
                BEGIN
                    INSERT INTO internal_notifications (
                        id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                        schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                END
                """;

        try {
            for (InternalNotification n : notifications) {
                java.sql.Date weekStartDate = n.weekStart() != null ? java.sql.Date.valueOf(n.weekStart()) : null;
                OffsetDateTime readAtOdt = n.readAt() != null ? OffsetDateTime.ofInstant(n.readAt(), ZoneOffset.UTC) : null;
                OffsetDateTime createdAtOdt = OffsetDateTime.ofInstant(n.createdAt(), ZoneOffset.UTC);

                if (n.referenceId() == null) {
                    jdbcTemplate.update(
                            insertPublicationSql,
                            n.organizationId(),
                            n.publicationId(),
                            n.recipientEmployeeId(),
                            n.id(),
                            n.organizationId(),
                            n.recipientEmployeeId(),
                            n.recipientUserId(),
                            n.title(),
                            n.message(),
                            n.type().name(),
                            n.scheduleId(),
                            weekStartDate,
                            n.publicationId(),
                            n.publicationNumber(),
                            null,
                            n.isRead() ? 1 : 0,
                            readAtOdt,
                            createdAtOdt
                    );
                } else if (n.recipientUserId() != null) {
                    jdbcTemplate.update(
                            insertUserRequestSql,
                            n.organizationId(),
                            n.recipientUserId(),
                            n.referenceId(),
                            n.type().name(),
                            n.id(),
                            n.organizationId(),
                            n.recipientEmployeeId(),
                            n.recipientUserId(),
                            n.title(),
                            n.message(),
                            n.type().name(),
                            n.scheduleId(),
                            weekStartDate,
                            n.publicationId(),
                            n.publicationNumber(),
                            n.referenceId(),
                            n.isRead() ? 1 : 0,
                            readAtOdt,
                            createdAtOdt
                    );
                } else {
                    jdbcTemplate.update(
                            insertEmployeeRequestSql,
                            n.organizationId(),
                            n.recipientEmployeeId(),
                            n.referenceId(),
                            n.type().name(),
                            n.id(),
                            n.organizationId(),
                            n.recipientEmployeeId(),
                            n.recipientUserId(),
                            n.title(),
                            n.message(),
                            n.type().name(),
                            n.scheduleId(),
                            weekStartDate,
                            n.publicationId(),
                            n.publicationNumber(),
                            n.referenceId(),
                            n.isRead() ? 1 : 0,
                            readAtOdt,
                            createdAtOdt
                    );
                }
            }
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al persistir notificaciones internas de horario de forma idempotente", e);
        }
    }

    private static class RecipientPredicate {
        final String sql;
        final List<Object> params;

        RecipientPredicate(String sql, List<Object> params) {
            this.sql = sql;
            this.params = params;
        }
    }

    private RecipientPredicate buildRecipientPredicate(UUID userId, UUID employeeId) {
        if (userId != null && employeeId != null) {
            return new RecipientPredicate(
                    "(recipient_user_id = ? OR recipient_employee_id = ?)",
                    List.of(userId, employeeId)
            );
        } else if (userId != null) {
            return new RecipientPredicate(
                    "recipient_user_id = ?",
                    List.of(userId)
            );
        } else if (employeeId != null) {
            return new RecipientPredicate(
                    "recipient_employee_id = ?",
                    List.of(employeeId)
            );
        } else {
            return new RecipientPredicate("1 = 0", List.of());
        }
    }

    @Override
    public List<InternalNotification> findByRecipient(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = """
                SELECT id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                       schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                FROM internal_notifications
                WHERE organization_id = ? AND\s""" + pred.sql
                + (unreadOnly ? " AND is_read = 0" : "")
                + " ORDER BY created_at DESC;";

        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        args.addAll(pred.params);

        try {
            return jdbcTemplate.query(sql, ROW_MAPPER, args.toArray());
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al consultar notificaciones internas del destinatario", e);
        }
    }

    @Override
    public List<InternalNotification> findPageByRecipient(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly, int offset, int limit) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = "SELECT id, organization_id, recipient_employee_id, recipient_user_id, title, message, type, "
                + "schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at "
                + "FROM internal_notifications WHERE organization_id = ? AND " + pred.sql
                + (unreadOnly ? " AND is_read = 0" : "")
                + " ORDER BY created_at DESC, id DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        args.addAll(pred.params);
        args.add(offset);
        args.add(limit);
        try {
            return jdbcTemplate.query(sql, ROW_MAPPER, args.toArray());
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al consultar notificaciones internas del destinatario", e);
        }
    }

    @Override
    public int countUnread(UUID organizationId, UUID userId, UUID employeeId) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND " + pred.sql + " AND is_read = 0;";

        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        args.addAll(pred.params);

        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, args.toArray());
            return count != null ? count : 0;
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al contar notificaciones no leídas", e);
        }
    }

    @Override
    public boolean markAsRead(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId, Instant readAt) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = "UPDATE internal_notifications SET is_read = 1, read_at = ? WHERE organization_id = ? AND id = ? AND is_read = 0 AND " + pred.sql + ";";

        List<Object> args = new ArrayList<>();
        args.add(OffsetDateTime.ofInstant(readAt, ZoneOffset.UTC));
        args.add(organizationId);
        args.add(notificationId);
        args.addAll(pred.params);

        try {
            int rows = jdbcTemplate.update(sql, args.toArray());
            return rows > 0;
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al marcar notificación como leída", e);
        }
    }

    @Override
    public int markAllAsRead(UUID organizationId, UUID userId, UUID employeeId, Instant readAt) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = "UPDATE internal_notifications SET is_read = 1, read_at = ? WHERE organization_id = ? AND is_read = 0 AND " + pred.sql + ";";

        List<Object> args = new ArrayList<>();
        args.add(OffsetDateTime.ofInstant(readAt, ZoneOffset.UTC));
        args.add(organizationId);
        args.addAll(pred.params);

        try {
            return jdbcTemplate.update(sql, args.toArray());
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al marcar todas las notificaciones como leídas", e);
        }
    }

    @Override
    public Optional<InternalNotification> findById(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId) {
        RecipientPredicate pred = buildRecipientPredicate(userId, employeeId);
        String sql = """
                SELECT id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                       schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                FROM internal_notifications
                WHERE organization_id = ? AND id = ? AND\s""" + pred.sql + ";";

        List<Object> args = new ArrayList<>();
        args.add(organizationId);
        args.add(notificationId);
        args.addAll(pred.params);

        try {
            List<InternalNotification> list = jdbcTemplate.query(sql, ROW_MAPPER, args.toArray());
            return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al consultar notificación por ID", e);
        }
    }

    @Override
    public List<ReviewerRecipient> findActiveReviewers(UUID organizationId) {
        String sql = """
                SELECT id, employee_id, role_code, display_name
                FROM app_users
                WHERE organization_id = ?
                  AND is_active = 1
                  AND role_code IN ('ADMINISTRADOR', 'SUPERVISOR')
                ORDER BY display_name ASC;
                """;
        try {
            return jdbcTemplate.query(
                    sql,
                    (rs, rn) -> new ReviewerRecipient(
                            rs.getObject("id", UUID.class),
                            rs.getObject("employee_id", UUID.class),
                            rs.getString("role_code"),
                            rs.getString("display_name")
                    ),
                    organizationId
            );
        } catch (DataAccessException e) {
            throw new NotificationDataAccessException("Error al consultar revisores activos de la organización", e);
        }
    }
}
