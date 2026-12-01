package com.turnoshift.schedule.infrastructure.excel;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.team.domain.Employee;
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
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Generador de archivos de hoja de cálculo Excel (.xlsx) para la exportación
 * oficial de la planificación semanal publicada de TurnoShift.
 *
 * <p>Invariantes y reglas de diseño:
 * <ul>
 *   <li>Exporta estrictamente publicaciones vigentes oficiales; nunca borradores (RN-053).</li>
 *   <li>Cálculo de totales por horas atribuidas dentro de la semana local conforme a RN-054
 *       (partición estricta de turnos nocturnos en límites semanales, sin redondeos con pérdida de minutos).</li>
 *   <li>Soporte de frontera de entrada (turnos de domingo de la semana anterior que entran al lunes)
 *       y frontera de salida (turnos de domingo hacia la semana siguiente), identificando claramente su origen.</li>
 *   <li>Los turnos que llegan de la semana anterior se incluyen y aportan sus horas a la semana exportada
 *       aunque el colaborador no tenga ningún otro turno en la publicación actual.</li>
 *   <li>Si la publicación actual está vacía pero hay turnos que continúan desde la semana anterior,
 *       conserva el aviso claro de que la publicación no tiene asignaciones propias y muestra por separado dichos turnos.</li>
 *   <li>Zona horaria de referencia derivada del snapshot inmutable de la publicación (RN-056).</li>
 *   <li>Identificación explícita de metadatos de publicación y aviso de naturaleza programada (RN-056).</li>
 *   <li>Distinción clara entre datos históricos inmutables (snapshot de nombre y puesto de cada asignación)
 *       y código actual de colaborador proveniente del catálogo.</li>
 *   <li>Para publicaciones totalmente vacías (0 turnos propios y 0 entrantes), emite aviso exclusivo sin cuadrícula.</li>
 *   <li>Nunca se agregan colaboradores a la cuadrícula únicamente por figurar en el catálogo.</li>
 *   <li>Todas las celdas se emiten como texto plano o valores numéricos literales, sin fórmulas ejecutables (mitigación de inyección).</li>
 * </ul>
 */
@Component
public class WeeklyScheduleExcelExporter {

    private static final Locale LOCALE_ES = Locale.forLanguageTag("es-ES");
    private static final DateTimeFormatter PUB_DATE_FORMATTER =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", LOCALE_ES);
    private static final DateTimeFormatter DAY_HEADER_FORMATTER =
            DateTimeFormatter.ofPattern("EEEE dd/MM", LOCALE_ES);

    /**
     * Sobrecarga de compatibilidad: genera la exportación semanal sin turnos de frontera entrantes.
     */
    public byte[] exportSchedule(
            String organizationDisplayName,
            String siteName,
            LocalDate weekStart,
            SchedulePublication publication,
            List<PublishedShiftRecord> publishedShifts,
            List<Employee> allEmployees
    ) {
        return exportSchedule(
                organizationDisplayName,
                siteName,
                weekStart,
                publication,
                publishedShifts,
                List.of(),
                null,
                allEmployees
        );
    }

    /**
     * Genera los bytes binarios de un archivo .xlsx correspondiente al horario semanal publicado,
     * incorporando la fotografía inmutable de la publicación, turnos de frontera entrantes y cómputo RN-054.
     *
     * @param organizationDisplayName Nombre oficial de la organización.
     * @param siteName                Nombre de la sede activa.
     * @param weekStart               Lunes de inicio de la semana de planificación.
     * @param publication             Instantánea inmutable de la publicación oficial vigente.
     * @param publishedShifts         Lista de turnos vigentes publicados de la semana.
     * @param incomingFrontierShifts  Lista de turnos de la semana anterior que cruzan hacia esta semana (RN-054).
     * @param previousPublication     Publicación de la semana anterior (si existe), para trazabilidad en metadatos.
     * @param allEmployees            Catálogo de colaboradores de la organización (para consultar códigos actuales).
     * @return Arreglo de bytes del libro Excel generado.
     */
    public byte[] exportSchedule(
            String organizationDisplayName,
            String siteName,
            LocalDate weekStart,
            SchedulePublication publication,
            List<PublishedShiftRecord> publishedShifts,
            List<PublishedShiftRecord> incomingFrontierShifts,
            SchedulePublication previousPublication,
            List<Employee> allEmployees
    ) {
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(publication, "publication no puede ser nulo");
        List<PublishedShiftRecord> shifts = publishedShifts == null ? List.of() : publishedShifts;
        List<PublishedShiftRecord> incoming = incomingFrontierShifts == null ? List.of() : incomingFrontierShifts;
        List<Employee> employees = allEmployees == null ? List.of() : allEmployees;

        ZoneId timeZone = publication.timezoneIdSnapshot();
        Instant weekStartBoundary = weekStart.atStartOfDay(timeZone).toInstant();
        Instant weekEndBoundary = weekStart.plusDays(7).atStartOfDay(timeZone).toInstant();

        // Mapeo de colaboradores por ID desde el catálogo actual
        Map<UUID, Employee> employeeById = new HashMap<>();
        for (Employee emp : employees) {
            employeeById.put(emp.id(), emp);
        }

        // Agrupación de turnos de la semana por colaborador
        Map<UUID, List<PublishedShiftRecord>> shiftsByEmployee = new LinkedHashMap<>();
        for (PublishedShiftRecord shift : shifts) {
            shiftsByEmployee.computeIfAbsent(shift.employeeId(), k -> new ArrayList<>()).add(shift);
        }

        // Agrupación de turnos de frontera entrantes por colaborador
        Map<UUID, List<PublishedShiftRecord>> incomingByEmployee = new LinkedHashMap<>();
        for (PublishedShiftRecord shift : incoming) {
            incomingByEmployee.computeIfAbsent(shift.employeeId(), k -> new ArrayList<>()).add(shift);
        }

        // Construir conjunto de colaboradores a listar:
        // Colaboradores con turnos publicados en esta publicación O turnos de frontera entrantes (RN-054).
        // Se incluye a los colaboradores con turnos entrantes aunque no tengan turnos en la publicación actual.
        // Nunca se agregan colaboradores del catálogo actual sin turnos asignados (conservación estricta de fotografía).
        Set<UUID> employeeIdsToList = new LinkedHashSet<>(shiftsByEmployee.keySet());
        employeeIdsToList.addAll(incomingByEmployee.keySet());

        // Crear filas de colaboradores
        List<EmployeeExportRow> rows = new ArrayList<>();
        for (UUID empId : employeeIdsToList) {
            List<PublishedShiftRecord> empShifts = shiftsByEmployee.getOrDefault(empId, List.of());
            List<PublishedShiftRecord> empIncoming = incomingByEmployee.getOrDefault(empId, List.of());

            List<PublishedShiftRecord> allEmpShifts = new ArrayList<>(empShifts);
            allEmpShifts.addAll(empIncoming);

            Employee emp = employeeById.get(empId);
            String code = emp != null && emp.code() != null ? emp.code() : "-";

            // Nombre del colaborador: obtenido de la instantánea histórica inmutable del turno
            // (si tiene turnos en esta semana usa ese snapshot; si solo tiene entrantes, usa el de la semana anterior)
            String displayName = allEmpShifts.getFirst().employeeNameSnapshot();
            if (displayName == null || displayName.isBlank()) {
                displayName = emp != null
                        ? emp.displayName() + " (catálogo actual)"
                        : "Colaborador (" + empId.toString().substring(0, 8) + ")";
            }

            // Puesto: obtenido estrictamente de las instantáneas históricas de los turnos del colaborador.
            // No se escribe "Sin puesto asignado" sin verificar previamente que no exista registro en las asignaciones.
            Set<String> positions = new LinkedHashSet<>();
            for (PublishedShiftRecord s : allEmpShifts) {
                if (s.positionNameSnapshot() != null && !s.positionNameSnapshot().isBlank()) {
                    positions.add(s.positionNameSnapshot().trim());
                }
            }
            String positionName = positions.isEmpty() ? "-" : String.join(" / ", positions);

            // Mapeo de turnos por día (0..6 para lunes..domingo) y acumulación exacta de duración (RN-054)
            Map<Integer, List<String>> dayShiftTexts = new HashMap<>();
            Duration totalDuration = Duration.ZERO;

            // 1. Turnos entrantes de frontera (iniciaron en domingo de semana anterior y entran al lunes)
            for (PublishedShiftRecord s : empIncoming) {
                Duration dur = calculateDurationInWeek(
                        s.interval().startsAt(),
                        s.interval().endsAt(),
                        weekStartBoundary,
                        weekEndBoundary
                );
                totalDuration = totalDuration.plus(dur);

                ZonedDateTime startZoned = s.interval().startsAt().atZone(timeZone);
                ZonedDateTime endZoned = s.interval().endsAt().atZone(timeZone);
                String slot = String.format(
                        "[Sem. anterior] %02d:%02d - %02d:%02d",
                        startZoned.getHour(),
                        startZoned.getMinute(),
                        endZoned.getHour(),
                        endZoned.getMinute()
                );
                dayShiftTexts.computeIfAbsent(0, k -> new ArrayList<>()).add(slot);
            }

            // 2. Turnos regulares de la semana publicada
            for (PublishedShiftRecord s : empShifts) {
                Duration dur = calculateDurationInWeek(
                        s.interval().startsAt(),
                        s.interval().endsAt(),
                        weekStartBoundary,
                        weekEndBoundary
                );
                totalDuration = totalDuration.plus(dur);

                ZonedDateTime startZoned = s.interval().startsAt().atZone(timeZone);
                ZonedDateTime endZoned = s.interval().endsAt().atZone(timeZone);
                LocalDate shiftLocalDate = startZoned.toLocalDate();

                int dayIndex = (int) ChronoUnit.DAYS.between(weekStart, shiftLocalDate);

                if (dayIndex >= 0 && dayIndex < 7) {
                    boolean endsNextDay = !endZoned.toLocalDate().isEqual(shiftLocalDate);
                    String slot = String.format(
                            "%02d:%02d - %02d:%02d%s",
                            startZoned.getHour(),
                            startZoned.getMinute(),
                            endZoned.getHour(),
                            endZoned.getMinute(),
                            endsNextDay ? " (+1)" : ""
                    );
                    dayShiftTexts.computeIfAbsent(dayIndex, k -> new ArrayList<>()).add(slot);
                }
            }

            String totalHoursFormatted = formatDurationHoursMinutes(totalDuration);

            rows.add(new EmployeeExportRow(
                    empId,
                    code,
                    displayName,
                    positionName,
                    dayShiftTexts,
                    totalHoursFormatted
            ));
        }

        // Ordenar por nombre de colaborador para presentación uniforme
        rows.sort(Comparator.comparing(r -> r.displayName().toLowerCase(LOCALE_ES)));

        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Horario Semanal");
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

            Font tableHeaderFont = workbook.createFont();
            tableHeaderFont.setFontName("Segoe UI");
            tableHeaderFont.setFontHeightInPoints((short) 10);
            tableHeaderFont.setBold(true);
            tableHeaderFont.setColor(org.apache.poi.ss.usermodel.IndexedColors.WHITE.getIndex());

            Font dataFont = workbook.createFont();
            dataFont.setFontName("Segoe UI");
            dataFont.setFontHeightInPoints((short) 9);

            Font noticeFont = workbook.createFont();
            noticeFont.setFontName("Segoe UI");
            noticeFont.setFontHeightInPoints((short) 10);
            noticeFont.setItalic(true);

            // Estilo Título
            CellStyle titleStyle = workbook.createCellStyle();
            titleStyle.setFont(titleFont);

            // Estilo Metadatos
            CellStyle metaStyle = workbook.createCellStyle();
            metaStyle.setFont(subHeaderFont);

            // Estilo Encabezado de Tabla
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(tableHeaderFont);
            ((org.apache.poi.xssf.usermodel.XSSFCellStyle) headerStyle).setFillForegroundColor(primaryIndigo);
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            headerStyle.setWrapText(true);
            applyBorders(headerStyle, BorderStyle.THIN);

            // Estilos de Celdas de Datos
            CellStyle dataStyleLeft = workbook.createCellStyle();
            dataStyleLeft.setFont(dataFont);
            dataStyleLeft.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleLeft, BorderStyle.THIN);

            CellStyle dataStyleCenter = workbook.createCellStyle();
            dataStyleCenter.setFont(dataFont);
            dataStyleCenter.setAlignment(HorizontalAlignment.CENTER);
            dataStyleCenter.setVerticalAlignment(VerticalAlignment.CENTER);
            dataStyleCenter.setWrapText(true);
            applyBorders(dataStyleCenter, BorderStyle.THIN);

            CellStyle dataStyleHours = workbook.createCellStyle();
            dataStyleHours.setFont(dataFont);
            dataStyleHours.setAlignment(HorizontalAlignment.RIGHT);
            dataStyleHours.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(dataStyleHours, BorderStyle.THIN);

            // Estilo de Aviso de Publicación Vacía
            CellStyle emptyNoticeStyle = workbook.createCellStyle();
            emptyNoticeStyle.setFont(noticeFont);
            ((org.apache.poi.xssf.usermodel.XSSFCellStyle) emptyNoticeStyle).setFillForegroundColor(lightLilac);
            emptyNoticeStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            emptyNoticeStyle.setAlignment(HorizontalAlignment.CENTER);
            emptyNoticeStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            applyBorders(emptyNoticeStyle, BorderStyle.THIN);

            // --- 1. Bloque de Metadatos y Cabecera ---
            int rowIndex = 0;

            // Fila 0: Título principal
            Row rowTitle = sheet.createRow(rowIndex++);
            Cell cellTitle = rowTitle.createCell(0);
            cellTitle.setCellValue("TurnoShift — Planificación Semanal Publicada");
            cellTitle.setCellStyle(titleStyle);

            // Fila 1: Organización y Sede
            Row rowOrg = sheet.createRow(rowIndex++);
            Cell cellOrg = rowOrg.createCell(0);
            String orgText = String.format("Organización: %s | Sede activa: %s",
                    organizationDisplayName != null ? organizationDisplayName : "TurnoShift",
                    siteName != null ? siteName : "Sede Principal");
            cellOrg.setCellValue(orgText);
            cellOrg.setCellStyle(metaStyle);

            // Fila 2: Semana y Zona Horaria
            Row rowWeek = sheet.createRow(rowIndex++);
            Cell cellWeek = rowWeek.createCell(0);
            String weekText = String.format("Semana: Lunes %s al Domingo %s | Zona horaria oficial: %s",
                    weekStart, weekStart.plusDays(6), timeZone.getId());
            cellWeek.setCellValue(weekText);
            cellWeek.setCellStyle(metaStyle);

            // Fila 3: Detalles de la publicación oficial
            Row rowPub = sheet.createRow(rowIndex++);
            Cell cellPub = rowPub.createCell(0);
            String pubDateStr = PUB_DATE_FORMATTER.format(publication.publishedAt().atZone(timeZone));
            String pubText = String.format("Publicación oficial: #%d (%s) | Fecha de publicación: %s",
                    publication.publicationNumber(), publication.origin(), pubDateStr);
            if (previousPublication != null && !incoming.isEmpty()) {
                pubText += String.format(" | Turnos frontera: Publicación semana anterior #%d (%s)",
                        previousPublication.publicationNumber(), previousPublication.origin());
            }
            cellPub.setCellValue(pubText);
            cellPub.setCellStyle(metaStyle);

            // Fila 4: Aviso normativo RN-056
            Row rowNotice = sheet.createRow(rowIndex++);
            Cell cellNotice = rowNotice.createCell(0);
            cellNotice.setCellValue("Horario planificado para la organización. No representa la asistencia real ni el cálculo de nómina.");
            cellNotice.setCellStyle(metaStyle);

            // Fila 5: Nota sobre snapshots históricos vs código actual
            Row rowSnap = sheet.createRow(rowIndex++);
            Cell cellSnap = rowSnap.createCell(0);
            cellSnap.setCellValue("Nombres y puestos según el horario publicado. Los códigos corresponden al catálogo actual de colaboradores.");
            cellSnap.setCellStyle(metaStyle);
            for (int metadataRow = 0; metadataRow <= 5; metadataRow++) {
                sheet.addMergedRegion(new CellRangeAddress(metadataRow, metadataRow, 0, 10));
            }

            // Fila 6: Espacio en blanco
            sheet.createRow(rowIndex++);

            // --- 2. Si no hay turnos en la publicación ni entrantes de frontera, emitir aviso exclusivo ---
            if (rows.isEmpty()) {
                Row emptyNoticeRow = sheet.createRow(rowIndex++);
                emptyNoticeRow.setHeightInPoints(28);
                Cell emptyNoticeCell = emptyNoticeRow.createCell(0);
                emptyNoticeCell.setCellValue("Esta publicación oficial no contiene turnos asignados para la semana seleccionada.");
                emptyNoticeCell.setCellStyle(emptyNoticeStyle);

                // Aplicar estilo en todo el rango y fusionar columnas 0 a 10
                for (int c = 1; c <= 10; c++) {
                    Cell cCell = emptyNoticeRow.createCell(c);
                    cCell.setCellStyle(emptyNoticeStyle);
                }
                sheet.addMergedRegion(new CellRangeAddress(emptyNoticeRow.getRowNum(), emptyNoticeRow.getRowNum(), 0, 10));

                applyColumnWidths(sheet);

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                workbook.write(baos);
                return baos.toByteArray();
            }

            // Si la publicación actual está vacía (0 turnos propios) pero hay turnos que continúan desde la semana anterior:
            // Conservar aviso claro de que la publicación no tiene asignaciones propias, y mostrar a continuación los turnos entrantes.
            if (shifts.isEmpty() && !incoming.isEmpty()) {
                Row emptyNoticeRow = sheet.createRow(rowIndex++);
                emptyNoticeRow.setHeightInPoints(26);
                Cell emptyNoticeCell = emptyNoticeRow.createCell(0);
                emptyNoticeCell.setCellValue("Esta publicación no tiene turnos propios. Se muestran los turnos que continúan desde la semana anterior.");
                emptyNoticeCell.setCellStyle(emptyNoticeStyle);

                for (int c = 1; c <= 10; c++) {
                    Cell cCell = emptyNoticeRow.createCell(c);
                    cCell.setCellStyle(emptyNoticeStyle);
                }
                sheet.addMergedRegion(new CellRangeAddress(emptyNoticeRow.getRowNum(), emptyNoticeRow.getRowNum(), 0, 10));
                sheet.createRow(rowIndex++); // Fila en blanco separadora
            }

            // --- 3. Cabecera de la Cuadrícula ---
            Row tableHeaderRow = sheet.createRow(rowIndex++);
            tableHeaderRow.setHeightInPoints(24);

            String[] headerTitles = new String[11];
            headerTitles[0] = "Código actual";
            headerTitles[1] = "Colaborador";
            headerTitles[2] = "Puesto";

            for (int i = 0; i < 7; i++) {
                LocalDate dayDate = weekStart.plusDays(i);
                String formattedDay = DAY_HEADER_FORMATTER.format(dayDate);
                formattedDay = formattedDay.substring(0, 1).toUpperCase(LOCALE_ES) + formattedDay.substring(1);
                headerTitles[3 + i] = formattedDay;
            }
            headerTitles[10] = "Total Horas";

            for (int col = 0; col < headerTitles.length; col++) {
                Cell hCell = tableHeaderRow.createCell(col);
                hCell.setCellValue(headerTitles[col]);
                hCell.setCellStyle(headerStyle);
            }

            // --- 4. Filas de Datos de Colaboradores ---
            for (EmployeeExportRow rowData : rows) {
                Row dataRow = sheet.createRow(rowIndex++);

                // Columna 0: Código actual del catálogo
                Cell cCode = dataRow.createCell(0);
                cCode.setCellValue(rowData.code());
                cCode.setCellStyle(dataStyleCenter);

                // Columna 1: Colaborador (snapshot)
                Cell cName = dataRow.createCell(1);
                cName.setCellValue(rowData.displayName());
                cName.setCellStyle(dataStyleLeft);

                // Columna 2: Puesto (snapshot)
                Cell cPos = dataRow.createCell(2);
                cPos.setCellValue(rowData.positionName());
                cPos.setCellStyle(dataStyleLeft);

                // Columnas 3 a 9: Días Lunes a Domingo
                int maxShiftsInAnyDay = 1;
                for (int day = 0; day < 7; day++) {
                    Cell cDay = dataRow.createCell(3 + day);
                    List<String> timeSlots = rowData.dayShiftTexts().get(day);
                    if (timeSlots == null || timeSlots.isEmpty()) {
                        cDay.setCellValue("-");
                    } else {
                        cDay.setCellValue(String.join("\n", timeSlots));
                        if (timeSlots.size() > maxShiftsInAnyDay) {
                            maxShiftsInAnyDay = timeSlots.size();
                        }
                    }
                    cDay.setCellStyle(dataStyleCenter);
                }

                // Columna 10: Total de Horas exacto en la semana (RN-054)
                Cell cHours = dataRow.createCell(10);
                cHours.setCellValue(rowData.totalHoursFormatted());
                cHours.setCellStyle(dataStyleHours);

                // Altura proporcional si hay múltiples turnos en un día
                if (maxShiftsInAnyDay > 1) {
                    dataRow.setHeightInPoints(maxShiftsInAnyDay * 18f);
                }
            }

            // --- 5. Ajuste de Ancho de Columnas ---
            applyColumnWidths(sheet);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            workbook.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("Error generando archivo Excel del horario semanal publicado", e);
        }
    }

    private static void applyColumnWidths(Sheet sheet) {
        sheet.setColumnWidth(0, 16 * 256); // Código (catálogo actual)
        sheet.setColumnWidth(1, 30 * 256); // Colaborador (snapshot)
        sheet.setColumnWidth(2, 28 * 256); // Puesto (snapshot)
        for (int day = 0; day < 7; day++) {
            sheet.setColumnWidth(3 + day, 22 * 256); // Días con turnos y etiquetas
        }
        sheet.setColumnWidth(10, 16 * 256); // Total Horas
    }

    /**
     * Calcula la duración exacta que un turno aporta dentro de los límites
     * de la semana local, conforme a la regla RN-054.
     *
     * <p>Si un turno cruza de domingo a lunes hacia la siguiente semana, solo la parte
     * previa al límite superior pertenece a esta semana. De forma análoga, si inició antes
     * de la semana, solo la parte posterior al límite inferior se computa.
     */
    public static Duration calculateDurationInWeek(
            Instant startsAt,
            Instant endsAt,
            Instant weekStartBoundary,
            Instant weekEndBoundary
    ) {
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            return Duration.ZERO;
        }
        Instant overlapStart = startsAt.isAfter(weekStartBoundary) ? startsAt : weekStartBoundary;
        Instant overlapEnd = endsAt.isBefore(weekEndBoundary) ? endsAt : weekEndBoundary;
        if (!overlapEnd.isAfter(overlapStart)) {
            return Duration.ZERO;
        }
        return Duration.between(overlapStart, overlapEnd);
    }

    /**
     * Devuelve la cantidad decimal de horas en la semana (método de conveniencia).
     */
    public static double calculateHoursInWeek(
            Instant startsAt,
            Instant endsAt,
            Instant weekStartBoundary,
            Instant weekEndBoundary
    ) {
        Duration dur = calculateDurationInWeek(startsAt, endsAt, weekStartBoundary, weekEndBoundary);
        return dur.getSeconds() / 3600.0;
    }

    /**
     * Formatea una duración exacta en horas y minutos (ej. "38h 15m", "8h 00m", "0h 30m"),
     * garantizando que no se pierdan minutos por redondeos de coma flotante.
     */
    public static String formatDurationHoursMinutes(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            return "0h 00m";
        }
        long totalMinutes = duration.toMinutes();
        long hours = totalMinutes / 60;
        long minutes = totalMinutes % 60;
        return String.format(Locale.ROOT, "%dh %02dm", hours, minutes);
    }

    private static void applyBorders(CellStyle style, BorderStyle borderStyle) {
        style.setBorderTop(borderStyle);
        style.setBorderBottom(borderStyle);
        style.setBorderLeft(borderStyle);
        style.setBorderRight(borderStyle);
    }

    private record EmployeeExportRow(
            UUID employeeId,
            String code,
            String displayName,
            String positionName,
            Map<Integer, List<String>> dayShiftTexts,
            String totalHoursFormatted
    ) {}
}
