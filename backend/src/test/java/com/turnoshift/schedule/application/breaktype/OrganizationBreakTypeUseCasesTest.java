package com.turnoshift.schedule.application.breaktype;

import com.turnoshift.schedule.domain.breaktype.InvalidOrganizationBreakTypeDataException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeCodeAlreadyExistsException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeNotFoundException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeOptimisticLockException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: OrganizationBreakType Use Cases (Create, Update, ChangeStatus, Get)")
class OrganizationBreakTypeUseCasesTest {

    @Mock
    private OrganizationBreakTypeRepository repository;

    private CreateOrganizationBreakTypeUseCase createUseCase;
    private UpdateOrganizationBreakTypeUseCase updateUseCase;
    private ChangeOrganizationBreakTypeStatusUseCase changeStatusUseCase;
    private GetOrganizationBreakTypesUseCase getUseCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID typeId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        createUseCase = new CreateOrganizationBreakTypeUseCase(repository);
        updateUseCase = new UpdateOrganizationBreakTypeUseCase(repository);
        changeStatusUseCase = new ChangeOrganizationBreakTypeStatusUseCase(repository);
        getUseCase = new GetOrganizationBreakTypesUseCase(repository);
    }

    @Test
    @DisplayName("Create: éxito creando tipo de pausa con código normalizado a mayúsculas")
    void create_exito() {
        when(repository.create(any())).thenAnswer(inv -> inv.getArgument(0));

        OrganizationBreakType created = createUseCase.execute(
                orgId,
                "  almuerzo  ",
                "Almuerzo general",
                false,
                true
        );

        assertThat(created).isNotNull();
        assertThat(created.organizationId()).isEqualTo(orgId);
        assertThat(created.code()).isEqualTo("ALMUERZO");
        assertThat(created.name()).isEqualTo("Almuerzo general");
        assertThat(created.isComputable()).isFalse();
        assertThat(created.reducesCoverageDefault()).isTrue();
        assertThat(created.isActive()).isTrue();

        verify(repository).create(any(OrganizationBreakType.class));
    }

    @Test
    @DisplayName("Create: rechazo con código inválido")
    void create_codigoInvalido() {
        assertThatThrownBy(() -> createUseCase.execute(orgId, "A", "Almuerzo", false, true))
                .isInstanceOf(InvalidOrganizationBreakTypeDataException.class);

        assertThatThrownBy(() -> createUseCase.execute(orgId, "CODIGO CON ESPACIOS", "Almuerzo", false, true))
                .isInstanceOf(InvalidOrganizationBreakTypeDataException.class);
    }

    @Test
    @DisplayName("Create: rechazo con nombre demasiado corto o largo")
    void create_nombreInvalido() {
        assertThatThrownBy(() -> createUseCase.execute(orgId, "BREAK", "A", false, true))
                .isInstanceOf(InvalidOrganizationBreakTypeDataException.class);

        assertThatThrownBy(() -> createUseCase.execute(orgId, "BREAK", "A".repeat(101), false, true))
                .isInstanceOf(InvalidOrganizationBreakTypeDataException.class);
    }

    @Test
    @DisplayName("Update: éxito modificando nombre, computabilidad y reducción de cobertura")
    void update_exito() {
        OrganizationBreakType existing = new OrganizationBreakType(
                typeId,
                orgId,
                "DESCANSO",
                "Descanso corto",
                true,
                false,
                true,
                0L,
                Instant.now(),
                Instant.now()
        );
        when(repository.findById(orgId, typeId)).thenReturn(Optional.of(existing));
        when(repository.update(any(), eq(0L))).thenAnswer(inv -> inv.getArgument(0));

        OrganizationBreakType updated = updateUseCase.execute(
                orgId,
                typeId,
                "Descanso ampliado",
                false,
                true,
                0L
        );

        assertThat(updated).isNotNull();
        assertThat(updated.name()).isEqualTo("Descanso ampliado");
        assertThat(updated.isComputable()).isFalse();
        assertThat(updated.reducesCoverageDefault()).isTrue();
        verify(repository).update(any(), eq(0L));
    }

    @Test
    @DisplayName("Update: fallo si el tipo de pausa no existe")
    void update_noEncontrado() {
        when(repository.findById(orgId, typeId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> updateUseCase.execute(orgId, typeId, "Nuevo nombre", true, false, 0L))
                .isInstanceOf(OrganizationBreakTypeNotFoundException.class);
    }

    @Test
    @DisplayName("ChangeStatus: éxito activando/desactivando tipo de pausa")
    void changeStatus_exito() {
        OrganizationBreakType deactivated = new OrganizationBreakType(
                typeId,
                orgId,
                "DESCANSO",
                "Descanso corto",
                true,
                false,
                false,
                1L,
                Instant.now(),
                Instant.now()
        );
        when(repository.changeStatus(orgId, typeId, false, 0L)).thenReturn(deactivated);

        OrganizationBreakType result = changeStatusUseCase.execute(orgId, typeId, false, 0L);

        assertThat(result.isActive()).isFalse();
        assertThat(result.lockVersion()).isEqualTo(1L);
        verify(repository).changeStatus(orgId, typeId, false, 0L);
    }

    @Test
    @DisplayName("Get: consultar lista filtrada por active")
    void get_consultar() {
        OrganizationBreakType t1 = new OrganizationBreakType(
                UUID.randomUUID(), orgId, "T1", "Tipo 1", true, false, true, 0L, Instant.now(), Instant.now()
        );
        when(repository.findAll(orgId, Boolean.TRUE)).thenReturn(List.of(t1));

        List<OrganizationBreakType> list = getUseCase.execute(orgId, Boolean.TRUE);

        assertThat(list).hasSize(1);
        assertThat(list.get(0).code()).isEqualTo("T1");
        verify(repository).findAll(orgId, Boolean.TRUE);
    }
}
