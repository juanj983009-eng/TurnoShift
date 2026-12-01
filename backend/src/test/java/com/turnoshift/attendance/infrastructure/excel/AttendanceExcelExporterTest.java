package com.turnoshift.attendance.infrastructure.excel;

import com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary;
import com.turnoshift.attendance.domain.AttendanceHoursGlobalSummary;
import com.turnoshift.attendance.domain.AttendanceHoursRecordDetail;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Unit: AttendanceExcelExporter - Generación de Excel de Asistencia y Mitigación de Formula Injection")
class AttendanceExcelExporterTest {

    private final AttendanceExcelExporter exporter = new AttendanceExcelExporter();

    @Test
    @DisplayName("Debe sanitizar cadenas contra inyección de fórmulas de hoja de cálculo")
    void shouldSanitizeFormulaInjection() {
        assertEquals("'-12345", AttendanceExcelExporter.sanitizeSpreadsheetValue("-12345"));
        assertEquals("'+447911123456", AttendanceExcelExporter.sanitizeSpreadsheetValue("+447911123456"));
        assertEquals("'=SUM(A1:A10)", AttendanceExcelExporter.sanitizeSpreadsheetValue("=SUM(A1:A10)"));
        assertEquals("'@evil.com", AttendanceExcelExporter.sanitizeSpreadsheetValue("@evil.com"));
        assertEquals("'   =1+1", AttendanceExcelExporter.sanitizeSpreadsheetValue("   =1+1"));
        assertEquals("EMP-001", AttendanceExcelExporter.sanitizeSpreadsheetValue("EMP-001"));
        assertEquals("Juan Pérez", AttendanceExcelExporter.sanitizeSpreadsheetValue("Juan Pérez"));
        assertEquals("", AttendanceExcelExporter.sanitizeSpreadsheetValue(""));
        assertEquals("", AttendanceExcelExporter.sanitizeSpreadsheetValue(null));
    }

    @Test
    @DisplayName("Debe formatear duraciones de manera legible sin pérdida de minutos")
    void shouldFormatDurationsCorrectly() {
        assertEquals("8h 15m", AttendanceExcelExporter.formatDuration(Duration.ofHours(8).plusMinutes(15)));
        assertEquals("8h", AttendanceExcelExporter.formatDuration(Duration.ofHours(8)));
        assertEquals("45m", AttendanceExcelExporter.formatDuration(Duration.ofMinutes(45)));
        assertEquals("0m", AttendanceExcelExporter.formatDuration(Duration.ZERO));
        assertEquals("0m", AttendanceExcelExporter.formatDuration(Duration.ofMinutes(-10)));
        assertEquals("0m", AttendanceExcelExporter.formatDuration(null));
    }

    @Test
    @DisplayName("Debe exportar correctamente jornadas nocturnas con cruce de medianoche (+1 día) y jornadas abiertas en curso")
    void shouldExportOvernightAndOpenShifts() throws IOException {
        UUID orgId = UUID.randomUUID();
        UUID emp1Id = UUID.randomUUID();
        UUID emp2Id = UUID.randomUUID();
        ZoneId zone = ZoneId.of("America/Bogota"); // UTC-5

        // Jornada 1: CERRADA y cruza medianoche en America/Bogota
        // Entrada: 2026-11-07 22:00 Bogota = 2026-11-08 03:00 UTC
        // Salida:  2026-11-08 06:15 Bogota = 2026-11-08 11:15 UTC (8h 15m de duración)
        Instant in1 = Instant.parse("2026-11-08T03:00:00Z");
        Instant out1 = Instant.parse("2026-11-08T11:15:00Z");
        AttendanceRecordWithEmployee record1 = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                emp1Id,
                "=EMP-99", // Requiere desinfección de fórmula
                "Carlos Gómez",
                in1,
                out1,
                AttendanceRecordStatus.CERRADA,
                in1,
                out1
        );

        // Jornada 2: ABIERTA (en curso), sin salida
        // Entrada: 2026-11-08 08:00 Bogota = 2026-11-08 13:00 UTC
        Instant in2 = Instant.parse("2026-11-08T13:00:00Z");
        AttendanceRecordWithEmployee record2 = new AttendanceRecordWithEmployee(
                UUID.randomUUID(),
                orgId,
                emp2Id,
                "EMP-002",
                "+Ana Martínez", // Requiere desinfección de fórmula
                in2,
                null,
                AttendanceRecordStatus.ABIERTA,
                in2,
                in2
        );

        byte[] bytes = exporter.exportAttendanceRecords(
                "Hospital Central",
                zone,
                "Período: 2026-11-07 a 2026-11-08 | Colaborador: Todos | Estado: Todos",
                List.of(record1, record2)
        );

        assertNotNull(bytes);
        assertTrue(bytes.length > 0);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Registros de Asistencia");
            assertNotNull(sheet);

            // Verificación metadatos
            Row titleRow = sheet.getRow(0);
            assertEquals("TurnoShift - Registros de Asistencia", titleRow.getCell(0).getStringCellValue());

            Row orgRow = sheet.getRow(1);
            assertEquals("Organización: Hospital Central", orgRow.getCell(0).getStringCellValue());

            Row tzRow = sheet.getRow(2);
            assertTrue(tzRow.getCell(0).getStringCellValue().contains("America/Bogota"));

            Row noticeRow = sheet.getRow(4);
            assertTrue(noticeRow.getCell(0).getStringCellValue().contains("No constituye liquidación de nómina"));

            // Verificación encabezados (Fila 6)
            Row headerRow = sheet.getRow(6);
            assertEquals("Código Colaborador", headerRow.getCell(0).getStringCellValue());
            assertEquals("Colaborador", headerRow.getCell(1).getStringCellValue());
            assertEquals("Fecha Entrada", headerRow.getCell(2).getStringCellValue());
            assertEquals("Hora Entrada", headerRow.getCell(3).getStringCellValue());
            assertEquals("Fecha Salida", headerRow.getCell(4).getStringCellValue());
            assertEquals("Hora Salida", headerRow.getCell(5).getStringCellValue());
            assertEquals("Cruce Medianoche", headerRow.getCell(6).getStringCellValue());
            assertEquals("Estado", headerRow.getCell(7).getStringCellValue());
            assertEquals("Duración Registrada", headerRow.getCell(8).getStringCellValue());
            assertEquals("Corregida", headerRow.getCell(9).getStringCellValue());

            // Fila 7: Record 1 (Cerrada, nocturna, cruza medianoche, fórmula desinfectada)
            Row row1 = sheet.getRow(7);
            assertEquals("'=EMP-99", row1.getCell(0).getStringCellValue()); // Sanitizado con comilla
            assertEquals("Carlos Gómez", row1.getCell(1).getStringCellValue());
            assertEquals("07/11/2026", row1.getCell(2).getStringCellValue());
            assertEquals("22:00", row1.getCell(3).getStringCellValue());
            assertEquals("08/11/2026", row1.getCell(4).getStringCellValue());
            assertEquals("06:15", row1.getCell(5).getStringCellValue());
            assertEquals("Sí (+1 día)", row1.getCell(6).getStringCellValue());
            assertEquals("CERRADA", row1.getCell(7).getStringCellValue());
            assertEquals("8h 15m", row1.getCell(8).getStringCellValue());
            assertEquals("No", row1.getCell(9).getStringCellValue());

            // Fila 8: Record 2 (Abierta, en curso, sin salida inventada, fórmula desinfectada)
            Row row2 = sheet.getRow(8);
            assertEquals("EMP-002", row2.getCell(0).getStringCellValue());
            assertEquals("'+Ana Martínez", row2.getCell(1).getStringCellValue()); // Sanitizado con comilla
            assertEquals("08/11/2026", row2.getCell(2).getStringCellValue());
            assertEquals("08:00", row2.getCell(3).getStringCellValue());
            assertEquals("—", row2.getCell(4).getStringCellValue());
            assertEquals("—", row2.getCell(5).getStringCellValue());
            assertEquals("—", row2.getCell(6).getStringCellValue());
            assertEquals("ABIERTA", row2.getCell(7).getStringCellValue());
            assertEquals("En curso", row2.getCell(8).getStringCellValue());
            assertEquals("No", row2.getCell(9).getStringCellValue());
        }
    }

    @Test
    @DisplayName("Debe generar archivo válido con aviso de sin registros cuando la lista está vacía")
    void shouldHandleEmptyRecordsList() throws IOException {
        byte[] bytes = exporter.exportAttendanceRecords(
                "TurnoShift",
                ZoneId.of("UTC"),
                "Sin registros",
                List.of()
        );

        assertNotNull(bytes);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheet("Registros de Asistencia");
            assertNotNull(sheet);

            Row emptyRow = sheet.getRow(7);
            assertNotNull(emptyRow);
            assertTrue(emptyRow.getCell(0).getStringCellValue().contains("No se encontraron registros de asistencia"));
        }
    }

    @Test
    @DisplayName("Debe generar reporte operativo de horas en Excel con hojas de Resumen y Detalle idénticas en totales")
    void shouldExportHoursReportWithSummaryAndDetails() throws IOException {
        UUID empId = UUID.randomUUID();
        ZoneId zone = ZoneId.of("America/Lima");
        LocalDate start = LocalDate.of(2026, 11, 2);
        LocalDate end = LocalDate.of(2026, 11, 8);
        Instant rangeStart = Instant.parse("2026-11-02T05:00:00Z");
        Instant rangeEnd = Instant.parse("2026-11-09T05:00:00Z");

        AttendanceHoursRecordDetail recDetail = new AttendanceHoursRecordDetail(
                UUID.randomUUID(),
                Instant.parse("2026-11-02T13:00:00Z"),
                Instant.parse("2026-11-02T21:00:00Z"),
                AttendanceRecordStatus.CERRADA,
                true,
                28800L,
                "8h",
                false
        );

        AttendanceHoursEmployeeSummary empSummary = new AttendanceHoursEmployeeSummary(
                empId,
                "=EMP-99", // Formula injection candidate
                "Carlos Gómez",
                1,
                0,
                1,
                28800L,
                "8h",
                List.of(recDetail)
        );

        AttendanceHoursGlobalSummary globalSummary = new AttendanceHoursGlobalSummary(
                1,
                1,
                0,
                1,
                28800L,
                "8h"
        );

        AttendanceHoursReport report = new AttendanceHoursReport(
                start,
                end,
                rangeStart,
                rangeEnd,
                "America/Lima",
                List.of(empSummary),
                globalSummary
        );

        byte[] bytes = exporter.exportHoursReport("Empresa Modelo", zone, report);
        assertNotNull(bytes);
        assertTrue(bytes.length > 0);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            // Hoja 1: Resumen de Horas
            Sheet summarySheet = wb.getSheet("Resumen de Horas");
            assertNotNull(summarySheet);
            assertTrue(summarySheet.getRow(1).getCell(0).getStringCellValue().contains("Empresa Modelo"));
            assertTrue(summarySheet.getRow(2).getCell(0).getStringCellValue().contains("America/Lima"));
            assertTrue(summarySheet.getRow(3).getCell(0).getStringCellValue().contains("02/11/2026 a 08/11/2026"));

            // Fila de colaborador
            Row empRow = summarySheet.getRow(7);
            assertNotNull(empRow);
            assertEquals("'=EMP-99", empRow.getCell(0).getStringCellValue()); // Sanitizado
            assertEquals("Carlos Gómez", empRow.getCell(1).getStringCellValue());
            assertEquals(1.0, empRow.getCell(2).getNumericCellValue()); // Cerradas
            assertEquals(0.0, empRow.getCell(3).getNumericCellValue()); // Abiertas
            assertEquals(1.0, empRow.getCell(4).getNumericCellValue()); // Corregidas
            assertEquals("8h", empRow.getCell(5).getStringCellValue()); // Tiempo Bruto
            assertEquals("0m", empRow.getCell(6).getStringCellValue()); // Pausas Computables
            assertEquals("0m", empRow.getCell(7).getStringCellValue()); // Pausas No Computables
            assertEquals("8h", empRow.getCell(8).getStringCellValue()); // Tiempo Neto

            // Fila de Totales
            Row totalsRow = summarySheet.getRow(8);
            assertNotNull(totalsRow);
            assertEquals("TOTAL", totalsRow.getCell(0).getStringCellValue());
            assertEquals(1.0, totalsRow.getCell(2).getNumericCellValue());
            assertEquals("8h", totalsRow.getCell(5).getStringCellValue()); // Bruto Total
            assertEquals("8h", totalsRow.getCell(8).getStringCellValue()); // Neto Total

            // Hoja 2: Detalle de Jornadas
            Sheet detailSheet = wb.getSheet("Detalle de Jornadas");
            assertNotNull(detailSheet);
            Row detailRow = detailSheet.getRow(1);
            assertNotNull(detailRow);
            assertEquals("'=EMP-99", detailRow.getCell(0).getStringCellValue());
            assertEquals("Carlos Gómez", detailRow.getCell(1).getStringCellValue());
            assertEquals("CERRADA", detailRow.getCell(6).getStringCellValue());
            assertEquals("No", detailRow.getCell(7).getStringCellValue()); // Cruce límite
            assertEquals("8h", detailRow.getCell(8).getStringCellValue()); // Tiempo Bruto
            assertEquals("0m", detailRow.getCell(9).getStringCellValue()); // Pausas Computables
            assertEquals("0m", detailRow.getCell(10).getStringCellValue()); // Pausas No Computables
            assertEquals("8h", detailRow.getCell(11).getStringCellValue()); // Tiempo Neto
            assertEquals("Sí", detailRow.getCell(12).getStringCellValue()); // Corregida
        }
    }
}
