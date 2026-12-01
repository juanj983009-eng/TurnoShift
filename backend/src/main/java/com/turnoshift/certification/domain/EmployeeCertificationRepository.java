package com.turnoshift.certification.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de repositorio para gestionar la persistencia y consulta de acreditaciones de colaboradores.
 */
public interface EmployeeCertificationRepository {

    Optional<EmployeeCertification> findById(UUID organizationId, UUID id);

    List<EmployeeCertification> findByEmployeeId(UUID organizationId, UUID employeeId);

    List<EmployeeCertification> findActiveByEmployeeId(UUID organizationId, UUID employeeId);

    List<EmployeeCertification> findActiveByEmployeeAndCertification(UUID organizationId, UUID employeeId, UUID certificationId);

    Map<UUID, List<EmployeeCertification>> findActiveByEmployeeIds(UUID organizationId, Set<UUID> employeeIds);

    Optional<com.turnoshift.certification.application.EmployeeCertificationView> findViewByIdEnriched(UUID organizationId, UUID employeeId, UUID id);

    List<com.turnoshift.certification.application.EmployeeCertificationView> findViewsByEmployeeId(UUID organizationId, UUID employeeId);

    void insert(EmployeeCertification employeeCertification);

    Optional<EmployeeCertification> update(EmployeeCertification employeeCertification, long expectedLockVersion);
}
