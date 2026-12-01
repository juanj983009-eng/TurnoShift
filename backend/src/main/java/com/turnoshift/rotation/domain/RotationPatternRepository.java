package com.turnoshift.rotation.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para el catálogo de patrones de rotación (rotation_patterns).
 */
public interface RotationPatternRepository {

    RotationPattern save(RotationPattern pattern);

    Optional<RotationPattern> findById(UUID organizationId, UUID id);

    /**
     * Consulta los patrones de rotación accesibles para una sede.
     * Si siteId no es nulo, retorna los patrones corporativos (site_id IS NULL)
     * y los específicos de la sede (site_id = ?).
     * Si siteId es nulo, retorna todos los patrones de la organización.
     */
    List<RotationPattern> findByOrganization(UUID organizationId, UUID siteId, boolean activeOnly);

    default List<RotationPattern> findByOrganization(UUID organizationId, UUID siteId) {
        return findByOrganization(organizationId, siteId, false);
    }

    void update(RotationPattern pattern);

    void delete(UUID organizationId, UUID id);
}
