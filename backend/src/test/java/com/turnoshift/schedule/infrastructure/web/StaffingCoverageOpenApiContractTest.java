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

@DisplayName("OpenAPI: Validación de Contrato para Requisitos y Cobertura Operativa de Personal")
class StaffingCoverageOpenApiContractTest {

    @Test
    @DisplayName("openapi.yaml contiene las rutas y esquemas de requisitos y cobertura operativa")
    @SuppressWarnings("unchecked")
    void openApiContractContainsStaffingCoverage() throws Exception {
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
            boolean hasTag = tags.stream()
                    .anyMatch(t -> "staffing-coverage".equals(t.get("name")));
            assertThat(hasTag)
                    .as("El tag 'staffing-coverage' debe estar documentado en openapi.yaml")
                    .isTrue();

            // 2. Paths
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            assertThat(paths)
                    .containsKey("/schedules/staffing-requirements")
                    .containsKey("/schedules/staffing-requirements/{id}")
                    .containsKey("/schedules/coverage");

            Map<String, Object> reqsPath = (Map<String, Object>) paths.get("/schedules/staffing-requirements");
            assertThat(reqsPath).containsKey("get").containsKey("post");

            Map<String, Object> reqDetailPath = (Map<String, Object>) paths.get("/schedules/staffing-requirements/{id}");
            assertThat(reqDetailPath).containsKey("put").containsKey("delete");

            Map<String, Object> coveragePath = (Map<String, Object>) paths.get("/schedules/coverage");
            assertThat(coveragePath).containsKey("get");

            // 3. Components / Schemas
            Map<String, Object> components = (Map<String, Object>) doc.get("components");
            Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
            assertThat(schemas)
                    .containsKey("CreateStaffingRequirementRequest")
                    .containsKey("UpdateStaffingRequirementRequest")
                    .containsKey("StaffingRequirementResponse")
                    .containsKey("CoverageSegmentResponse")
                    .containsKey("RequirementCoverageResponse")
                    .containsKey("OperationalCoverageSummaryResponse")
                    .containsKey("OperationalCoverageReportResponse");
        }
    }
}
