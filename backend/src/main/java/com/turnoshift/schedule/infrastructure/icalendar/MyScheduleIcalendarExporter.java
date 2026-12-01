package com.turnoshift.schedule.infrastructure.icalendar;

import com.turnoshift.schedule.application.MyPublishedShiftItem;
import com.turnoshift.schedule.application.MyScheduleStatus;
import com.turnoshift.schedule.application.MyWeeklyScheduleView;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Generador de archivos de calendario en formato estándar iCalendar (RFC 5545 / .ics).
 * Emite los instantes reales de inicio y fin en UTC con sufijo 'Z', garantizando
 * compatibilidad universal y evitando ambigüedades durante transiciones de horario de verano.
 * Mantiene la zona horaria institucional en X-WR-TIMEZONE como información de contexto.
 */
@Component
public class MyScheduleIcalendarExporter {

    private static final String CRLF = "\r\n";
    private static final DateTimeFormatter UTC_DATE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    public byte[] export(MyWeeklyScheduleView view) {
        String content = generateIcalendar(view);
        return content.getBytes(StandardCharsets.UTF_8);
    }

    public String generateIcalendar(MyWeeklyScheduleView view) {
        Objects.requireNonNull(view, "view no puede ser nulo");
        if (view.scheduleStatus() == MyScheduleStatus.UNPUBLISHED) {
            throw new IllegalStateException("No se puede generar calendario para una semana no publicada.");
        }
        if (view.scheduleStatus() == MyScheduleStatus.PUBLISHED_EMPTY || view.shifts().isEmpty()) {
            throw new IllegalStateException("No se puede generar calendario sin turnos personales asignados.");
        }

        ZoneId zoneId;
        try {
            zoneId = ZoneId.of(view.timezoneId());
        } catch (Exception e) {
            zoneId = ZoneId.of("UTC");
        }

        StringBuilder sb = new StringBuilder();
        appendFoldedLine(sb, "BEGIN:VCALENDAR");
        appendFoldedLine(sb, "VERSION:2.0");
        appendFoldedLine(sb, "PRODID:-//TurnoShift//Mi Horario//ES");
        appendFoldedLine(sb, "CALSCALE:GREGORIAN");
        appendFoldedLine(sb, "METHOD:PUBLISH");
        appendFoldedLine(sb, "X-WR-CALNAME:" + escapeText("TurnoShift - Mi Horario"));
        appendFoldedLine(sb, "X-WR-TIMEZONE:" + escapeText(zoneId.getId()));

        String dtstamp = UTC_DATE_TIME.format(view.publishedAt() != null ? view.publishedAt() : Instant.now());

        for (MyPublishedShiftItem shift : view.shifts()) {
            String uid = "turnoshift-shift-" + shift.assignmentId() + "@turnoshift.com";
            String summary = "Turno: " + shift.positionName();
            String shiftSite = shift.siteName() != null && !shift.siteName().isBlank() ? shift.siteName() : view.siteName();
            String description = "Turno de trabajo en TurnoShift\nPuesto: " + shift.positionName() + "\nSede: " + shiftSite;

            appendFoldedLine(sb, "BEGIN:VEVENT");
            appendFoldedLine(sb, "UID:" + uid);
            appendFoldedLine(sb, "DTSTAMP:" + dtstamp);
            appendFoldedLine(sb, "DTSTART:" + UTC_DATE_TIME.format(shift.startsAt()));
            appendFoldedLine(sb, "DTEND:" + UTC_DATE_TIME.format(shift.endsAt()));
            appendFoldedLine(sb, "SUMMARY:" + escapeText(summary));
            appendFoldedLine(sb, "DESCRIPTION:" + escapeText(description));
            appendFoldedLine(sb, "LOCATION:" + escapeText(shiftSite));
            appendFoldedLine(sb, "STATUS:CONFIRMED");
            appendFoldedLine(sb, "END:VEVENT");
        }

        appendFoldedLine(sb, "END:VCALENDAR");
        return sb.toString();
    }

    private String escapeText(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\")
                   .replace(";", "\\;")
                   .replace(",", "\\,")
                   .replace("\r\n", "\\n")
                   .replace("\n", "\\n")
                   .replace("\r", "\\n");
    }

    /**
     * Pliega una línea de contenido según RFC 5545 §3.1 respetando el límite estricto
     * de 75 octetos UTF-8 por línea física, sin dividir caracteres multibyte, y finalizando con CRLF.
     */
    static void appendFoldedLine(StringBuilder sb, String line) {
        byte[] lineUtf8 = line.getBytes(StandardCharsets.UTF_8);
        if (lineUtf8.length <= 75) {
            sb.append(line).append(CRLF);
            return;
        }

        int maxBytes = 75;
        int currentLineBytes = 0;
        int i = 0;
        int len = line.length();

        while (i < len) {
            int cp = line.codePointAt(i);
            int charCount = Character.charCount(cp);
            int cpBytes = utf8ByteCount(cp);

            if (currentLineBytes + cpBytes > maxBytes) {
                sb.append(CRLF).append(" ");
                maxBytes = 74; // Las líneas de continuación inician con 1 octeto de espacio (' ')
                currentLineBytes = 0;
            }

            sb.appendCodePoint(cp);
            currentLineBytes += cpBytes;
            i += charCount;
        }

        sb.append(CRLF);
    }

    private static int utf8ByteCount(int cp) {
        if (cp <= 0x7F) {
            return 1;
        } else if (cp <= 0x7FF) {
            return 2;
        } else if (cp <= 0xFFFF) {
            return 3;
        } else {
            return 4;
        }
    }
}
