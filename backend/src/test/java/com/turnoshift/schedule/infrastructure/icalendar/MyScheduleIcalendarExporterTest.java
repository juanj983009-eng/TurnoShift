package com.turnoshift.schedule.infrastructure.icalendar;

import com.turnoshift.schedule.application.MyPublishedShiftItem;
import com.turnoshift.schedule.application.MyScheduleStatus;
import com.turnoshift.schedule.application.MyWeeklyScheduleView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Unit: MyScheduleIcalendarExporter — Generación de iCalendar (.ics)")
class MyScheduleIcalendarExporterTest {

    private MyScheduleIcalendarExporter exporter;

    @BeforeEach
    void setUp() {
        exporter = new MyScheduleIcalendarExporter();
    }

    @Test
    @DisplayName("Genera archivo .ics válido con formato UTC 'Z' y zona horaria institucional de contexto")
    void generatesValidIcalendar_withDaytimeShift() {
        UUID assignmentId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes
        ZoneId bogota = ZoneId.of("America/Bogota");

        // Lunes 08:00 a 16:00 (hora local Bogotá, UTC-5) -> 13:00 a 21:00 UTC
        Instant start = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, bogota).toInstant();
        Instant end = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, bogota).toInstant();

        MyPublishedShiftItem shift = new MyPublishedShiftItem(
                assignmentId,
                start,
                end,
                480,
                "Cajero Principal"
        );

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.parse("2026-11-06T15:00:00Z"),
                480,
                List.of(shift)
        );

        byte[] icsBytes = exporter.export(view);
        String icsContent = new String(icsBytes, StandardCharsets.UTF_8);

        // Cabeceras y propiedades VCALENDAR
        assertThat(icsContent).contains("BEGIN:VCALENDAR");
        assertThat(icsContent).contains("VERSION:2.0");
        assertThat(icsContent).contains("PRODID:-//TurnoShift//Mi Horario//ES");
        assertThat(icsContent).contains("CALSCALE:GREGORIAN");
        assertThat(icsContent).contains("METHOD:PUBLISH");
        assertThat(icsContent).contains("X-WR-CALNAME:TurnoShift - Mi Horario");
        assertThat(icsContent).contains("X-WR-TIMEZONE:America/Bogota");

        // Componente VEVENT emitido en UTC con sufijo Z
        assertThat(icsContent).contains("BEGIN:VEVENT");
        assertThat(icsContent).contains("UID:turnoshift-shift-" + assignmentId + "@turnoshift.com");
        assertThat(icsContent).contains("DTSTART:20261109T130000Z");
        assertThat(icsContent).contains("DTEND:20261109T210000Z");
        assertThat(icsContent).contains("SUMMARY:Turno: Cajero Principal");
        assertThat(icsContent).contains("LOCATION:Sede Central");
        assertThat(icsContent).contains("STATUS:CONFIRMED");
        assertThat(icsContent).contains("END:VEVENT");
        assertThat(icsContent).endsWith("END:VCALENDAR\r\n");
    }

    @Test
    @DisplayName("Maneja correctamente un turno nocturno que cruza medianoche emitiendo instantes exactos en UTC")
    void handlesOvernightShiftCrossingMidnight() {
        UUID assignmentId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 9);
        ZoneId bogota = ZoneId.of("America/Bogota");

        // Sábado 22:00 a Domingo 06:00 (UTC-5) -> Domingo 03:00 a Domingo 11:00 UTC
        Instant start = ZonedDateTime.of(2026, 11, 14, 22, 0, 0, 0, bogota).toInstant();
        Instant end = ZonedDateTime.of(2026, 11, 15, 6, 0, 0, 0, bogota).toInstant();

        MyPublishedShiftItem nightShift = new MyPublishedShiftItem(
                assignmentId,
                start,
                end,
                480,
                "Operador Nocturno"
        );

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Norte",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.now(),
                480,
                List.of(nightShift)
        );

        String icsContent = exporter.generateIcalendar(view);

        assertThat(icsContent).contains("DTSTART:20261115T030000Z");
        assertThat(icsContent).contains("DTEND:20261115T110000Z");
        assertThat(icsContent).contains("SUMMARY:Turno: Operador Nocturno");
        assertThat(icsContent).contains("LOCATION:Sede Norte");
    }

    @Test
    @DisplayName("Transición real de horario de verano (DST): conserva instantes reales de inicio y fin sin ambigüedad")
    void handlesRealDaylightSavingTimeTransition() {
        // En America/New_York, el domingo 1 de noviembre de 2026 a las 02:00 termina el horario de verano (EDT -> EST).
        // Semana del 26 de octubre al 1 de noviembre de 2026.
        LocalDate weekStart = LocalDate.of(2026, 10, 26); // Lunes
        ZoneId nyZone = ZoneId.of("America/New_York");

        // Turno 1 (antes del cambio, horario de verano EDT UTC-4): Viernes 30 de octubre, 09:00 a 17:00 local
        Instant shift1Start = ZonedDateTime.of(2026, 10, 30, 9, 0, 0, 0, nyZone).toInstant();
        Instant shift1End = ZonedDateTime.of(2026, 10, 30, 17, 0, 0, 0, nyZone).toInstant();

        // Turno 2 (después del cambio, horario estándar EST UTC-5): Domingo 1 de noviembre, 09:00 a 17:00 local
        Instant shift2Start = ZonedDateTime.of(2026, 11, 1, 9, 0, 0, 0, nyZone).toInstant();
        Instant shift2End = ZonedDateTime.of(2026, 11, 1, 17, 0, 0, 0, nyZone).toInstant();

        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        MyPublishedShiftItem shift1 = new MyPublishedShiftItem(a1, shift1Start, shift1End, 480, "Puesto Pre-DST");
        MyPublishedShiftItem shift2 = new MyPublishedShiftItem(a2, shift2Start, shift2End, 480, "Puesto Post-DST");

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Nueva York",
                "America/New_York",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.now(),
                960,
                List.of(shift1, shift2)
        );

        String icsContent = exporter.generateIcalendar(view);

        // Turno 1 (EDT UTC-4): 09:00 local corresponde exactamente a 13:00 UTC
        assertThat(icsContent).contains("DTSTART:20261030T130000Z");
        assertThat(icsContent).contains("DTEND:20261030T210000Z");

        // Turno 2 (EST UTC-5): 09:00 local corresponde exactamente a 14:00 UTC
        assertThat(icsContent).contains("DTSTART:20261101T140000Z");
        assertThat(icsContent).contains("DTEND:20261101T220000Z");

        // Zona horaria de la organización conservada como contexto
        assertThat(icsContent).contains("X-WR-TIMEZONE:America/New_York");
    }

    @Test
    @DisplayName("Plegado de líneas: respeta el límite estricto de 75 octetos UTF-8 sin dividir caracteres multibyte y con CRLF")
    void lineFolding_respects75Utf8BytesLimit_andNeverSplitsMultibyteCharacters() {
        // Creamos una línea larga donde los caracteres multibyte (2, 3 y 4 octetos)
        // se sitúan alrededor del límite de 75 octetos:
        // "SUMMARY:Turno: " (15 bytes) + 57 'A' (57 bytes) = 72 bytes.
        // Carácter 3 bytes '€' (72 + 3 = 75 bytes: cabe en la línea 1).
        // Carácter 2 bytes 'ñ' (75 + 2 = 77 > 75: debe saltar a la línea 2).
        // Carácter 4 bytes emoji '🏥' (U+1F3E5): debe conservarse íntegro.
        String prefix = "SUMMARY:Turno: " + "A".repeat(57) + "€"; // 15 + 57 + 3 = 75 bytes exactos
        String multibyteSuffix = "ñáéíóú—🏥🌟" + "B".repeat(120);
        String longLine = prefix + multibyteSuffix;

        StringBuilder sb = new StringBuilder();
        MyScheduleIcalendarExporter.appendFoldedLine(sb, longLine);
        String result = sb.toString();

        // 1. Debe terminar en CRLF
        assertThat(result).endsWith("\r\n");

        // 2. Separar por CRLF y comprobar cada línea física
        String[] physicalLines = result.split("\r\n");
        assertThat(physicalLines.length).isGreaterThan(1);

        for (int i = 0; i < physicalLines.length; i++) {
            String physicalLine = physicalLines[i];
            byte[] bytes = physicalLine.getBytes(StandardCharsets.UTF_8);

            // Cada línea física no debe superar 75 octetos UTF-8
            assertThat(bytes.length)
                    .as("La línea física %d tiene %d octetos UTF-8 (debe ser <= 75)", i, bytes.length)
                    .isLessThanOrEqualTo(75);

            // Líneas de continuación deben comenzar con espacio
            if (i > 0) {
                assertThat(physicalLine).startsWith(" ");
            }
        }

        // 3. Al desplegar (unfold según RFC 5545: reemplazar "\r\n " por ""), debe coincidir exactamente con la línea original
        String unfolded = result.replace("\r\n ", "");
        // Quitar el CRLF final
        if (unfolded.endsWith("\r\n")) {
            unfolded = unfolded.substring(0, unfolded.length() - 2);
        }
        assertThat(unfolded).isEqualTo(longLine);

        // 4. Ningún carácter multibyte quedó corrupto (no contiene carácter de reemplazo \uFFFD)
        assertThat(result).doesNotContain("\uFFFD");
    }

    @Test
    @DisplayName("Escapa caracteres especiales según RFC 5545 (comas, punto y coma, saltos de línea)")
    void escapesSpecialCharactersInIcalendar() {
        UUID assignmentId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 9);
        ZoneId bogota = ZoneId.of("America/Bogota");

        Instant start = ZonedDateTime.of(2026, 11, 10, 8, 0, 0, 0, bogota).toInstant();
        Instant end = ZonedDateTime.of(2026, 11, 10, 16, 0, 0, 0, bogota).toInstant();

        MyPublishedShiftItem shift = new MyPublishedShiftItem(
                assignmentId,
                start,
                end,
                480,
                "Médico, Cirujano; Urgencias"
        );

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Hospital Central, Pabellón B; Piso 3",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.now(),
                480,
                List.of(shift)
        );

        String icsContent = exporter.generateIcalendar(view);

        // Comas y punto y coma deben estar escapados con barra invertida
        assertThat(icsContent).contains("SUMMARY:Turno: Médico\\, Cirujano\\; Urgencias");
        assertThat(icsContent).contains("LOCATION:Hospital Central\\, Pabellón B\\; Piso 3");
    }

    @Test
    @DisplayName("Rechaza generar calendario para semana no publicada")
    void throwsWhenWeekIsUnpublished() {
        LocalDate weekStart = LocalDate.of(2026, 11, 9);
        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.UNPUBLISHED,
                null,
                null,
                0,
                List.of()
        );

        assertThatThrownBy(() -> exporter.export(view))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no publicada");
    }

    @Test
    @DisplayName("Rechaza generar calendario cuando no hay turnos personales")
    void throwsWhenNoShiftsExist() {
        LocalDate weekStart = LocalDate.of(2026, 11, 9);
        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED_EMPTY,
                1,
                Instant.now(),
                0,
                List.of()
        );

        assertThatThrownBy(() -> exporter.export(view))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sin turnos personales");
    }
}
