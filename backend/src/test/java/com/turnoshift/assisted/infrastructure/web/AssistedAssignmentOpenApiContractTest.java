package com.turnoshift.assisted.infrastructure.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OpenAPI: Validación de Contrato para Asignación Asistida de Horarios (7.3)")
class AssistedAssignmentOpenApiContractTest {

    @Test
    @DisplayName("openapi.yaml contiene las rutas, tags, esquemas y cabecera Idempotency-Key de asignación asistida")
    @SuppressWarnings("unchecked")
    void openApiContractContainsAssistedAssignment() throws Exception {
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
            boolean hasAssistedTag = tags.stream()
                    .anyMatch(t -> "assisted-assignment".equals(t.get("name")));
            assertThat(hasAssistedTag)
                    .as("El tag 'assisted-assignment' debe estar documentado en openapi.yaml")
                    .isTrue();

            // 2. Paths
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            assertThat(paths)
                    .as("Las rutas de preview y apply deben existir en paths")
                    .containsKey("/planning/assisted-assignment/preview")
                    .containsKey("/planning/assisted-assignment/apply");

            Map<String, Object> previewPath = (Map<String, Object>) paths.get("/planning/assisted-assignment/preview");
            assertThat(previewPath).containsKey("post");

            Map<String, Object> applyPath = (Map<String, Object>) paths.get("/planning/assisted-assignment/apply");
            assertThat(applyPath).containsKey("post");

            Map<String, Object> applyPost = (Map<String, Object>) applyPath.get("post");
            List<Map<String, Object>> parameters = (List<Map<String, Object>>) applyPost.get("parameters");
            assertThat(parameters).isNotNull();
            boolean hasIdempotencyKeyHeader = parameters.stream()
                    .anyMatch(p -> "Idempotency-Key".equalsIgnoreCase(String.valueOf(p.get("name"))) && "header".equalsIgnoreCase(String.valueOf(p.get("in"))));
            assertThat(hasIdempotencyKeyHeader)
                    .as("El endpoint apply debe documentar la cabecera 'Idempotency-Key'")
                    .isTrue();

            // 3. Components / Schemas
            Map<String, Object> components = (Map<String, Object>) doc.get("components");
            Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
            assertThat(schemas)
                    .containsKey("PreviewAssistedAssignmentRequest")
                    .containsKey("PreviewAssistedAssignmentResponse")
                    .containsKey("ApplyAssistedAssignmentRequest");

            // 4. Propiedades clave en ApplyAssistedAssignmentRequest
            Map<String, Object> applyReqSchema = (Map<String, Object>) schemas.get("ApplyAssistedAssignmentRequest");
            Map<String, Object> applyReqProps = (Map<String, Object>) applyReqSchema.get("properties");
            assertThat(applyReqProps)
                    .containsKey("draftId")
                    .containsKey("expectedDraftLockVersion")
                    .containsKey("previewFingerprintHex");
        }
    }
}
