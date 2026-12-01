package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationInactiveException;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.PositionCertificationRequirement;
import com.turnoshift.certification.domain.PositionCertificationRequirementRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionNotFoundException;
import com.turnoshift.team.domain.PositionOptimisticLockException;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso para asignar o reemplazar el conjunto completo de requisitos de certificación
 * de un puesto de trabajo.
 *
 * <p><b>Coordinación de Candados:</b> Adquiere en primer lugar el candado operativo exclusivo
 * de organización ({@link PlanningOperationalLockPort#acquirePlanningLock(UUID)}) para serializar
 * la mutación de requisitos frente a la publicación de cuadrantes.
 *
 * <p><b>Detección de Concurrencia Optimista:</b> Exige y valida el {@code expectedPositionLockVersion}
 * contra la entidad {@link Position}. Al modificar los requisitos, se actualiza atómicamente la
 * versión del puesto para invalidar cualquier edición concurrente sobre el mismo recurso.
 *
 * <p><b>Regla de Negocio:</b> Solo se pueden exigir certificaciones activas en el catálogo. Si se
 * intenta asignar una certificación inactiva, se rechaza la operación con {@link CertificationInactiveException}.
 *
 * <p><b>Dependencia Pendiente Identificada:</b> La evaluación del impacto en compromisos publicados a futuro
 * (reporte de cumplimiento o compliance impact) se integrará formalmente en la Entrega 2.4 cuando se
 * conecte el motor de validación con las publicaciones oficiales. En esta Entrega 2.2 no se infiere ni
 * inventa evaluación de compromisos.
 */
@Service
public class AssignPositionCertificationRequirementsUseCase {

    private final PositionRepository positionRepository;
    private final PositionCertificationRequirementRepository requirementRepository;
    private final CertificationRepository certificationRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    public AssignPositionCertificationRequirementsUseCase(
            PositionRepository positionRepository,
            PositionCertificationRequirementRepository requirementRepository,
            CertificationRepository certificationRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.requirementRepository = Objects.requireNonNull(requirementRepository, "requirementRepository no puede ser nulo");
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public PositionCertificationRequirementsView execute(
            UUID organizationId,
            UUID positionId,
            Set<UUID> requestedCertificationIds,
            long expectedPositionLockVersion,
            UUID userId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        // 1. Adquirir candado operativo de organización
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        // 2. Verificar existencia del puesto y concurrencia optimista
        Position position = positionRepository.findById(organizationId, positionId)
                .orElseThrow(() -> new PositionNotFoundException(positionId));

        if (position.lockVersion() != expectedPositionLockVersion) {
            throw new PositionOptimisticLockException(positionId, expectedPositionLockVersion);
        }

        Set<UUID> normalizedCertIds = requestedCertificationIds != null ? requestedCertificationIds : Set.of();
        Instant now = clock.instant();

        // 3. Validar certificaciones solicitadas
        if (!normalizedCertIds.isEmpty()) {
            List<Certification> foundCerts = certificationRepository.findByIds(organizationId, normalizedCertIds);
            Map<UUID, Certification> certMap = foundCerts.stream()
                    .collect(Collectors.toMap(Certification::id, c -> c));

            // Requisitos existentes para permitir la conservación de certificaciones inactivas ya asignadas
            List<PositionCertificationRequirement> currentReqs = requirementRepository.findByPositionId(organizationId, positionId);
            Set<UUID> currentCertIds = currentReqs.stream()
                    .map(PositionCertificationRequirement::certificationId)
                    .collect(Collectors.toSet());

            for (UUID certId : normalizedCertIds) {
                Certification cert = certMap.get(certId);
                if (cert == null) {
                    throw new CertificationNotFoundException(certId);
                }
                // Si la certificación está inactiva y no pertenecía previamente al puesto, se impide añadirla como nuevo requisito
                if (!cert.isActive() && !currentCertIds.contains(certId)) {
                    throw new CertificationInactiveException(cert.id(), cert.code());
                }
            }
        }

        // 4. Reemplazar requisitos en persistencia
        requirementRepository.replaceRequirements(organizationId, positionId, normalizedCertIds, userId, now);

        // 5. Mutar versión del puesto para garantizar detección de concurrencia
        Position touchedPosition = position.updateName(position.name(), now);
        Position savedPosition = positionRepository.update(touchedPosition, expectedPositionLockVersion)
                .orElseThrow(() -> new PositionOptimisticLockException(positionId, expectedPositionLockVersion));

        // 6. Construir vista de retorno
        List<PositionCertificationRequirement> updatedReqs = requirementRepository.findByPositionId(organizationId, positionId);
        Map<UUID, Certification> certMap = normalizedCertIds.isEmpty() ? Map.of() :
                certificationRepository.findByIds(organizationId, normalizedCertIds).stream()
                        .collect(Collectors.toMap(Certification::id, c -> c));

        List<PositionRequirementItemView> itemViews = updatedReqs.stream()
                .map(req -> {
                    Certification cert = certMap.get(req.certificationId());
                    String code = cert != null ? cert.code() : "UNKNOWN";
                    String name = cert != null ? cert.name() : "Desconocida";
                    boolean active = cert != null && cert.isActive();
                    return new PositionRequirementItemView(
                            req.certificationId(),
                            code,
                            name,
                            active,
                            req.createdAt()
                    );
                })
                .toList();

        return new PositionCertificationRequirementsView(
                savedPosition.id(),
                savedPosition.code(),
                savedPosition.name(),
                savedPosition.lockVersion(),
                itemViews
        );
    }
}
