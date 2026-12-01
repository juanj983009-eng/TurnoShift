package com.turnoshift.team.infrastructure;

import com.turnoshift.team.domain.Employee;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;

import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Pruebas unitarias de JdbcEmployeeRepository (Validación de batchInsert)")
class JdbcEmployeeRepositoryTest {

    private JdbcTemplate jdbcTemplate;
    private JdbcEmployeeRepository repository;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-01T10:00:00Z");

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        repository = new JdbcEmployeeRepository(jdbcTemplate);
    }

    private Employee createSampleEmployee(String code) {
        return Employee.create(orgId, code, "Colaborador " + code, posId, siteId, now);
    }

    @Test
    @DisplayName("batchInsert con lista vacía es no-op y no invoca jdbcTemplate")
    void batchInsert_emptyList_noOp() {
        repository.batchInsert(List.of());
        verify(jdbcTemplate, never()).batchUpdate(anyString(), anyList(), anyInt(), any());
    }

    @Test
    @DisplayName("batchInsert con resultado 1 por fila es exitoso")
    void batchInsert_allSuccessWithOne_ok() {
        List<Employee> list = List.of(createSampleEmployee("E1"), createSampleEmployee("E2"));
        int[][] mockResult = new int[][]{{1, 1}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatCode(() -> repository.batchInsert(list)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("batchInsert con resultado SUCCESS_NO_INFO (-2) es exitoso")
    void batchInsert_allSuccessWithSuccessNoInfo_ok() {
        List<Employee> list = List.of(createSampleEmployee("E1"), createSampleEmployee("E2"));
        int[][] mockResult = new int[][]{{Statement.SUCCESS_NO_INFO, Statement.SUCCESS_NO_INFO}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatCode(() -> repository.batchInsert(list)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("batchInsert con mezcla de 1 y SUCCESS_NO_INFO es exitoso")
    void batchInsert_mixedOneAndSuccessNoInfo_ok() {
        List<Employee> list = List.of(createSampleEmployee("E1"), createSampleEmployee("E2"));
        int[][] mockResult = new int[][]{{1, Statement.SUCCESS_NO_INFO}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatCode(() -> repository.batchInsert(list)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("batchInsert que reporta 0 filas afectadas lanza EmployeeDataAccessException")
    void batchInsert_withZeroUpdateCount_throwsEmployeeDataAccessException() {
        List<Employee> list = List.of(createSampleEmployee("E1"), createSampleEmployee("E2"));
        int[][] mockResult = new int[][]{{1, 0}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatThrownBy(() -> repository.batchInsert(list))
                .isInstanceOf(EmployeeDataAccessException.class)
                .hasMessageContaining("updateCount=0");
    }

    @Test
    @DisplayName("batchInsert que reporta EXECUTE_FAILED (-3) lanza EmployeeDataAccessException")
    void batchInsert_withExecuteFailed_throwsEmployeeDataAccessException() {
        List<Employee> list = List.of(createSampleEmployee("E1"));
        int[][] mockResult = new int[][]{{Statement.EXECUTE_FAILED}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatThrownBy(() -> repository.batchInsert(list))
                .isInstanceOf(EmployeeDataAccessException.class)
                .hasMessageContaining("updateCount=" + Statement.EXECUTE_FAILED);
    }

    @Test
    @DisplayName("batchInsert con conteo positivo inesperado (> 1) lanza EmployeeDataAccessException")
    void batchInsert_withCountGreaterThanOne_throwsEmployeeDataAccessException() {
        List<Employee> list = List.of(createSampleEmployee("E1"));
        int[][] mockResult = new int[][]{{2}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatThrownBy(() -> repository.batchInsert(list))
                .isInstanceOf(EmployeeDataAccessException.class)
                .hasMessageContaining("updateCount=2");
    }

    @Test
    @DisplayName("batchInsert con discrepancia de cantidad de resultados vs enviados lanza EmployeeDataAccessException")
    void batchInsert_withCountMismatch_throwsEmployeeDataAccessException() {
        List<Employee> list = List.of(createSampleEmployee("E1"), createSampleEmployee("E2"));
        // Se enviaron 2 pero solo retorna 1 resultado
        int[][] mockResult = new int[][]{{1}};

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(mockResult);

        assertThatThrownBy(() -> repository.batchInsert(list))
                .isInstanceOf(EmployeeDataAccessException.class)
                .hasMessageContaining("no coincide con el lote enviado");
    }

    @Test
    @DisplayName("batchInsert con resultado nulo lanza EmployeeDataAccessException")
    void batchInsert_withNullResult_throwsEmployeeDataAccessException() {
        List<Employee> list = List.of(createSampleEmployee("E1"));

        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(null);

        assertThatThrownBy(() -> repository.batchInsert(list))
                .isInstanceOf(EmployeeDataAccessException.class)
                .hasMessageContaining("Resultado nulo");
    }
}
