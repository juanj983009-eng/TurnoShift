package com.turnoshift.schedule.infrastructure.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OpenAPI: Validación de Contrato para Descarga iCalendar (.ics) de Mi Horario")
class MyScheduleOpenApiContractTest {

    @Test
    @DisplayName("openapi.yaml contiene la ruta /my/schedule/calendar.ics con respuestas 200 (text/calendar) y 409")
    @SuppressWarnings("unchecked")
    void openApiContractContainsMyScheduleCalendarIcs() throws Exception {
        Yaml yaml = new Yaml();
        File file = new File("src/test/resources/openapi.yaml");
        if (!file.exists()) {
            file = new File("backend/src/test/resources/openapi.yaml");
        }
        assertThat(file).exists();

        try (InputStream is = new FileInputStream(file)) {
            Map<String, Object> doc = yaml.load(is);
            assertThat(doc).isNotNull();

            // Paths
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            assertThat(paths)
                    .as("La ruta /my/schedule/calendar.ics debe estar documentada en openapi.yaml")
                    .containsKey("/my/schedule/calendar.ics");

            Map<String, Object> calendarPath = (Map<String, Object>) paths.get("/my/schedule/calendar.ics");
            assertThat(calendarPath).containsKey("get");

            Map<String, Object> getOp = (Map<String, Object>) calendarPath.get("get");
            assertThat(getOp.get("operationId")).isEqualTo("downloadMyScheduleIcs");

            Map<String, Object> responses = (Map<String, Object>) getOp.get("responses");
            assertThat(responses)
                    .containsKey("200")
                    .containsKey("400")
                    .containsKey("401")
                    .containsKey("403")
                    .containsKey("409")
                    .containsKey("503");

            // 200 OK con text/calendar y Content-Disposition
            Map<String, Object> resp200 = (Map<String, Object>) responses.get("200");
            Map<String, Object> content200 = (Map<String, Object>) resp200.get("content");
            assertThat(content200).containsKey("text/calendar");

            Map<String, Object> headers200 = (Map<String, Object>) resp200.get("headers");
            assertThat(headers200).containsKey("Content-Type").containsKey("Content-Disposition");
        }
    }
}
