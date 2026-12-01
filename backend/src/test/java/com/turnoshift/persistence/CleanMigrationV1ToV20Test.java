package com.turnoshift.persistence;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Verificación de Instalación Limpia V1 -> V20 en Base Aislada")
class CleanMigrationV1ToV20Test {

    @Test
    void testCleanMigrationV1ToV20() throws Exception {
        String dbUrl = System.getenv("TURNOSHIFT_DB_URL") != null
                ? System.getenv("TURNOSHIFT_DB_URL").replace("databaseName=turnoshift_dev", "databaseName=turnoshift_clean_v20")
                : "jdbc:sqlserver://localhost:11433;databaseName=turnoshift_clean_v20;encrypt=false";
        String dbUser = System.getenv().getOrDefault("TURNOSHIFT_DB_USER", "sa");
        String dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
        if (dbPass == null || dbPass.isBlank()) {
            Path envPath = Path.of("../infra/.env.dev");
            if (!Files.exists(envPath)) {
                envPath = Path.of("infra/.env.dev");
            }
            if (Files.exists(envPath)) {
                String content = Files.readString(envPath);
                Matcher m = Pattern.compile("MSSQL_SA_PASSWORD=(.+)").matcher(content);
                if (m.find()) {
                    dbPass = m.group(1).trim();
                }
            }
        }

        assertThat(dbPass).as("La contraseña de base de datos debe estar disponible").isNotNull();

        Flyway flyway = Flyway.configure()
                .dataSource(dbUrl, dbUser, dbPass)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .target("20")
                .load();

        MigrateResult result = flyway.migrate();

        assertThat(result.success).as("Flyway migrate debe completarse exitosamente").isTrue();
        assertThat(result.migrationsExecuted).as("Deben ejecutarse exactamente 20 migraciones desde cero").isEqualTo(20);
        assertThat(result.targetSchemaVersion).as("La versión final del esquema debe ser 20").isEqualTo("20");
    }
}
