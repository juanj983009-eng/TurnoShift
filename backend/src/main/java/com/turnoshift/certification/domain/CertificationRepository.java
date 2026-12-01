package com.turnoshift.certification.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de repositorio para la gestión y consulta de certificaciones del catálogo corporativo.
 */
public interface CertificationRepository {

    Optional<Certification> findById(UUID organizationId, UUID certificationId);

    Optional<Certification> findByCode(UUID organizationId, String code);

    List<Certification> findAll(UUID organizationId, Boolean activeFilter);

    List<Certification> findByIds(UUID organizationId, Set<UUID> certificationIds);

    void insert(Certification certification);

    Optional<Certification> update(Certification certification, long expectedLockVersion);
}
