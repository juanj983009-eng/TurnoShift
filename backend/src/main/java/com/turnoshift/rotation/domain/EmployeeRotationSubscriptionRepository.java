package com.turnoshift.rotation.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para las suscripciones de rotación de colaboradores (employee_rotation_subscriptions).
 */
public interface EmployeeRotationSubscriptionRepository {

    EmployeeRotationSubscription save(EmployeeRotationSubscription subscription);

    Optional<EmployeeRotationSubscription> findById(UUID organizationId, UUID id);

    List<EmployeeRotationSubscription> findBySite(UUID organizationId, UUID siteId, boolean activeOnly);

    default List<EmployeeRotationSubscription> findBySite(UUID organizationId, UUID siteId) {
        return findBySite(organizationId, siteId, false);
    }

    /**
     * Consulta las suscripciones activas de una sede cuya vigencia se superpone con el rango de fechas especificado.
     */
    List<EmployeeRotationSubscription> findActiveBySiteAndDateRange(
            UUID organizationId,
            UUID siteId,
            LocalDate startDate,
            LocalDate endDate
    );

    /**
     * Consulta todas las suscripciones activas de un colaborador en la organización.
     */
    List<EmployeeRotationSubscription> findActiveByEmployee(UUID organizationId, UUID employeeId);

    void delete(UUID organizationId, UUID id);
}
