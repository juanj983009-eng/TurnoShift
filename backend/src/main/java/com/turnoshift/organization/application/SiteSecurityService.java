package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.AccessibleSiteDto;
import com.turnoshift.organization.domain.SecondarySitePlanningLockedException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteResourceMismatchException;
import com.turnoshift.organization.domain.SupervisorSiteScopeItem;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio de seguridad y autorización compartida por sede (Multisede Entrega 1.3).
 * <p>
 * Reglas de autorización:
 * <ul>
 *   <li>ADMINISTRADOR: Acceso a todas las sedes activas de su organización.</li>
 *   <li>SUPERVISOR: Acceso exclusivo a las sedes asignadas en supervisor_site_scopes.</li>
 *   <li>Bloqueo Entrega 1.4: La planificación en sedes secundarias permanece bloqueada
 *       con HTTP 409 SECONDARY_SITE_PLANNING_LOCKED hasta habilitar la validación cross-site.</li>
 *   <li>Derivación persistida de sede en operaciones por ID para evitar falsificación de siteId.</li>
 * </ul>
 */
@Service
public class SiteSecurityService {

    private final SiteManagementRepository siteManagementRepository;
    private final JdbcTemplate jdbcTemplate;

    public SiteSecurityService(SiteManagementRepository siteManagementRepository, JdbcTemplate jdbcTemplate) {
        this.siteManagementRepository = Objects.requireNonNull(siteManagementRepository, "siteManagementRepository no puede ser nulo");
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    /**
     * Lista las sedes accesibles para el usuario autenticado según su rol y scopes asignados.
     */
    @Transactional(readOnly = true)
    public List<AccessibleSiteDto> listAccessibleSites(UUID organizationId, UUID userId, String role) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(role, "role no puede ser nulo");

        List<Site> allSites = siteManagementRepository.listSitesByOrganizationId(organizationId);
        List<Site> activeSites = allSites.stream().filter(Site::isActive).toList();

        if ("ADMINISTRADOR".equalsIgnoreCase(role)) {
            return activeSites.stream()
                    .sorted(Comparator.comparing(Site::isPrimary).reversed().thenComparing(Site::name))
                    .map(s -> new AccessibleSiteDto(s.id(), s.code(), s.name(), s.isActive(), s.isPrimary(), false))
                    .toList();
        } else if ("SUPERVISOR".equalsIgnoreCase(role)) {
            List<SupervisorSiteScopeItem> scopes = siteManagementRepository.getSupervisorScopes(organizationId, userId);
            Set<UUID> authorizedSiteIds = scopes.stream()
                    .map(SupervisorSiteScopeItem::siteId)
                    .collect(Collectors.toSet());

            return activeSites.stream()
                    .filter(s -> authorizedSiteIds.contains(s.id()))
                    .sorted(Comparator.comparing(Site::isPrimary).reversed().thenComparing(Site::name))
                    .map(s -> new AccessibleSiteDto(s.id(), s.code(), s.name(), s.isActive(), s.isPrimary(), false))
                    .toList();
        } else {
            return List.of();
        }
    }

    /**
     * Valida la existencia de la sede, su pertenencia a la organización, su estado activo
     * y los permisos de acceso del usuario (ADMINISTRADOR u autorización en supervisor_site_scopes).
     */
    @Transactional(readOnly = true)
    public Site authorizeSiteAccess(UUID organizationId, UUID siteId, UUID userId, String role) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(role, "role no puede ser nulo");

        Site site = siteManagementRepository.findSiteById(organizationId, siteId)
                .orElseThrow(() -> new SiteNotFoundException(siteId));

        if (!site.isActive()) {
            throw new SiteAccessDeniedException("La sede especificada se encuentra inactiva.");
        }

        if ("ADMINISTRADOR".equalsIgnoreCase(role)) {
            return site;
        }

        if ("SUPERVISOR".equalsIgnoreCase(role)) {
            List<SupervisorSiteScopeItem> scopes = siteManagementRepository.getSupervisorScopes(organizationId, userId);
            boolean authorized = scopes.stream().anyMatch(s -> s.siteId().equals(siteId));
            if (!authorized) {
                throw new SiteAccessDeniedException("El supervisor no tiene autorización para acceder a la sede " + site.name());
            }
            return site;
        }

        throw new SiteAccessDeniedException("Rol no autorizado para acceder a sedes operativas: " + role);
    }

    /**
     * Autoriza el acceso a la sede para operaciones de planificación (Multisede Entrega 1.4).
     * Una vez verificados los controles cross-site y de privacidad, todas las sedes autorizadas y activas
     * están plenamente habilitadas.
     */
    @Transactional(readOnly = true)
    public Site authorizeSitePlanningAccess(UUID organizationId, UUID siteId, UUID userId, String role) {
        return authorizeSiteAccess(organizationId, siteId, userId, role);
    }

    /**
     * Obtiene el conjunto de identificadores de sede autorizadas para un supervisor.
     */
    @Transactional(readOnly = true)
    public Set<UUID> getSupervisorAuthorizedSiteIds(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        List<SupervisorSiteScopeItem> scopes = siteManagementRepository.getSupervisorScopes(organizationId, userId);
        return scopes.stream().map(SupervisorSiteScopeItem::siteId).collect(Collectors.toSet());
    }

    /**
     * Verifica si un colaborador está autorizado para prestar servicios en una sede específica.
     */
    @Transactional(readOnly = true)
    public boolean isEmployeeAuthorizedForSite(UUID organizationId, UUID employeeId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        String sql = """
                SELECT COUNT(1)
                FROM (
                    SELECT site_id FROM employee_site_authorizations WHERE organization_id = ? AND employee_id = ? AND site_id = ?
                    UNION
                    SELECT site_id FROM employees WHERE organization_id = ? AND id = ? AND site_id = ?
                ) auth
                """;
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, employeeId, siteId, organizationId, employeeId, siteId);
        return count != null && count > 0;
    }

    /**
     * Valida que el siteId enviado en la petición coincida exactamente con la sede del recurso persistido.
     */
    public void validateResourceSiteMatch(UUID expectedSiteId, UUID resourceSiteId) {
        if (expectedSiteId != null && resourceSiteId != null && !expectedSiteId.equals(resourceSiteId)) {
            throw new SiteResourceMismatchException(
                    "El identificador de sede especificado (" + expectedSiteId + ") no coincide con la sede del recurso (" + resourceSiteId + ")."
            );
        }
    }

    /**
     * Deriva la sede de un borrador de planificación consultando la base de datos de forma segura.
     */
    @Transactional(readOnly = true)
    public UUID findSiteIdByDraftId(UUID organizationId, UUID draftId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");

        String sql = "SELECT s.site_id FROM schedule_drafts d JOIN schedules s ON s.id = d.schedule_id WHERE d.organization_id = ? AND d.id = ?";
        List<UUID> siteIds = jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("site_id")), organizationId, draftId);
        if (siteIds.isEmpty()) {
            throw new DraftNotFoundException("Borrador no encontrado: " + draftId);
        }
        return siteIds.get(0);
    }

    /**
     * Deriva la sede de un requisito de dotación persistido.
     */
    @Transactional(readOnly = true)
    public UUID findSiteIdByStaffingRequirementId(UUID organizationId, UUID requirementId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requirementId, "requirementId no puede ser nulo");

        String sql = "SELECT site_id FROM schedule_staffing_requirements WHERE organization_id = ? AND id = ?";
        List<UUID> siteIds = jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("site_id")), organizationId, requirementId);
        if (siteIds.isEmpty()) {
            throw new StaffingRequirementNotFoundException("Requisito de dotación no encontrado: " + requirementId);
        }
        return siteIds.get(0);
    }

    /**
     * Deriva la sede de una plantilla de planificación persistida.
     */
    @Transactional(readOnly = true)
    public UUID findSiteIdByTemplateId(UUID organizationId, UUID templateId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");

        String sql = "SELECT site_id FROM planning_templates WHERE organization_id = ? AND id = ?";
        List<UUID> siteIds = jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("site_id")), organizationId, templateId);
        if (siteIds.isEmpty()) {
            throw new TemplateNotFoundException("Plantilla no encontrada: " + templateId);
        }
        return siteIds.get(0);
    }

    /**
     * Deriva la sede de un turno publicado por su assignmentId.
     */
    @Transactional(readOnly = true)
    public UUID findSiteIdByPublishedAssignmentId(UUID organizationId, UUID assignmentId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        String sql = "SELECT s.site_id " +
                     "FROM published_shift_assignments psa " +
                     "JOIN schedule_publications sp ON sp.id = psa.publication_id " +
                     "JOIN schedules s ON s.id = sp.schedule_id " +
                     "WHERE psa.assignment_id = ? AND s.organization_id = ?";
        List<UUID> siteIds = jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("site_id")), assignmentId, organizationId);
        if (siteIds.isEmpty()) {
            return null;
        }
        return siteIds.get(0);
    }

    /**
     * Deriva la sede de una solicitud de swap persistida.
     */
    @Transactional(readOnly = true)
    public UUID findSiteIdBySwapId(UUID organizationId, UUID swapId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        String sql = "SELECT s.site_id " +
                     "FROM swap_requests sr " +
                     "JOIN schedule_publications sp ON sp.id = sr.source_publication_id " +
                     "JOIN schedules s ON s.id = sp.schedule_id " +
                     "WHERE sr.organization_id = ? AND sr.id = ?";
        List<UUID> siteIds = jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("site_id")), organizationId, swapId);
        if (siteIds.isEmpty()) {
            return null;
        }
        return siteIds.get(0);
    }

    /**
     * Verifica si un colaborador está dentro del alcance de supervisión de un supervisor
     * según su sede principal o sedes secundarias autorizadas.
     */
    @Transactional(readOnly = true)
    public boolean isEmployeeInSupervisorScope(UUID organizationId, UUID supervisorUserId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(supervisorUserId, "supervisorUserId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Set<UUID> supervisorSiteIds = getSupervisorAuthorizedSiteIds(organizationId, supervisorUserId);
        if (supervisorSiteIds.isEmpty()) {
            return false;
        }

        Optional<UUID> homeSiteOpt = siteManagementRepository.getEmployeeHomeSiteId(organizationId, employeeId);
        if (homeSiteOpt.isPresent() && supervisorSiteIds.contains(homeSiteOpt.get())) {
            return true;
        }

        var auths = siteManagementRepository.getEmployeeAuthorizations(organizationId, employeeId);
        return auths.stream().anyMatch(a -> supervisorSiteIds.contains(a.siteId()));
    }

    /**
     * Valida si un actor (administrador o supervisor) puede acceder a la información de un colaborador.
     */
    @Transactional(readOnly = true)
    public boolean canActorAccessEmployee(UUID organizationId, UUID actorUserId, String actorRole, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(actorRole, "actorRole no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        if ("ADMINISTRADOR".equalsIgnoreCase(actorRole)) {
            return siteManagementRepository.getEmployeeHomeSiteId(organizationId, employeeId).isPresent();
        }
        if ("SUPERVISOR".equalsIgnoreCase(actorRole)) {
            return isEmployeeInSupervisorScope(organizationId, actorUserId, employeeId);
        }
        return false;
    }
}

