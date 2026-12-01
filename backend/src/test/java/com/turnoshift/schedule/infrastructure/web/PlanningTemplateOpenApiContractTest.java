package com.turnoshift.schedule.infrastructure.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OpenAPI: Validación de Contrato para Plantillas de Planificación y templateId")
class PlanningTemplateOpenApiContractTest {

    @Test
    @DisplayName("openapi.yaml contiene las rutas reales de plantillas y el parámetro templateId en CreateScheduleDraftRequest")
    @SuppressWarnings("unchecked")
    void openApiContractContainsPlanningTemplates() throws Exception {
        Yaml yaml = new Yaml();
        File file = new File("src/test/resources/openapi.yaml");
        if (!file.exists()) {
            file = new File("backend/src/test/resources/openapi.yaml");
        }
        assertThat(file).exists();

        try (InputStream is = new FileInputStream(file)) {
            Map<String, Object> doc = yaml.load(is);
            assertThat(doc).isNotNull();

            // 1. Tags
            List<Map<String, Object>> tags = (List<Map<String, Object>>) doc.get("tags");
            boolean hasTemplatesTag = tags.stream()
                    .anyMatch(t -> "planning-templates".equals(t.get("name")));
            assertThat(hasTemplatesTag)
                    .as("El tag 'planning-templates' debe estar documentado en openapi.yaml")
                    .isTrue();

            // 2. Paths
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            assertThat(paths)
                    .as("Las rutas de plantillas y borrador deben existir en paths")
                    .containsKey("/planning/templates")
                    .containsKey("/planning/templates/{id}")
                    .containsKey("/schedules/week/drafts");

            Map<String, Object> templatesPath = (Map<String, Object>) paths.get("/planning/templates");
            assertThat(templatesPath).containsKey("post").containsKey("get");

            Map<String, Object> templateDetailPath = (Map<String, Object>) paths.get("/planning/templates/{id}");
            assertThat(templateDetailPath).containsKey("get").containsKey("delete");

            // 3. Components / Schemas
            Map<String, Object> components = (Map<String, Object>) doc.get("components");
            Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
            assertThat(schemas)
                    .containsKey("CreateScheduleDraftRequest")
                    .containsKey("CreatePlanningTemplateRequest")
                    .containsKey("PlanningTemplateHeaderResponse")
                    .containsKey("PlanningTemplateShiftResponse")
                    .containsKey("PlanningTemplateDetailResponse");

            // 4. templateId en CreateScheduleDraftRequest
            Map<String, Object> draftReqSchema = (Map<String, Object>) schemas.get("CreateScheduleDraftRequest");
            Map<String, Object> draftReqProps = (Map<String, Object>) draftReqSchema.get("properties");
            assertThat(draftReqProps)
                    .as("CreateScheduleDraftRequest debe declarar la propiedad 'templateId'")
                    .containsKey("templateId");

            Map<String, Object> templateIdProp = (Map<String, Object>) draftReqProps.get("templateId");
            assertThat(templateIdProp.get("type")).isEqualTo("string");
            assertThat(templateIdProp.get("format")).isEqualTo("uuid");
        }
    }
}
