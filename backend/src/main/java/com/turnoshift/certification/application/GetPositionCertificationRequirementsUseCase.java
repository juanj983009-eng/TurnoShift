package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.PositionCertificationRequirement;
import com.turnoshift.certification.domain.PositionCertificationRequirementRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionNotFoundException;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class GetPositionCertificationRequirementsUseCase {

    private final PositionRepository positionRepository;
    private final PositionCertificationRequirementRepository requirementRepository;
    private final CertificationRepository certificationRepository;

    public GetPositionCertificationRequirementsUseCase(
            PositionRepository positionRepository,
            PositionCertificationRequirementRepository requirementRepository,
            CertificationRepository certificationRepository
    ) {
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.requirementRepository = Objects.requireNonNull(requirementRepository, "requirementRepository no puede ser nulo");
        this.certificationRepository = Objects.requireNonNull(certificationRepository, "certificationRepository no puede ser nulo");
    }

    public PositionCertificationRequirementsView execute(UUID organizationId, UUID positionId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");

        Position position = positionRepository.findById(organizationId, positionId)
                .orElseThrow(() -> new PositionNotFoundException(positionId));

        List<PositionCertificationRequirement> requirements = requirementRepository.findByPositionId(organizationId, positionId);
        if (requirements.isEmpty()) {
            return new PositionCertificationRequirementsView(
                    position.id(),
                    position.code(),
                    position.name(),
                    position.lockVersion(),
                    List.of()
            );
        }

        Set<UUID> certIds = requirements.stream()
                .map(PositionCertificationRequirement::certificationId)
                .collect(Collectors.toSet());

        Map<UUID, Certification> certMap = certificationRepository.findByIds(organizationId, certIds).stream()
                .collect(Collectors.toMap(Certification::id, c -> c));

        List<PositionRequirementItemView> itemViews = requirements.stream()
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
                position.id(),
                position.code(),
                position.name(),
                position.lockVersion(),
                itemViews
        );
    }
}
