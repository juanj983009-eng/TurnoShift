package com.turnoshift.schedule.infrastructure.excel;

import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.team.domain.Employee;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas unitarias de WeeklyScheduleExcelExporter")
class WeeklyScheduleExcelExporterTest {

    private final WeeklyScheduleExcelExporter exporter = new WeeklyScheduleExcelExporter();

    private final ZoneId zoneBogota = ZoneId.of("America/Bogota");
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes 9 Noviembre 2026

    @Test
    @DisplayName("Exporta horario válido con cálculo estricto de horas (RN-054) sin pérdida de minutos e incluyendo turno nocturno en frontera de salida (+1)")
    void exportSchedule_withShiftsAndSundayNightBoundary_calculatesCorrectWeeklyHours() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        UUID posId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                pubId,
                orgId,
                schedId,
                1,
                null,
                UUID.randomUUID(),
                zoneBogota,
                PublicationOrigin.INICIAL,
                UUID.randomUUID(),
                Instant.parse("2026-11-08T15:00:00Z"),
                List.of()
        );

        Employee employee = new Employee(
                empId,
                orgId,
                "EMP-001",
                "Carlos Méndez Actual",
                posId,
                siteId,
                true,
                0L,
                Instant.now(),
                Instant.now()
        );

        // Turno 1: Lunes 9 de 08:00 a 16:30 local (8h 30m)
        Instant monStart = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 16, 30, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift1 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, posId, ShiftInterval.of(monStart, monEnd),
                "Carlos Méndez Snapshot", "Cajero Principal Snapshot"
        );

        // Turno 2: Miércoles 11 de 14:00 a 22:00 local (8h 00m)
        Instant wedStart = ZonedDateTime.of(2026, 11, 11, 14, 0, 0, 0, zoneBogota).toInstant();
        Instant wedEnd = ZonedDateTime.of(2026, 11, 11, 22, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift2 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, posId, ShiftInterval.of(wedStart, wedEnd),
                "Carlos Méndez Snapshot", "Cajero Principal Snapshot"
        );

        // Turno 3: Domingo 15 de 22:00 a Lunes 16 de 06:00 local (8h en total)
        // Por RN-054: solo de 22:00 a 24:00 (00:00 del lunes siguiente) pertenece a esta semana = 2h 00m!
        Instant sunStart = ZonedDateTime.of(2026, 11, 15, 22, 0, 0, 0, zoneBogota).toInstant();
        Instant sunEnd = ZonedDateTime.of(2026, 11, 16, 6, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift3 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, posId, ShiftInterval.of(sunStart, sunEnd),
                "Carlos Méndez Snapshot", "Cajero Principal Snapshot"
        );

        // Total esperado: 8h 30m + 8h 00m + 2h 00m = 18h 30m (sin redondeos decimales)
        byte[] bytes = exporter.exportSchedule(
                "Organización Demo S.A.",
                "Sede Norte",
                weekStart,
                publication,
                List.of(shift1, shift2, shift3),
                List.of(employee)
        );

        assertThat(bytes).isNotNull();
        assertThat(bytes.length).isGreaterThan(1000);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            assertThat(sheet).isNotNull();

            // Metadatos
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue())
                    .contains("TurnoShift — Planificación Semanal Publicada");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue())
                    .contains("Organización: Organización Demo S.A.")
                    .contains("Sede activa: Sede Norte");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue())
                    .contains("2026-11-09")
                    .contains("America/Bogota");
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue())
                    .contains("Publicación oficial: #1 (INICIAL)");
            assertThat(sheet.getRow(4).getCell(0).getStringCellValue())
                    .contains("No representa la asistencia real");
            assertThat(sheet.getRow(5).getCell(0).getStringCellValue())
                    .contains("horario publicado");

            // Cabecera de la tabla (fila 7)
            Row headerRow = sheet.getRow(7);
            assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("Código actual");
            assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("Colaborador");
            assertThat(headerRow.getCell(2).getStringCellValue()).isEqualTo("Puesto");
            assertThat(headerRow.getCell(10).getStringCellValue()).isEqualTo("Total Horas");

            // Fila de datos del colaborador (fila 8)
            Row dataRow = sheet.getRow(8);
            assertThat(dataRow).isNotNull();

            // Código actual del catálogo
            assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("EMP-001");
            // Snapshot histórico inmutable
            assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("Carlos Méndez Snapshot");
            assertThat(dataRow.getCell(2).getStringCellValue()).isEqualTo("Cajero Principal Snapshot");

            // Lunes (col 3)
            assertThat(dataRow.getCell(3).getStringCellValue()).isEqualTo("08:00 - 16:30");
            // Martes (col 4) - descanso
            assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("-");
            // Miércoles (col 5)
            assertThat(dataRow.getCell(5).getStringCellValue()).isEqualTo("14:00 - 22:00");
            // Domingo (col 9) - turno nocturno con indicador (+1)
            assertThat(dataRow.getCell(9).getStringCellValue()).isEqualTo("22:00 - 06:00 (+1)");

            // Total horas exacto (col 10): 18h 30m conforme a RN-054
            assertThat(dataRow.getCell(10).getStringCellValue()).isEqualTo("18h 30m");

            // Verificar que no existen fórmulas en ninguna celda del libro
            for (Row r : sheet) {
                for (Cell c : r) {
                    assertThat(c.getCellType())
                            .withFailMessage("Se encontró una celda de tipo fórmula en fila %d col %d", r.getRowNum(), c.getColumnIndex())
                            .isNotEqualTo(CellType.FORMULA);
                }
            }
        }
    }

    @Test
    @DisplayName("Publicación vacía (0 turnos) genera aviso exclusivo sin añadir filas de colaboradores del catálogo actual")
    void exportSchedule_emptyPublication_generatesValidFileWithNoticeOnly() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(),
                orgId,
                UUID.randomUUID(),
                2,
                UUID.randomUUID(),
                UUID.randomUUID(),
                zoneBogota,
                PublicationOrigin.REVISION,
                UUID.randomUUID(),
                Instant.parse("2026-11-09T10:00:00Z"),
                List.of()
        );

        Employee activeEmp = new Employee(
                empId,
                orgId,
                "EMP-002",
                "Laura Gómez",
                UUID.randomUUID(),
                UUID.randomUUID(),
                true,
                0L,
                Instant.now(),
                Instant.now()
        );

        byte[] bytes = exporter.exportSchedule(
                "Empresa Vacía",
                "Sede Única",
                weekStart,
                publication,
                List.of(), // Sin turnos publicados
                List.of(activeEmp) // Colaborador en catálogo
        );

        assertThat(bytes).isNotNull();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            assertThat(sheet).isNotNull();

            // Debe contener el aviso de publicación vacía
            boolean foundNotice = false;
            for (Row row : sheet) {
                Cell cell = row.getCell(0);
                if (cell != null && cell.getCellType() == CellType.STRING
                        && cell.getStringCellValue().contains("Esta publicación oficial no contiene turnos asignados")) {
                    foundNotice = true;
                    break;
                }
            }
            assertThat(foundNotice).isTrue();

            // Verificación fundamental: NINGÚN colaborador del catálogo debe ser añadido como fila
            boolean foundEmployeeRow = false;
            for (Row row : sheet) {
                Cell cell = row.getCell(1);
                if (cell != null && cell.getCellType() == CellType.STRING
                        && cell.getStringCellValue().equals("Laura Gómez")) {
                    foundEmployeeRow = true;
                    break;
                }
            }
            assertThat(foundEmployeeRow)
                    .withFailMessage("Una publicación vacía no debe presentar el catálogo actual como fotografía")
                    .isFalse();

            // Tampoco debe haber filas más allá del aviso de vacío
            assertThat(sheet.getLastRowNum()).isLessThan(10);
        }
    }

    @Test
    @DisplayName("Turno de frontera entrante (iniciado el domingo anterior) se atribuye al lunes, muestra etiqueta de origen y calcula minutos exactos (RN-054)")
    void exportSchedule_withIncomingFrontierShift_attributesToMondayAndCalculatesExactMinutes() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID prevPubId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        UUID posId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                pubId,
                orgId,
                schedId,
                2,
                prevPubId,
                UUID.randomUUID(),
                zoneBogota,
                PublicationOrigin.REVISION,
                UUID.randomUUID(),
                Instant.parse("2026-11-09T08:00:00Z"),
                List.of()
        );

        SchedulePublication previousPublication = new SchedulePublication(
                prevPubId,
                orgId,
                UUID.randomUUID(),
                1,
                null,
                UUID.randomUUID(),
                zoneBogota,
                PublicationOrigin.INICIAL,
                UUID.randomUUID(),
                Instant.parse("2026-11-02T12:00:00Z"),
                List.of()
        );

        Employee employee = new Employee(
                empId,
                orgId,
                "EMP-003",
                "Elena Nieto Actual",
                posId,
                siteId,
                true,
                0L,
                Instant.now(),
                Instant.now()
        );

        // Turno entrante: Domingo 8 de 22:00 a Lunes 9 de 06:00 local (8 horas en total)
        // Pertenece a la publicación anterior, pero 6h (de 00:00 a 06:00 del lunes 9) transcurren en esta semana (RN-054).
        Instant sunStart = ZonedDateTime.of(2026, 11, 8, 22, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 6, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord incomingShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), weekStart.minusDays(7),
                empId, posId, ShiftInterval.of(sunStart, monEnd),
                "Elena Nieto Snapshot", "Enfermera Snapshot"
        );

        // Turno regular en esta semana: Martes 10 de 08:00 a 16:15 local (8h 15m)
        Instant tueStart = ZonedDateTime.of(2026, 11, 10, 8, 0, 0, 0, zoneBogota).toInstant();
        Instant tueEnd = ZonedDateTime.of(2026, 11, 10, 16, 15, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord regularShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, posId, ShiftInterval.of(tueStart, tueEnd),
                "Elena Nieto Snapshot", "Enfermera Snapshot"
        );

        // Total esperado: 6h 00m (turno entrante) + 8h 15m (turno regular) = 14h 15m (sin pérdida de minutos!)
        byte[] bytes = exporter.exportSchedule(
                "Clínica Salud",
                "Sede Central",
                weekStart,
                publication,
                List.of(regularShift),
                List.of(incomingShift),
                previousPublication,
                List.of(employee)
        );

        assertThat(bytes).isNotNull();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            assertThat(sheet).isNotNull();

            // Metadatos indican la publicación oficial y la publicación de la semana anterior para frontera
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue())
                    .contains("Publicación oficial: #2 (REVISION)")
                    .contains("Turnos frontera: Publicación semana anterior #1 (INICIAL)");

            // Fila de la colaboradora
            Row dataRow = sheet.getRow(8);
            assertThat(dataRow).isNotNull();
            assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("EMP-003");
            assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("Elena Nieto Snapshot");
            assertThat(dataRow.getCell(2).getStringCellValue()).isEqualTo("Enfermera Snapshot");

            // Lunes (col 3): debe mostrar el turno entrante con indicador explícito de procedencia
            assertThat(dataRow.getCell(3).getStringCellValue()).isEqualTo("[Sem. anterior] 22:00 - 06:00");

            // Martes (col 4): turno regular
            assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("08:00 - 16:15");

            // Total horas (col 10): 14h 15m exacto
            assertThat(dataRow.getCell(10).getStringCellValue()).isEqualTo("14h 15m");
        }
    }

    @Test
    @DisplayName("Colaboradores del catálogo que no tienen turnos publicados no son incluidos en el reporte")
    void exportSchedule_collaboratorWithoutShifts_isExcludedFromExport() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID empWithShift = UUID.randomUUID();
        UUID empWithoutShift = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(), orgId, schedId, 1, null, UUID.randomUUID(),
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(),
                Instant.now(), List.of()
        );

        Employee emp1 = new Employee(empWithShift, orgId, "E1", "Trabajador Activo", UUID.randomUUID(), siteId, true, 0L, Instant.now(), Instant.now());
        Employee emp2 = new Employee(empWithoutShift, orgId, "E2", "Sin Turnos Asignados", UUID.randomUUID(), siteId, true, 0L, Instant.now(), Instant.now());

        Instant monStart = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empWithShift, UUID.randomUUID(), ShiftInterval.of(monStart, monEnd),
                "Trabajador Activo Snapshot", "Operario Snapshot"
        );

        byte[] bytes = exporter.exportSchedule(
                "Org Test", "Sede", weekStart, publication,
                List.of(shift), List.of(emp1, emp2)
        );

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            // Fila 8: emp1
            Row r8 = sheet.getRow(8);
            assertThat(r8.getCell(1).getStringCellValue()).isEqualTo("Trabajador Activo Snapshot");

            // Fila 9 no debe existir (emp2 no debe estar)
            Row r9 = sheet.getRow(9);
            assertThat(r9).isNull();
        }
    }

    @Test
    @DisplayName("Punto 1: Publicación actual vacía pero con turnos entrantes muestra aviso de no tener asignaciones propias y tabla con turnos entrantes")
    void exportSchedule_emptyPublicationWithIncomingShift_showsNoticeAndRendersIncomingShifts() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(), orgId, schedId, 1, null, UUID.randomUUID(),
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(),
                Instant.now(), List.of()
        );

        Instant sunStart = ZonedDateTime.of(2026, 11, 8, 22, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 6, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord incomingShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), weekStart.minusDays(7),
                empId, UUID.randomUUID(), ShiftInterval.of(sunStart, monEnd),
                "Colaborador Frontera", "Puesto Frontera"
        );

        byte[] bytes = exporter.exportSchedule(
                "Org Test", "Sede", weekStart, publication,
                List.of(), // Publicación actual vacía (0 turnos propios)
                List.of(incomingShift),
                null,
                List.of()
        );

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");

            // Fila 7: Aviso claro de que la publicación no contiene asignaciones propias
            assertThat(sheet.getRow(7).getCell(0).getStringCellValue())
                    .contains("Esta publicación no tiene turnos propios")
                    .contains("continúan desde la semana anterior");

            // Cabecera de tabla en fila 9 (tras la fila separadora 8)
            Row tableHeader = sheet.getRow(9);
            assertThat(tableHeader.getCell(1).getStringCellValue()).isEqualTo("Colaborador");

            // Fila 10: Colaborador del turno entrante presente con snapshots de la semana previa
            Row dataRow = sheet.getRow(10);
            assertThat(dataRow).isNotNull();
            assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("Colaborador Frontera");
            assertThat(dataRow.getCell(2).getStringCellValue()).isEqualTo("Puesto Frontera");

            // Lunes (col 3): [Sem. anterior] 22:00 - 06:00
            assertThat(dataRow.getCell(3).getStringCellValue()).isEqualTo("[Sem. anterior] 22:00 - 06:00");

            // Martes..Domingo: "-"
            assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("-");

            // Total horas (col 10): 6h 00m exactas aportadas a la nueva semana (RN-054)
            assertThat(dataRow.getCell(10).getStringCellValue()).isEqualTo("6h 00m");
        }
    }

    @Test
    @DisplayName("Punto 1: En publicación con turnos, incluye a colaborador con solo turno entrante con 6h y excluye catálogo sin turnos")
    void exportSchedule_publicationWithShifts_includesCollaboratorWithOnlyIncomingShiftAndExcludesCatalogueWithoutShifts() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID empPublished = UUID.randomUUID();
        UUID empIncomingOnly = UUID.randomUUID();
        UUID empCatalogueOnly = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(), orgId, schedId, 1, null, UUID.randomUUID(),
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(),
                Instant.now(), List.of()
        );

        Employee emp1 = new Employee(empPublished, orgId, "E1", "Colaborador Publicado", UUID.randomUUID(), siteId, true, 0L, Instant.now(), Instant.now());
        Employee emp2 = new Employee(empIncomingOnly, orgId, "E2", "Colaborador Solo Entrante", UUID.randomUUID(), siteId, true, 0L, Instant.now(), Instant.now());
        Employee emp3 = new Employee(empCatalogueOnly, orgId, "E3", "Catálogo Sin Turnos", UUID.randomUUID(), siteId, true, 0L, Instant.now(), Instant.now());

        // empPublished tiene turno regular en esta semana (martes 8h)
        Instant tueStart = ZonedDateTime.of(2026, 11, 10, 8, 0, 0, 0, zoneBogota).toInstant();
        Instant tueEnd = ZonedDateTime.of(2026, 11, 10, 16, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord publishedShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empPublished, UUID.randomUUID(), ShiftInterval.of(tueStart, tueEnd),
                "Colaborador Publicado Snapshot", "Puesto A"
        );

        // empIncomingOnly NO tiene turnos en esta semana, pero llega de domingo 22:00 a lunes 06:00 de la semana anterior
        Instant sunStart = ZonedDateTime.of(2026, 11, 8, 22, 0, 0, 0, zoneBogota).toInstant();
        Instant sunEnd = ZonedDateTime.of(2026, 11, 9, 6, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord incomingShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), weekStart.minusDays(7),
                empIncomingOnly, UUID.randomUUID(), ShiftInterval.of(sunStart, sunEnd),
                "Colaborador Solo Entrante Snapshot", "Puesto B"
        );

        byte[] bytes = exporter.exportSchedule(
                "Org Test", "Sede", weekStart, publication,
                List.of(publishedShift),
                List.of(incomingShift),
                null,
                List.of(emp1, emp2, emp3)
        );

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");

            // Cabecera en fila 7
            assertThat(sheet.getRow(7).getCell(1).getStringCellValue()).isEqualTo("Colaborador");

            // Fila 8 y Fila 9 contienen a ambos colaboradores (ordenados alfabéticamente)
            Row r8 = sheet.getRow(8);
            Row r9 = sheet.getRow(9);
            assertThat(r8).isNotNull();
            assertThat(r9).isNotNull();

            // Verificar que empIncomingOnly está incluido con su snapshot de la publicación previa y 6h 00m
            List<String> names = List.of(r8.getCell(1).getStringCellValue(), r9.getCell(1).getStringCellValue());
            assertThat(names).containsExactlyInAnyOrder("Colaborador Publicado Snapshot", "Colaborador Solo Entrante Snapshot");

            Row incomingRow = r8.getCell(1).getStringCellValue().contains("Solo Entrante") ? r8 : r9;
            assertThat(incomingRow.getCell(0).getStringCellValue()).isEqualTo("E2"); // Código del catálogo
            assertThat(incomingRow.getCell(1).getStringCellValue()).isEqualTo("Colaborador Solo Entrante Snapshot");
            assertThat(incomingRow.getCell(2).getStringCellValue()).isEqualTo("Puesto B");
            assertThat(incomingRow.getCell(3).getStringCellValue()).isEqualTo("[Sem. anterior] 22:00 - 06:00");
            assertThat(incomingRow.getCell(4).getStringCellValue()).isEqualTo("-");
            assertThat(incomingRow.getCell(10).getStringCellValue()).isEqualTo("6h 00m"); // Aporta 6h a la nueva semana

            // Fila 10 NO debe existir (empCatalogueOnly excluido)
            assertThat(sheet.getRow(10)).isNull();
        }
    }

    @Test
    @DisplayName("Punto 2: No escribe 'Sin puesto asignado'; muestra guión y etiqueta datos del catálogo actual")
    void exportSchedule_preservesSnapshotsAndLabelsCatalogueData() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(), orgId, schedId, 1, null, UUID.randomUUID(),
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(),
                Instant.now(), List.of()
        );

        Employee catalogueEmp = new Employee(
                empId, orgId, "CAT-999", "Nombre Catálogo", UUID.randomUUID(), UUID.randomUUID(),
                true, 0L, Instant.now(), Instant.now()
        );

        // Turno con snapshot de puesto en blanco y snapshot de nombre en blanco
        Instant monStart = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, UUID.randomUUID(), ShiftInterval.of(monStart, monEnd),
                "", ""
        );

        byte[] bytes = exporter.exportSchedule(
                "Org Test", "Sede", weekStart, publication,
                List.of(shift),
                List.of(catalogueEmp)
        );

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            Row r8 = sheet.getRow(8);

            // Código del catálogo
            assertThat(r8.getCell(0).getStringCellValue()).isEqualTo("CAT-999");

            // Nombre: como el snapshot estaba vacío, proviene del catálogo y está claramente etiquetado
            assertThat(r8.getCell(1).getStringCellValue()).isEqualTo("Nombre Catálogo (catálogo actual)");

            // Puesto: como el snapshot estaba vacío, muestra "-" y NUNCA "Sin puesto asignado"
            assertThat(r8.getCell(2).getStringCellValue()).isEqualTo("-");
            assertThat(r8.getCell(2).getStringCellValue()).doesNotContain("Sin puesto asignado");
        }
    }

    @Test
    @DisplayName("Punto 4: Frontera de salida domingo calcula exactamente hasta medianoche y etiqueta (+1)")
    void exportSchedule_exitFrontierSundayNight_computesExactHoursUntilMidnight() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();

        SchedulePublication publication = new SchedulePublication(
                UUID.randomUUID(), orgId, schedId, 1, null, UUID.randomUUID(),
                zoneBogota, PublicationOrigin.INICIAL, UUID.randomUUID(),
                Instant.now(), List.of()
        );

        // Turno domingo 15 de 20:00 a lunes 16 04:00 (8h en total; 4h antes de medianoche)
        Instant sunStart = ZonedDateTime.of(2026, 11, 15, 20, 0, 0, 0, zoneBogota).toInstant();
        Instant monEnd = ZonedDateTime.of(2026, 11, 16, 4, 0, 0, 0, zoneBogota).toInstant();
        PublishedShiftRecord shift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart,
                empId, UUID.randomUUID(), ShiftInterval.of(sunStart, monEnd),
                "Operador Nocturno", "Puesto Noche"
        );

        byte[] bytes = exporter.exportSchedule(
                "Org Test", "Sede", weekStart, publication,
                List.of(shift),
                List.of()
        );

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Horario Semanal");
            Row r8 = sheet.getRow(8);

            // Domingo (col 9) muestra turno con (+1)
            assertThat(r8.getCell(9).getStringCellValue()).isEqualTo("20:00 - 04:00 (+1)");

            // Total horas (col 10) es estrictamente 4h 00m (las horas hasta medianoche)
            assertThat(r8.getCell(10).getStringCellValue()).isEqualTo("4h 00m");
        }
    }
}
