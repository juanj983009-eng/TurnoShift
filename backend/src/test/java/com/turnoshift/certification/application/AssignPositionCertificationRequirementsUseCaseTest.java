package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationInactiveException;
import com.turnoshift.certification.domain.CertificationRepository;
import com.turnoshift.certification.domain.PositionCertificationRequirement;
import com.turnoshift.certification.domain.PositionCertificationRequirementRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionOptimisticLockException;
import com.turnoshift.team.domain.PositionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: AssignPositionCertificationRequirementsUseCase — Conservación de Requisitos Inactivos")
class AssignPositionCertificationRequirementsUseCaseTest {

    @Mock
    private PositionRepository positionRepository;

    @Mock
    private PositionCertificationRequirementRepository requirementRepository;

    @Mock
    private CertificationRepository certificationRepository;

    @Mock
    private PlanningOperationalLockPort planningOperationalLockPort;

    private final Instant now = Instant.parse("2026-11-10T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    private AssignPositionCertificationRequirementsUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        useCase = new AssignPositionCertificationRequirementsUseCase(
                positionRepository,
                requirementRepository,
                certificationRepository,
                planningOperationalLockPort,
                clock
        );
    }

    @Test
    @DisplayName("Permite conservar una certificación inactiva que ya pertenecía previamente a los requisitos del puesto")
    void allowsConservingExistingInactiveCertification() {
        Position position = new Position(positionId, orgId, "MED-URG", "Médico de Urgencias", true, 0L, now, now);
        when(positionRepository.findById(orgId, positionId)).thenReturn(Optional.of(position));

        UUID inactiveCertId = UUID.randomUUID();
        UUID activeCertId = UUID.randomUUID();

        Certification inactiveCert = new Certification(inactiveCertId, orgId, "RCP-B", "RCP Básica", "Desc", false, 0L, now, now);
        Certification activeCert = new Certification(activeCertId, orgId, "ACLS", "Soporte Cardiovascular", "Desc", true, 0L, now, now);

        when(certificationRepository.findByIds(eq(orgId), any())).thenReturn(List.of(inactiveCert, activeCert));

        // El puesto ya tenía asignada la certificación inactiva
        PositionCertificationRequirement existingReq = PositionCertificationRequirement.create(
                orgId, positionId, inactiveCertId, userId, now
        );
        when(requirementRepository.findByPositionId(orgId, positionId)).thenReturn(List.of(existingReq));

        Position updatedPosition = position.updateName(position.name(), now);
        when(positionRepository.update(any(Position.class), eq(0L))).thenReturn(Optional.of(updatedPosition));

        PositionCertificationRequirement newReq1 = PositionCertificationRequirement.create(orgId, positionId, inactiveCertId, userId, now);
        PositionCertificationRequirement newReq2 = PositionCertificationRequirement.create(orgId, positionId, activeCertId, userId, now);
        when(requirementRepository.findByPositionId(orgId, positionId)).thenReturn(List.of(newReq1, newReq2));

        PositionCertificationRequirementsView result = useCase.execute(
                orgId,
                positionId,
                Set.of(inactiveCertId, activeCertId),
                0L,
                userId
        );

        assertThat(result).isNotNull();
        assertThat(result.positionId()).isEqualTo(positionId);
        verify(planningOperationalLockPort).acquirePlanningLock(orgId);
        verify(requirementRepository).replaceRequirements(eq(orgId), eq(positionId), eq(Set.of(inactiveCertId, activeCertId)), eq(userId), eq(now));
    }

    @Test
    @DisplayName("Impide añadir una certificación inactiva como requisito nuevo a un puesto que no la tenía asignada")
    void rejectsNewInactiveCertificationAssignment() {
        Position position = new Position(positionId, orgId, "MED-URG", "Médico de Urgencias", true, 0L, now, now);
        when(positionRepository.findById(orgId, positionId)).thenReturn(Optional.of(position));

        UUID inactiveCertId = UUID.randomUUID();
        Certification inactiveCert = new Certification(inactiveCertId, orgId, "RCP-B", "RCP Básica", "Desc", false, 0L, now, now);

        when(certificationRepository.findByIds(eq(orgId), any())).thenReturn(List.of(inactiveCert));

        // El puesto NO tenía la certificación asignada
        when(requirementRepository.findByPositionId(orgId, positionId)).thenReturn(List.of());

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                positionId,
                Set.of(inactiveCertId),
                0L,
                userId
        ))
                .isInstanceOf(CertificationInactiveException.class)
                .hasMessageContaining("RCP-B");
    }

    @Test
    @DisplayName("Rechaza la mutación si el lockVersion esperado no coincide con la versión actual del puesto")
    void rejectsOnOptimisticLockVersionMismatch() {
        Position position = new Position(positionId, orgId, "MED-URG", "Médico de Urgencias", true, 2L, now, now);
        when(positionRepository.findById(orgId, positionId)).thenReturn(Optional.of(position));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                positionId,
                Set.of(),
                0L, // Desactualizado (esperado 2L)
                userId
        )).isInstanceOf(PositionOptimisticLockException.class);

        verify(planningOperationalLockPort).acquirePlanningLock(orgId);
    }
}
