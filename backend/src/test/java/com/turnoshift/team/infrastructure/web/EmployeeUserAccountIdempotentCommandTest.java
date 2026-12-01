package com.turnoshift.team.infrastructure.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Unit: EmployeeUserAccountIdempotentCommand — Sanitización y Política DEC-09")
class EmployeeUserAccountIdempotentCommandTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("sanitizeResponseBody: nunca persiste el secreto o setupLink y persiste estado de entrega")
    void sanitizeResponseBody_redactaSecretoYConservaDeliveryStatus() throws Exception {
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        EmployeeUserAccountIdempotentCommand command = new EmployeeUserAccountIdempotentCommand(
                orgId, userId, key, "POST", "/api/v1/employees/" + employeeId + "/user-account",
                "canonical-payload", true, objectMapper
        );

        String rawSecretLink = "https://app.turnoshift.example/setup#token=tok_confidential_secret_789";
        EmployeeUserAccountResponse response = new EmployeeUserAccountResponse(
                userId, employeeId, "colaborador@empresa.com", "COLABORADOR",
                rawSecretLink, Instant.now(), true, "SENT", "Enviado por correo."
        );

        String sanitized = command.sanitizeResponseBody(new EmployeeUserAccountExecutionResult.Success(response, true));

        // El cuerpo sanitizado NO debe contener el secreto ni el enlace
        assertThat(sanitized).doesNotContain("tok_confidential_secret_789");
        assertThat(sanitized).doesNotContain(rawSecretLink);

        // Debe contener flag secretRedacted y metadatos no sensibles
        JsonNode node = objectMapper.readTree(sanitized);
        assertThat(node.get("secretRedacted").asBoolean()).isTrue();
        assertThat(node.get("emailSent").asBoolean()).isTrue();
        assertThat(node.get("emailDeliveryStatus").asText()).isEqualTo("SENT");
        assertThat(node.get("emailDeliveryMessage").asText()).isEqualTo("Enviado por correo.");

        // Deserialización en un replay retorna AlreadyEmitted
        EmployeeUserAccountExecutionResult replayed = command.deserializeResponseBody(sanitized);
        assertThat(replayed).isInstanceOf(EmployeeUserAccountExecutionResult.AlreadyEmitted.class);
    }
}
