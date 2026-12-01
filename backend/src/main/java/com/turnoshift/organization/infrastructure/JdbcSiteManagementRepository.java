package com.turnoshift.organization.infrastructure;

import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteCodeAlreadyExistsException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SupervisorSiteScopeItem;
import com.turnoshift.organization.domain.SupervisorUserSummary;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class JdbcSiteManagementRepository implements SiteManagementRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcSiteManagementRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID getUuid(ResultSet rs, String col) throws SQLException {
        Object obj = rs.getObject(col);
        if (obj == null) return null;
        if (obj instanceof UUID u) return u;
        return UUID.fromString(obj.toString());
    }

    private static final RowMapper<Site> SITE_ROW_MAPPER = (rs, rowNum) -> new Site(
            getUuid(rs, "id"),
            getUuid(rs, "organization_id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("is_active"),
            rs.getBoolean("is_primary"),
            rs.getLong("lock_version"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant()
    );

    @Override
    public void acquireSiteLicenseLock(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new OrganizationConfigurationDataAccessException(
                    "No se puede adquirir el bloqueo de licencia de sedes: se requiere una transacción activa."
            );
        }

        String resourceName = "TurnoShift:Sites:Org:" + organizationId;
        String sql = """
                IF @@TRANCOUNT = 0 BEGIN TRANSACTION;
                DECLARE @res INT;
                EXEC @res = sp_getapplock
                    @Resource = ?,
                    @LockMode = 'Exclusive',
                    @LockOwner = 'Transaction',
                    @LockTimeout = 10000;
                IF @res < 0
                BEGIN
                    RAISERROR('No se pudo adquirir el bloqueo de licencia de sedes (%d)', 16, 1, @res);
                END
                """;
        try {
            jdbcTemplate.update(sql, resourceName);
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public int getMaxActiveSites(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        String sql = "SELECT max_active_sites FROM organizations WHERE id = ?";
        try {
            Integer max = jdbcTemplate.queryForObject(sql, Integer.class, organizationId);
            return max != null ? max : 1;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public int countActiveSites(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        String sql = "SELECT COUNT(*) FROM sites WHERE organization_id = ? AND is_active = 1";
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId);
            return count != null ? count : 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public List<Site> listSitesByOrganizationId(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        String sql = """
                SELECT id, organization_id, code, name, is_active, is_primary, lock_version, created_at, updated_at
                FROM sites
                WHERE organization_id = ?
                ORDER BY is_primary DESC, name ASC
                """;
        try {
            return jdbcTemplate.query(sql, SITE_ROW_MAPPER, organizationId);
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public Optional<Site> findSiteById(UUID organizationId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        String sql = """
                SELECT id, organization_id, code, name, is_active, is_primary, lock_version, created_at, updated_at
                FROM sites
                WHERE organization_id = ? AND id = ?
                """;
        try {
            List<Site> results = jdbcTemplate.query(sql, SITE_ROW_MAPPER, organizationId, siteId);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public Site insertSite(Site site) {
        Objects.requireNonNull(site, "site no puede ser nulo");
        String sql = """
                INSERT INTO sites (
                    organization_id, id, code, name, is_active, is_primary, lock_version, created_at, updated_at
                )
                OUTPUT inserted.id,
                       inserted.organization_id,
                       inserted.code,
                       inserted.name,
                       inserted.is_active,
                       inserted.is_primary,
                       inserted.lock_version,
                       inserted.created_at,
                       inserted.updated_at
                VALUES (?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME())
                """;
        try {
            List<Site> results = jdbcTemplate.query(
                    sql,
                    SITE_ROW_MAPPER,
                    site.organizationId(),
                    site.id(),
                    site.code(),
                    site.name(),
                    site.isActive(),
                    site.isPrimary(),
                    site.lockVersion()
            );
            return results.get(0);
        } catch (DuplicateKeyException e) {
            throw new SiteCodeAlreadyExistsException(site.code());
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public Optional<Site> updateSiteName(UUID organizationId, UUID siteId, String name, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");

        String sql = """
                UPDATE sites
                SET name = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                OUTPUT inserted.id,
                       inserted.organization_id,
                       inserted.code,
                       inserted.name,
                       inserted.is_active,
                       inserted.is_primary,
                       inserted.lock_version,
                       inserted.created_at,
                       inserted.updated_at
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?
                """;
        try {
            List<Site> results = jdbcTemplate.query(sql, SITE_ROW_MAPPER, name, organizationId, siteId, expectedLockVersion);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public Optional<Site> updateSiteStatus(UUID organizationId, UUID siteId, boolean isActive, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        String sql = """
                UPDATE sites
                SET is_active = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                OUTPUT inserted.id,
                       inserted.organization_id,
                       inserted.code,
                       inserted.name,
                       inserted.is_active,
                       inserted.is_primary,
                       inserted.lock_version,
                       inserted.created_at,
                       inserted.updated_at
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?
                """;
        try {
            List<Site> results = jdbcTemplate.query(sql, SITE_ROW_MAPPER, isActive, organizationId, siteId, expectedLockVersion);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean existsSiteCode(UUID organizationId, String code) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        String sql = "SELECT COUNT(*) FROM sites WHERE organization_id = ? AND code = ?";
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, code);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean hasOpenDrafts(UUID organizationId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        String sql = """
                SELECT COUNT(*)
                FROM schedules s
                JOIN schedule_drafts d ON d.schedule_id = s.id AND d.organization_id = s.organization_id
                WHERE s.organization_id = ? AND s.site_id = ? AND d.status = 'BORRADOR'
                """;
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, siteId);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean hasActiveOrFuturePublishedAssignments(UUID organizationId, UUID siteId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");
        String sql = """
                SELECT COUNT(*)
                FROM schedules s
                JOIN publication_assignments pa ON pa.organization_id = s.organization_id
                                               AND pa.schedule_id = s.id
                                               AND pa.publication_id = s.current_publication_id
                JOIN assignment_revisions ar ON ar.organization_id = s.organization_id
                                            AND ar.schedule_id = s.id
                                            AND ar.id = pa.assignment_revision_id
                WHERE s.organization_id = ?
                  AND s.site_id = ?
                  AND s.current_publication_id IS NOT NULL
                  AND ar.ends_at > ?
                """;
        try {
            OffsetDateTime offsetNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, siteId, offsetNow);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public List<SupervisorUserSummary> listActiveSupervisors(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        String sql = """
                SELECT id, display_name, email
                FROM app_users
                WHERE organization_id = ?
                  AND is_active = 1
                  AND role_code = 'SUPERVISOR'
                ORDER BY display_name ASC, email ASC
                """;
        try {
            return jdbcTemplate.query(
                    sql,
                    (rs, rowNum) -> new SupervisorUserSummary(
                            UUID.fromString(rs.getString("id")),
                            rs.getString("display_name"),
                            rs.getString("email")
                    ),
                    organizationId
            );
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean isSupervisorUser(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        String sql = "SELECT role_code FROM app_users WHERE organization_id = ? AND id = ?";
        try {
            List<String> roles = jdbcTemplate.query(sql, (rs, rowNum) -> rs.getString("role_code"), organizationId, userId);
            return !roles.isEmpty() && "SUPERVISOR".equals(roles.get(0));
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public List<SupervisorSiteScopeItem> getSupervisorScopes(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        String sql = """
                SELECT s.id AS site_id, s.code AS site_code, s.name AS site_name, s.is_primary, s.is_active, sc.assigned_at
                FROM supervisor_site_scopes sc
                JOIN sites s ON s.id = sc.site_id AND s.organization_id = sc.organization_id
                WHERE sc.organization_id = ? AND sc.user_id = ?
                ORDER BY s.is_primary DESC, s.name ASC
                """;
        try {
            return jdbcTemplate.query(sql, (rs, rowNum) -> new SupervisorSiteScopeItem(
                    getUuid(rs, "site_id"),
                    rs.getString("site_code"),
                    rs.getString("site_name"),
                    rs.getBoolean("is_primary"),
                    rs.getBoolean("is_active"),
                    rs.getObject("assigned_at", OffsetDateTime.class).toInstant()
            ), organizationId, userId);
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public void setSupervisorScopes(UUID organizationId, UUID userId, Set<UUID> siteIds, UUID assignerUserId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(siteIds, "siteIds no puede ser nulo");

        String deleteSql = "DELETE FROM supervisor_site_scopes WHERE organization_id = ? AND user_id = ?";
        String insertSql = """
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_at, assigned_by_user_id)
                VALUES (?, ?, ?, SYSUTCDATETIME(), ?)
                """;
        try {
            jdbcTemplate.update(deleteSql, organizationId, userId);
            for (UUID siteId : siteIds) {
                jdbcTemplate.update(insertSql, organizationId, userId, siteId, assignerUserId);
            }
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public Optional<UUID> getEmployeeHomeSiteId(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        String sql = "SELECT site_id FROM employees WHERE organization_id = ? AND id = ?";
        try {
            List<UUID> list = jdbcTemplate.query(sql, (rs, rowNum) -> getUuid(rs, "site_id"), organizationId, employeeId);
            return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public List<EmployeeSiteAuthorizationItem> getEmployeeAuthorizations(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        String sql = """
                SELECT s.id AS site_id, s.code AS site_code, s.name AS site_name, s.is_primary, s.is_active,
                       CASE WHEN e.site_id = s.id THEN 1 ELSE 0 END AS is_home_site,
                       a.authorized_at
                FROM employee_site_authorizations a
                JOIN sites s ON s.id = a.site_id AND s.organization_id = a.organization_id
                JOIN employees e ON e.id = a.employee_id AND e.organization_id = a.organization_id
                WHERE a.organization_id = ? AND a.employee_id = ?
                ORDER BY is_home_site DESC, s.is_primary DESC, s.name ASC
                """;
        try {
            return jdbcTemplate.query(sql, (rs, rowNum) -> new EmployeeSiteAuthorizationItem(
                    getUuid(rs, "site_id"),
                    rs.getString("site_code"),
                    rs.getString("site_name"),
                    rs.getBoolean("is_primary"),
                    rs.getBoolean("is_active"),
                    rs.getBoolean("is_home_site"),
                    rs.getObject("authorized_at", OffsetDateTime.class).toInstant()
            ), organizationId, employeeId);
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public void setEmployeeAuthorizations(UUID organizationId, UUID employeeId, Set<UUID> siteIds, UUID authorizerUserId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(siteIds, "siteIds no puede ser nulo");

        String deleteSql = "DELETE FROM employee_site_authorizations WHERE organization_id = ? AND employee_id = ?";
        String insertSql = """
                INSERT INTO employee_site_authorizations (organization_id, employee_id, site_id, authorized_at, authorized_by_user_id)
                VALUES (?, ?, ?, SYSUTCDATETIME(), ?)
                """;
        try {
            jdbcTemplate.update(deleteSql, organizationId, employeeId);
            for (UUID siteId : siteIds) {
                jdbcTemplate.update(insertSql, organizationId, employeeId, siteId, authorizerUserId);
            }
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean employeeHasOpenDraftShifts(UUID organizationId, UUID employeeId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        String sql = """
                SELECT COUNT(*)
                FROM schedules s
                JOIN schedule_drafts d ON d.schedule_id = s.id AND d.organization_id = s.organization_id
                JOIN draft_assignments da ON da.draft_id = d.id AND da.organization_id = s.organization_id
                WHERE s.organization_id = ? AND s.site_id = ? AND d.status = 'BORRADOR' AND da.employee_id = ?
                """;
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, siteId, employeeId);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean employeeHasActiveOrFuturePublishedShifts(UUID organizationId, UUID employeeId, UUID siteId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");
        String sql = """
                SELECT COUNT(*)
                FROM schedules s
                JOIN publication_assignments pa ON pa.organization_id = s.organization_id
                                               AND pa.schedule_id = s.id
                                               AND pa.publication_id = s.current_publication_id
                JOIN assignment_revisions ar ON ar.organization_id = s.organization_id
                                            AND ar.schedule_id = s.id
                                            AND ar.id = pa.assignment_revision_id
                WHERE s.organization_id = ?
                  AND s.site_id = ?
                  AND s.current_publication_id IS NOT NULL
                  AND ar.employee_id = ?
                  AND ar.ends_at > ?
                """;
        try {
            OffsetDateTime offsetNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, siteId, employeeId, offsetNow);
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }

    @Override
    public boolean allSitesBelongToOrganization(UUID organizationId, Set<UUID> siteIds) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (siteIds == null || siteIds.isEmpty()) return true;

        String inSql = String.join(",", Collections.nCopies(siteIds.size(), "?"));
        String sql = "SELECT COUNT(*) FROM sites WHERE organization_id = ? AND id IN (" + inSql + ")";
        Object[] params = new Object[1 + siteIds.size()];
        params[0] = organizationId;
        int i = 1;
        for (UUID sId : siteIds) {
            params[i++] = sId;
        }
        try {
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, params);
            return count != null && count == siteIds.size();
        } catch (DataAccessException e) {
            throw new OrganizationConfigurationDataAccessException(e);
        }
    }
}
