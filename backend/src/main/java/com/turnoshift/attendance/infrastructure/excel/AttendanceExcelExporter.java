package com.turnoshift.attendance.infrastructure.excel;

import com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary;
import com.turnoshift.attendance.domain.AttendanceHoursRecordDetail;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Generador de archivos de hoja de cálculo Excel (.xlsx) para la exportación
 * oficial de registros de asistencia de TurnoShift.
 *
 * <p>Invariantes y reglas de diseño:
 * <ul>
 *   <li>Exporta estrictamente los registros reales de asistencia de la organización autenticada.</li>
 *   <li>Proyecta fechas y horas en la zona horaria oficial de la organización.</li>
 *   <li>Identifica en el encabezado la zona horaria empleada.</li>
 *   <li>Identifica jornadas que cruzan medianoche comparando fechas locales en la zona de la organización.</li>
 *   <li>Distingue jornadas abiertas sin inventar fecha ni hora de salida ni duración.</li>
 *   <li>Representa asistencia registrada, nunca cálculo de nómina, pagos, recargos, tardanzas ni ausencias.</li>
 *   <li>Mitiga riesgos de inyección de fórmulas (Formula Injection) desinfectando cadenas de entrada del usuario.</li>
 * </ul>
 */
@Component
public class AttendanceExcelExporter {

    private static final Locale LOCALE_ES = Locale.forLanguageTag("es-ES");
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy", LOCALE_ES);
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm", LOCALE_ES);

    private static final String[] HEADERS = {
            "Código Colaborador",
            "Colaborador",
            "Fecha Entrada",
            "Hora Entrada",
            "Fecha Salida",
            "Hora Salida",
            "Cruce Medianoche",
            "Estado",
            "Duración Registrada",
            "Corregida"
    };

    /**
     * Genera los bytes de un libro Excel (.xlsx) con los registros de asistencia.
     *
     * @param organizationDisplayName Nombre visible de la organización.
     * @param zoneId                  Zona horaria oficial de la organización.
     * @param filterSummary           Resumen legible de los filtros aplicados (período, colaborador, estado).
     * @param records                 Lista de registros reales de asistencia a exportar.
     * @return Arreglo de bytes del archivo .xlsx generado.
     */
    public byte[] exportAttendanceRecords(
            String organizationDisplayName,
            ZoneId zoneId,
            String filterSummary,
            List<AttendanceRecordWithEmployee> records
    ) {
        Objects.requireNonNull(zoneId, "zoneId no puede ser nulo");
        Objects.requireNonNull(records, "records no puede ser nulo");

        String orgName = (organizationDisplayName != null && !organizationDisplayName.isBlank())
                ? organizationDisplayName
                : "TurnoShift";

        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Registros de Asistencia");
            sheet.setDisplayGridlines(true);

            // Paleta de estilos TurnoShift
            DefaultIndexedColorMap colorMap = new DefaultIndexedColorMap();
            XSSFColor primaryIndigo = new XSSFColor(new byte[]{(byte) 0x5D, (byte) 0x5F, (byte) 0xEF}, colorMap); // #5D5FEF
            XSSFColor lightLilac = new XSSFColor(new byte[]{(byte) 0xED, (byte) 0xED, (byte) 0xFC}, colorMap);    // #EDEDFC

            // Fuentes
            Font titleFont = workbook.createFont();
            titleFont.setFontName("Segoe UI");
            titleFont.setFontHeightInPoints((short) 14);
            titleFont.setBold(true);

            Font subHeaderFont = workbook.createFont();
            subHeaderFont.setFontName("Segoe UI");
            subHeaderFont.setFontHeightInPoints((short) 10);
            subHeaderFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.GREY_50_PERCENT.getIndex());

            Font noticeFont = workbook.createFont();
            noticeFont.setFontName("Segoe UI");
            noticeFont.setFontHeightInPoints((short) 9);
            noticeFont.setItalic(true);
            noticeFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.GREY_50_PERCENT.getIndex());

            Font tableHeaderFont = workbook.createFont();
            tableHeaderFont.setFontName("Segoe UI");
            tableHeaderFont.setFontHeightInPoints((short) 10);
            tableHeaderFont.setBold(true);
            tableHeaderFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.WHITE.getIndex());

            Font dataFont = workbook.createFont();
            dataFont.setFontName("Segoe UI");
            dataFont.setFontHeightInPoints((short) 9);

            Font emptyNoticeFont = workbook.createFont();
            emptyNoticeFont.setFontName("Segoe UI");
            emptyNoticeFont.setFontHeightInPoints((short) 10);
            emptyNoticeFont.setItalic(true);

            // Estilos
            CellStyle titleStyle = workbook.createCellStyle();
            titleStyle.setFont(titleFont);

            CellStyle metaStyle = workbook.createCellStyle();
            metaStyle.setFont(subHeaderFont);

            CellStyle noticeStyle = workbook.createCellStyle();
            noticeStyle.setFont(noticeFont);

            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(tableHeaderFont);
            ((XSSFCellStyle) headerStyle).setFillForegroundColor(primaryIndigo);
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            headerStyle.setWrapText(true);
            applyBorders(headerStyle, BorderStyle.THIN);

            CellStyle dataStyleLeft = workbook.createCellStyle();
            dataStyleLeft.setFont(dataFont);
            dataStyleLeft.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleLeft, BorderStyle.THIN);

            CellStyle dataStyleCenter = workbook.createCellStyle();
            dataStyleCenter.setFont(dataFont);
            dataStyleCenter.setAlignment(HorizontalAlignment.CENTER);
            dataStyleCenter.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleCenter, BorderStyle.THIN);

            CellStyle emptyNoticeStyle = workbook.createCellStyle();
            emptyNoticeStyle.setFont(emptyNoticeFont);
            ((XSSFCellStyle) emptyNoticeStyle).setFillForegroundColor(lightLilac);
            emptyNoticeStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            emptyNoticeStyle.setAlignment(HorizontalAlignment.CENTER);
            emptyNoticeStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(emptyNoticeStyle, BorderStyle.THIN);

            // 1. Bloque de Metadatos
            int rowIdx = 0;

            Row titleRow = sheet.createRow(rowIdx++);
            titleRow.setHeightInPoints(24f);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue("TurnoShift - Registros de Asistencia");
            titleCell.setCellStyle(titleStyle);

            Row orgRow = sheet.createRow(rowIdx++);
            Cell orgCell = orgRow.createCell(0);
            orgCell.setCellValue("Organización: " + sanitizeSpreadsheetValue(orgName));
            orgCell.setCellStyle(metaStyle);

            Row tzRow = sheet.createRow(rowIdx++);
            Cell tzCell = tzRow.createCell(0);
            tzCell.setCellValue("Zona horaria oficial: " + zoneId.getId() + " (Todas las fechas y horas se proyectan en esta zona)");
            tzCell.setCellStyle(metaStyle);

            Row filterRow = sheet.createRow(rowIdx++);
            Cell filterCell = filterRow.createCell(0);
            filterCell.setCellValue("Filtros aplicados: " + (filterSummary != null && !filterSummary.isBlank() ? filterSummary : "Todos los registros"));
            filterCell.setCellStyle(metaStyle);

            Row noticeRow = sheet.createRow(rowIdx++);
            Cell noticeCell = noticeRow.createCell(0);
            noticeCell.setCellValue("Aviso: Archivo informativo de consulta de registros reales de asistencia. No constituye liquidación de nómina ni cálculo de pagos, recargos, tardanzas ni ausencias.");
            noticeCell.setCellStyle(noticeStyle);

            // Fila en blanco
            rowIdx++;

            // 2. Encabezados de Tabla
            Row headerRow = sheet.createRow(rowIdx++);
            headerRow.setHeightInPoints(24f);
            for (int col = 0; col < HEADERS.length; col++) {
                Cell c = headerRow.createCell(col);
                c.setCellValue(HEADERS[col]);
                c.setCellStyle(headerStyle);
            }

            // 3. Filas de Datos
            if (records.isEmpty()) {
                Row emptyRow = sheet.createRow(rowIdx++);
                emptyRow.setHeightInPoints(26f);
                for (int col = 0; col < HEADERS.length; col++) {
                    Cell c = emptyRow.createCell(col);
                    c.setCellStyle(emptyNoticeStyle);
                    if (col == 0) {
                        c.setCellValue("No se encontraron registros de asistencia para los filtros seleccionados.");
                    }
                }
                sheet.addMergedRegion(new CellRangeAddress(rowIdx - 1, rowIdx - 1, 0, HEADERS.length - 1));
            } else {
                for (AttendanceRecordWithEmployee r : records) {
                    Row dataRow = sheet.createRow(rowIdx++);
                    dataRow.setHeightInPoints(20f);

                    ZonedDateTime inZdt = r.clockInAt().atZone(zoneId);
                    boolean isOpen = r.clockOutAt() == null || r.status() == AttendanceRecordStatus.ABIERTA;

                    // Col 0: Código Colaborador
                    Cell c0 = dataRow.createCell(0);
                    c0.setCellValue(sanitizeSpreadsheetValue(r.employeeCode()));
                    c0.setCellStyle(dataStyleLeft);

                    // Col 1: Colaborador
                    Cell c1 = dataRow.createCell(1);
                    c1.setCellValue(sanitizeSpreadsheetValue(r.employeeDisplayName()));
                    c1.setCellStyle(dataStyleLeft);

                    // Col 2: Fecha Entrada
                    Cell c2 = dataRow.createCell(2);
                    c2.setCellValue(inZdt.format(DATE_FORMATTER));
                    c2.setCellStyle(dataStyleCenter);

                    // Col 3: Hora Entrada
                    Cell c3 = dataRow.createCell(3);
                    c3.setCellValue(inZdt.format(TIME_FORMATTER));
                    c3.setCellStyle(dataStyleCenter);

                    if (isOpen) {
                        // Col 4: Fecha Salida
                        Cell c4 = dataRow.createCell(4);
                        c4.setCellValue("—");
                        c4.setCellStyle(dataStyleCenter);

                        // Col 5: Hora Salida
                        Cell c5 = dataRow.createCell(5);
                        c5.setCellValue("—");
                        c5.setCellStyle(dataStyleCenter);

                        // Col 6: Cruce Medianoche
                        Cell c6 = dataRow.createCell(6);
                        c6.setCellValue("—");
                        c6.setCellStyle(dataStyleCenter);

                        // Col 7: Estado
                        Cell c7 = dataRow.createCell(7);
                        c7.setCellValue("ABIERTA");
                        c7.setCellStyle(dataStyleCenter);

                        // Col 8: Duración Registrada
                        Cell c8 = dataRow.createCell(8);
                        c8.setCellValue("En curso");
                        c8.setCellStyle(dataStyleCenter);
                    } else {
                        ZonedDateTime outZdt = r.clockOutAt().atZone(zoneId);
                        boolean isOvernight = !inZdt.toLocalDate().isEqual(outZdt.toLocalDate());
                        Duration duration = Duration.between(r.clockInAt(), r.clockOutAt());

                        // Col 4: Fecha Salida
                        Cell c4 = dataRow.createCell(4);
                        c4.setCellValue(outZdt.format(DATE_FORMATTER));
                        c4.setCellStyle(dataStyleCenter);

                        // Col 5: Hora Salida
                        Cell c5 = dataRow.createCell(5);
                        c5.setCellValue(outZdt.format(TIME_FORMATTER));
                        c5.setCellStyle(dataStyleCenter);

                        // Col 6: Cruce Medianoche
                        Cell c6 = dataRow.createCell(6);
                        c6.setCellValue(isOvernight ? "Sí (+1 día)" : "No");
                        c6.setCellStyle(dataStyleCenter);

                        // Col 7: Estado
                        Cell c7 = dataRow.createCell(7);
                        c7.setCellValue(r.status().name());
                        c7.setCellStyle(dataStyleCenter);

                        // Col 8: Duración Registrada
                        Cell c8 = dataRow.createCell(8);
                        c8.setCellValue(formatDuration(duration));
                        c8.setCellStyle(dataStyleCenter);
                    }

                    // Col 9: Corregida
                    Cell c9 = dataRow.createCell(9);
                    c9.setCellValue(r.isCorrected() ? "Sí" : "No");
                    c9.setCellStyle(dataStyleCenter);
                }
            }

            // 4. Ancho de columnas
            sheet.setColumnWidth(0, 18 * 256); // Código Colaborador
            sheet.setColumnWidth(1, 32 * 256); // Colaborador
            sheet.setColumnWidth(2, 16 * 256); // Fecha Entrada
            sheet.setColumnWidth(3, 14 * 256); // Hora Entrada
            sheet.setColumnWidth(4, 16 * 256); // Fecha Salida
            sheet.setColumnWidth(5, 14 * 256); // Hora Salida
            sheet.setColumnWidth(6, 18 * 256); // Cruce Medianoche
            sheet.setColumnWidth(7, 14 * 256); // Estado
            sheet.setColumnWidth(8, 18 * 256); // Duración Registrada
            sheet.setColumnWidth(9, 14 * 256); // Corregida

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            workbook.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("Error generando archivo Excel de registros de asistencia", e);
        }
    }

    /**
     * Desinfecta valores alfanuméricos contra ataques de Formula Injection en hojas de cálculo.
     * Si el texto inicia con '=', '+', '-', '@', tabulaciones o retornos, se antepone una comilla simple (').
     */
    public static String sanitizeSpreadsheetValue(String value) {
        if (value == null) {
            return "";
        }
        String stripped = value.stripLeading();
        if (!stripped.isEmpty()) {
            char first = stripped.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                return "'" + value;
            }
        }
        return value;
    }

    /**
     * Formatea una duración en un texto legible "Xh Ym", "Xh" o "Ym".
     */
    public static String formatDuration(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            return "0m";
        }
        long totalMinutes = duration.toMinutes();
        long hours = totalMinutes / 60;
        long minutes = totalMinutes % 60;
        if (hours == 0) {
            return minutes + "m";
        }
        if (minutes == 0) {
            return hours + "h";
        }
        return hours + "h " + minutes + "m";
    }

    /**
     * Genera un libro Excel (.xlsx) con el reporte operativo de horas de asistencia por colaborador.
     */
    public byte[] exportHoursReport(
            String organizationDisplayName,
            ZoneId zoneId,
            AttendanceHoursReport report
    ) {
        Objects.requireNonNull(zoneId, "zoneId no puede ser nulo");
        Objects.requireNonNull(report, "report no puede ser nulo");

        String orgName = (organizationDisplayName != null && !organizationDisplayName.isBlank())
                ? organizationDisplayName
                : "TurnoShift";

        try (Workbook workbook = new XSSFWorkbook()) {
            DefaultIndexedColorMap colorMap = new DefaultIndexedColorMap();
            XSSFColor primaryIndigo = new XSSFColor(new byte[]{(byte) 0x5D, (byte) 0x5F, (byte) 0xEF}, colorMap); // #5D5FEF
            XSSFColor lightLilac = new XSSFColor(new byte[]{(byte) 0xED, (byte) 0xED, (byte) 0xFC}, colorMap);    // #EDEDFC
            XSSFColor totalsGray = new XSSFColor(new byte[]{(byte) 0xF1, (byte) 0xF5, (byte) 0xF9}, colorMap);    // #F1F5F9

            // Fuentes
            Font titleFont = workbook.createFont();
            titleFont.setFontName("Segoe UI");
            titleFont.setFontHeightInPoints((short) 14);
            titleFont.setBold(true);

            Font subHeaderFont = workbook.createFont();
            subHeaderFont.setFontName("Segoe UI");
            subHeaderFont.setFontHeightInPoints((short) 10);
            subHeaderFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.GREY_50_PERCENT.getIndex());

            Font noticeFont = workbook.createFont();
            noticeFont.setFontName("Segoe UI");
            noticeFont.setFontHeightInPoints((short) 9);
            noticeFont.setItalic(true);
            noticeFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.GREY_50_PERCENT.getIndex());

            Font tableHeaderFont = workbook.createFont();
            tableHeaderFont.setFontName("Segoe UI");
            tableHeaderFont.setFontHeightInPoints((short) 10);
            tableHeaderFont.setBold(true);
            tableHeaderFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.WHITE.getIndex());

            Font dataFont = workbook.createFont();
            dataFont.setFontName("Segoe UI");
            dataFont.setFontHeightInPoints((short) 10);

            Font totalsFont = workbook.createFont();
            totalsFont.setFontName("Segoe UI");
            totalsFont.setFontHeightInPoints((short) 10);
            totalsFont.setBold(true);

            // Estilos
            CellStyle titleStyle = workbook.createCellStyle();
            titleStyle.setFont(titleFont);

            CellStyle metaStyle = workbook.createCellStyle();
            metaStyle.setFont(subHeaderFont);

            CellStyle noticeStyle = workbook.createCellStyle();
            noticeStyle.setFont(noticeFont);

            XSSFCellStyle headerStyle = (XSSFCellStyle) workbook.createCellStyle();
            headerStyle.setFillForegroundColor(primaryIndigo);
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setFont(tableHeaderFont);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(headerStyle, BorderStyle.THIN);

            CellStyle dataStyleLeft = workbook.createCellStyle();
            dataStyleLeft.setFont(dataFont);
            dataStyleLeft.setAlignment(HorizontalAlignment.LEFT);
            dataStyleLeft.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleLeft, BorderStyle.THIN);

            CellStyle dataStyleCenter = workbook.createCellStyle();
            dataStyleCenter.setFont(dataFont);
            dataStyleCenter.setAlignment(HorizontalAlignment.CENTER);
            dataStyleCenter.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleCenter, BorderStyle.THIN);

            XSSFCellStyle totalsStyleLeft = (XSSFCellStyle) workbook.createCellStyle();
            totalsStyleLeft.setFont(totalsFont);
            totalsStyleLeft.setFillForegroundColor(totalsGray);
            totalsStyleLeft.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            totalsStyleLeft.setAlignment(HorizontalAlignment.LEFT);
            totalsStyleLeft.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(totalsStyleLeft, BorderStyle.THIN);

            XSSFCellStyle totalsStyleCenter = (XSSFCellStyle) workbook.createCellStyle();
            totalsStyleCenter.setFont(totalsFont);
            totalsStyleCenter.setFillForegroundColor(totalsGray);
            totalsStyleCenter.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            totalsStyleCenter.setAlignment(HorizontalAlignment.CENTER);
            totalsStyleCenter.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(totalsStyleCenter, BorderStyle.THIN);

            // ═════════════════════════════════════════════════════════════════════
            // HOJA 1: RESUMEN DE HORAS POR COLABORADOR
            // ═════════════════════════════════════════════════════════════════════
            Sheet sheetSummary = workbook.createSheet("Resumen de Horas");
            sheetSummary.setDisplayGridlines(true);

            Row r0 = sheetSummary.createRow(0);
            Cell titleCell = r0.createCell(0);
            titleCell.setCellValue("Reporte Operativo de Horas de Asistencia");
            titleCell.setCellStyle(titleStyle);

            Row r1 = sheetSummary.createRow(1);
            Cell orgCell = r1.createCell(0);
            orgCell.setCellValue("Organización: " + sanitizeSpreadsheetValue(orgName));
            orgCell.setCellStyle(metaStyle);

            Row r2 = sheetSummary.createRow(2);
            Cell zoneCell = r2.createCell(0);
            zoneCell.setCellValue("Zona Horaria Oficial: " + zoneId.getId());
            zoneCell.setCellStyle(metaStyle);

            Row r3 = sheetSummary.createRow(3);
            Cell periodCell = r3.createCell(0);
            periodCell.setCellValue("Período: " + report.startDate().format(DATE_FORMATTER) + " a " + report.endDate().format(DATE_FORMATTER));
            periodCell.setCellStyle(metaStyle);

            Row r4 = sheetSummary.createRow(4);
            Cell noticeCell = r4.createCell(0);
            noticeCell.setCellValue("Nota: Tiempo registrado según entrada y salida efectivas. No constituye liquidación de nómina ni cálculo de conceptos remunerativos.");
            noticeCell.setCellStyle(noticeStyle);

            String[] summaryHeaders = {
                    "Código Colaborador",
                    "Colaborador",
                    "Jornadas Cerradas",
                    "Jornadas Abiertas",
                    "Jornadas Corregidas",
                    "Tiempo Bruto",
                    "Pausas Computables",
                    "Pausas No Computables",
                    "Tiempo Neto"
            };

            Row headerRow = sheetSummary.createRow(6);
            headerRow.setHeightInPoints(24);
            for (int i = 0; i < summaryHeaders.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(summaryHeaders[i]);
                cell.setCellStyle(headerStyle);
            }

            int currentRow = 7;
            if (report.items().isEmpty()) {
                Row emptyRow = sheetSummary.createRow(currentRow++);
                Cell emptyCell = emptyRow.createCell(0);
                emptyCell.setCellValue("No se encontraron registros de asistencia para los filtros seleccionados.");
                emptyCell.setCellStyle(dataStyleLeft);
                sheetSummary.addMergedRegion(new CellRangeAddress(currentRow - 1, currentRow - 1, 0, summaryHeaders.length - 1));
            } else {
                for (AttendanceHoursEmployeeSummary emp : report.items()) {
                    Row dataRow = sheetSummary.createRow(currentRow++);
                    dataRow.setHeightInPoints(18);

                    Cell c0 = dataRow.createCell(0);
                    c0.setCellValue(sanitizeSpreadsheetValue(emp.employeeCode()));
                    c0.setCellStyle(dataStyleCenter);

                    Cell c1 = dataRow.createCell(1);
                    c1.setCellValue(sanitizeSpreadsheetValue(emp.employeeDisplayName()));
                    c1.setCellStyle(dataStyleLeft);

                    Cell c2 = dataRow.createCell(2);
                    c2.setCellValue(emp.closedRecordsCount());
                    c2.setCellStyle(dataStyleCenter);

                    Cell c3 = dataRow.createCell(3);
                    c3.setCellValue(emp.openRecordsCount());
                    c3.setCellStyle(dataStyleCenter);

                    Cell c4 = dataRow.createCell(4);
                    c4.setCellValue(emp.correctedRecordsCount());
                    c4.setCellStyle(dataStyleCenter);

                    Cell c5 = dataRow.createCell(5);
                    c5.setCellValue(emp.grossDurationFormatted());
                    c5.setCellStyle(dataStyleCenter);

                    Cell c6 = dataRow.createCell(6);
                    c6.setCellValue(emp.computableBreakFormatted());
                    c6.setCellStyle(dataStyleCenter);

                    Cell c7 = dataRow.createCell(7);
                    c7.setCellValue(emp.nonComputableBreakFormatted());
                    c7.setCellStyle(dataStyleCenter);

                    Cell c8 = dataRow.createCell(8);
                    c8.setCellValue(emp.totalDurationFormatted());
                    c8.setCellStyle(dataStyleCenter);
                }

                // Fila de Totales
                Row totalsRow = sheetSummary.createRow(currentRow++);
                totalsRow.setHeightInPoints(20);

                Cell tc0 = totalsRow.createCell(0);
                tc0.setCellValue("TOTAL");
                tc0.setCellStyle(totalsStyleCenter);

                Cell tc1 = totalsRow.createCell(1);
                tc1.setCellValue(report.summary().totalEmployees() + " colaboradores");
                tc1.setCellStyle(totalsStyleLeft);

                Cell tc2 = totalsRow.createCell(2);
                tc2.setCellValue(report.summary().totalClosedRecords());
                tc2.setCellStyle(totalsStyleCenter);

                Cell tc3 = totalsRow.createCell(3);
                tc3.setCellValue(report.summary().totalOpenRecords());
                tc3.setCellStyle(totalsStyleCenter);

                Cell tc4 = totalsRow.createCell(4);
                tc4.setCellValue(report.summary().totalCorrectedRecords());
                tc4.setCellStyle(totalsStyleCenter);

                Cell tc5 = totalsRow.createCell(5);
                tc5.setCellValue(report.summary().totalGrossDurationFormatted());
                tc5.setCellStyle(totalsStyleCenter);

                Cell tc6 = totalsRow.createCell(6);
                tc6.setCellValue(report.summary().totalComputableBreakFormatted());
                tc6.setCellStyle(totalsStyleCenter);

                Cell tc7 = totalsRow.createCell(7);
                tc7.setCellValue(report.summary().totalNonComputableBreakFormatted());
                tc7.setCellStyle(totalsStyleCenter);

                Cell tc8 = totalsRow.createCell(8);
                tc8.setCellValue(report.summary().totalDurationFormatted());
                tc8.setCellStyle(totalsStyleCenter);
            }

            sheetSummary.setColumnWidth(0, 18 * 256);
            sheetSummary.setColumnWidth(1, 32 * 256);
            sheetSummary.setColumnWidth(2, 16 * 256);
            sheetSummary.setColumnWidth(3, 16 * 256);
            sheetSummary.setColumnWidth(4, 16 * 256);
            sheetSummary.setColumnWidth(5, 18 * 256);
            sheetSummary.setColumnWidth(6, 18 * 256);
            sheetSummary.setColumnWidth(7, 20 * 256);
            sheetSummary.setColumnWidth(8, 18 * 256);

            // ═════════════════════════════════════════════════════════════════════
            // HOJA 2: DETALLE DE JORNADAS QUE INTERSECTAN EL RANGO
            // ═════════════════════════════════════════════════════════════════════
            Sheet sheetDetail = workbook.createSheet("Detalle de Jornadas");
            sheetDetail.setDisplayGridlines(true);

            String[] detailHeaders = {
                    "Código Colaborador",
                    "Colaborador",
                    "Fecha Entrada",
                    "Hora Entrada",
                    "Fecha Salida",
                    "Hora Salida",
                    "Estado",
                    "Cruza Límite Rango",
                    "Tiempo Bruto",
                    "Pausas Computables",
                    "Pausas No Computables",
                    "Tiempo Neto",
                    "Corregida"
            };

            Row detailHeaderRow = sheetDetail.createRow(0);
            detailHeaderRow.setHeightInPoints(22);
            for (int i = 0; i < detailHeaders.length; i++) {
                Cell cell = detailHeaderRow.createCell(i);
                cell.setCellValue(detailHeaders[i]);
                cell.setCellStyle(headerStyle);
            }

            int detailRowIdx = 1;
            for (AttendanceHoursEmployeeSummary emp : report.items()) {
                for (AttendanceHoursRecordDetail rec : emp.records()) {
                    Row dRow = sheetDetail.createRow(detailRowIdx++);
                    dRow.setHeightInPoints(18);

                    ZonedDateTime zdtIn = rec.clockInAt().atZone(zoneId);
                    ZonedDateTime zdtOut = rec.clockOutAt() != null ? rec.clockOutAt().atZone(zoneId) : null;

                    Cell dc0 = dRow.createCell(0);
                    dc0.setCellValue(sanitizeSpreadsheetValue(emp.employeeCode()));
                    dc0.setCellStyle(dataStyleCenter);

                    Cell dc1 = dRow.createCell(1);
                    dc1.setCellValue(sanitizeSpreadsheetValue(emp.employeeDisplayName()));
                    dc1.setCellStyle(dataStyleLeft);

                    Cell dc2 = dRow.createCell(2);
                    dc2.setCellValue(zdtIn.format(DATE_FORMATTER));
                    dc2.setCellStyle(dataStyleCenter);

                    Cell dc3 = dRow.createCell(3);
                    dc3.setCellValue(zdtIn.format(TIME_FORMATTER));
                    dc3.setCellStyle(dataStyleCenter);

                    Cell dc4 = dRow.createCell(4);
                    dc4.setCellValue(zdtOut != null ? zdtOut.format(DATE_FORMATTER) : "-");
                    dc4.setCellStyle(dataStyleCenter);

                    Cell dc5 = dRow.createCell(5);
                    dc5.setCellValue(zdtOut != null ? zdtOut.format(TIME_FORMATTER) : "-");
                    dc5.setCellStyle(dataStyleCenter);

                    Cell dc6 = dRow.createCell(6);
                    dc6.setCellValue(rec.status().name());
                    dc6.setCellStyle(dataStyleCenter);

                    Cell dc7 = dRow.createCell(7);
                    dc7.setCellValue(rec.crossesBoundary() ? "Sí" : "No");
                    dc7.setCellStyle(dataStyleCenter);

                    Cell dc8 = dRow.createCell(8);
                    dc8.setCellValue(rec.grossDurationFormatted());
                    dc8.setCellStyle(dataStyleCenter);

                    Cell dc9 = dRow.createCell(9);
                    dc9.setCellValue(rec.computableBreakFormatted());
                    dc9.setCellStyle(dataStyleCenter);

                    Cell dc10 = dRow.createCell(10);
                    dc10.setCellValue(rec.nonComputableBreakFormatted());
                    dc10.setCellStyle(dataStyleCenter);

                    Cell dc11 = dRow.createCell(11);
                    dc11.setCellValue(rec.effectiveDurationFormatted());
                    dc11.setCellStyle(dataStyleCenter);

                    Cell dc12 = dRow.createCell(12);
                    dc12.setCellValue(rec.isCorrected() ? "Sí" : "No");
                    dc12.setCellStyle(dataStyleCenter);
                }
            }

            sheetDetail.setColumnWidth(0, 18 * 256);
            sheetDetail.setColumnWidth(1, 30 * 256);
            sheetDetail.setColumnWidth(2, 14 * 256);
            sheetDetail.setColumnWidth(3, 14 * 256);
            sheetDetail.setColumnWidth(4, 14 * 256);
            sheetDetail.setColumnWidth(5, 14 * 256);
            sheetDetail.setColumnWidth(6, 14 * 256);
            sheetDetail.setColumnWidth(7, 18 * 256);
            sheetDetail.setColumnWidth(8, 16 * 256);
            sheetDetail.setColumnWidth(9, 18 * 256);
            sheetDetail.setColumnWidth(10, 20 * 256);
            sheetDetail.setColumnWidth(11, 16 * 256);
            sheetDetail.setColumnWidth(12, 14 * 256);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            workbook.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("Error generando archivo Excel de reporte operativo de horas", e);
        }
    }

    private static void applyBorders(CellStyle style, BorderStyle borderStyle) {
        style.setBorderTop(borderStyle);
        style.setBorderBottom(borderStyle);
        style.setBorderLeft(borderStyle);
        style.setBorderRight(borderStyle);
    }
}
