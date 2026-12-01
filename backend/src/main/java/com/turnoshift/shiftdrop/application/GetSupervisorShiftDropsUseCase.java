package com.turnoshift.shiftdrop.application;

import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consultar las solicitudes de cesión para el supervisor o administrador.
 */
@Service
public class GetSupervisorShiftDropsUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;

    @Autowired
    public GetSupervisorShiftDropsUseCase(ShiftDropRequestRepository shiftDropRequestRepository) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<ShiftDropRequest> execute(
            UUID organizationId,
            String userRole,
            ShiftDropStatus statusFilter
    ) {
        return execute(organizationId, userRole, null, statusFilter);
    }

    @Transactional(readOnly = true)
    public List<ShiftDropRequest> execute(
            UUID organizationId,
            String userRole,
            java.util.Set<UUID> authorizedSiteIds,
            ShiftDropStatus statusFilter
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userRole, "userRole no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(userRole) && !"ADMINISTRADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden acceder a esta bandeja.");
        }

        List<ShiftDropRequest> all = shiftDropRequestRepository.findAllByOrganization(organizationId, statusFilter);
        if ("SUPERVISOR".equalsIgnoreCase(userRole)) {
            if (authorizedSiteIds == null || authorizedSiteIds.isEmpty()) {
                return List.of();
            }
            return all.stream()
                    .filter(d -> authorizedSiteIds.contains(d.siteId()))
                    .toList();
        }
        return all;
    }

    public record PagedShiftDropResult(
            List<ShiftDropRequest> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            java.util.Map<String, Long> counts
    ) {}

    @Transactional(readOnly = true)
    public PagedShiftDropResult executePaged(
            UUID organizationId,
            String userRole,
            java.util.Set<UUID> authorizedSiteIds,
            UUID siteIdFilter,
            ShiftDropStatus statusFilter,
            int page,
            int size
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userRole, "userRole no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(userRole) && !"ADMINISTRADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden acceder a esta bandeja.");
        }

        java.util.Set<UUID> effectiveSites = "SUPERVISOR".equalsIgnoreCase(userRole)
                ? (authorizedSiteIds == null ? java.util.Set.of() : authorizedSiteIds)
                : null;

        ShiftDropRequestRepository.PagedShiftDropRequests result = shiftDropRequestRepository.findPageByOrganization(
                organizationId, effectiveSites, siteIdFilter, statusFilter, page, size
        );

        java.util.Map<ShiftDropStatus, Long> rawCounts = result.statusCounts();
        long allCount = rawCounts.values().stream().mapToLong(Long::longValue).sum();
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
        counts.put("ALL", allCount);
        counts.put(ShiftDropStatus.DISPONIBLE_EN_BOLSA.name(), rawCounts.getOrDefault(ShiftDropStatus.DISPONIBLE_EN_BOLSA, 0L));
        counts.put(ShiftDropStatus.APROBADA.name(), rawCounts.getOrDefault(ShiftDropStatus.APROBADA, 0L));

        long totalItems = statusFilter == null ? allCount : rawCounts.getOrDefault(statusFilter, 0L);
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / size);

        return new PagedShiftDropResult(result.items(), page, size, totalItems, totalPages, counts);
    }
}
