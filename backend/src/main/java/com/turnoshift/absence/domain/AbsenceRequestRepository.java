package com.turnoshift.absence.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AbsenceRequestRepository {

    Optional<AbsenceRequest> findById(UUID organizationId, UUID id);

    List<AbsenceRequest> findByEmployee(UUID organizationId, UUID employeeId);

    List<AbsenceRequest> findByOrganization(UUID organizationId, AbsenceRequestStatus status, UUID employeeId);

    AbsenceRequest insert(AbsenceRequest request);

    AbsenceRequest update(AbsenceRequest request, long expectedLockVersion);
}
