package com.turnoshift.team.infrastructure.excel;

import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Validador de seguridad en streaming para contenedores ZIP/OOXML antes de cargar el modelo en memoria.
 *
 * Invariantes de seguridad:
 * - Inspección previa en streaming con buffer plano acotado (8 KiB) sin materializar las entradas descomprimidas.
 * - Conteo de bytes reales leídos en descompresión, sin confiar en los tamaños declarados en las cabeceras ZIP.
 * - Límite de entradas comprimidas: máximo 100 entradas.
 * - Límite de descompresión por entrada: máximo 10 MiB por entrada individual.
 * - Límite de descompresión acumulado: máximo 30 MiB acumulados entre todas las entradas.
 * - Detección y rechazo de nombres de entrada duplicados, ambiguos o con secuencias de path traversal (..).
 * - Detección temprana de archivos OLE2 heredados (.xls) o archivos OOXML protegidos con contraseña.
 * - Detección de archivos ZIP truncados o incompletos que inicien con la firma PK.
 */
public final class OoxmlZipSecurityValidator {

    public static final int MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024; // 2 MiB
    public static final int MAX_ZIP_ENTRY_COUNT = 100;
    public static final long MAX_ENTRY_UNCOMPRESSED_BYTES = 10 * 1024 * 1024L; // 10 MiB
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 30 * 1024 * 1024L; // 30 MiB
    private static final int BUFFER_SIZE = 8192;

    public record ValidationResult(boolean isValid, String errorCode, String errorDetail) {
        public static ValidationResult valid() {
            return new ValidationResult(true, null, null);
        }

        public static ValidationResult error(String code, String detail) {
            return new ValidationResult(false, code, detail);
        }
    }

    /**
     * Valida la estructura y límites del contenedor comprimido antes de invocar a Apache POI.
     *
     * @param bytes Contenido en bytes del archivo a validar.
     * @return {@link ValidationResult} con el resultado de la validación.
     */
    public static ValidationResult validate(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return ValidationResult.error("IMPORT_FILE_EMPTY", "El archivo suministrado está vacío.");
        }

        if (bytes.length > MAX_FILE_SIZE_BYTES) {
            return ValidationResult.error("IMPORT_FILE_TOO_LARGE", "El archivo excede el tamaño máximo permitido de 2 MiB.");
        }

        // Detección de archivos OLE2 (ej. Excel heredado o archivo protegido con contraseña por Office)
        if (bytes.length >= 4 &&
                bytes[0] == (byte) 0xD0 && bytes[1] == (byte) 0xCF &&
                bytes[2] == (byte) 0x11 && bytes[3] == (byte) 0xE0) {
            try (POIFSFileSystem poifs = new POIFSFileSystem(new ByteArrayInputStream(bytes))) {
                if (poifs.getRoot().hasEntry(EncryptionInfo.ENCRYPTION_INFO_ENTRY)) {
                    return ValidationResult.error(
                            "IMPORT_FILE_INVALID_FORMAT",
                            "El archivo está protegido con contraseña o cifrado y no puede ser procesado."
                    );
                }
            } catch (Exception ignored) {
                // Si falla la inspección OLE2, se rechaza de cualquier forma por no ser ZIP/OOXML
            }
            return ValidationResult.error(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "Formato binario heredado (.xls) no admitido. Solo se admiten archivos .xlsx estándar."
            );
        }

        // Validación de magic bytes: todo archivo ZIP/OOXML inicia con PK\x03\x04
        if (bytes.length < 4 || bytes[0] != 0x50 || bytes[1] != 0x4B || bytes[2] != 0x03 || bytes[3] != 0x04) {
            return ValidationResult.error(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo no es un libro de cálculo válido en formato .xlsx (firma de archivo inválida)."
            );
        }

        // Inspección en streaming de las entradas ZIP sin acumular memoria descomprimida
        int entryCount = 0;
        long totalUncompressedBytes = 0;
        Set<String> normalizedNames = new HashSet<>();
        byte[] buffer = new byte[BUFFER_SIZE];

        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             ZipInputStream zis = new ZipInputStream(bais)) {

            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRY_COUNT) {
                    return ValidationResult.error(
                            "IMPORT_FILE_TOO_LARGE",
                            "El archivo contiene demasiadas entradas comprimidas (máximo 100)."
                    );
                }

                String rawName = entry.getName();
                if (rawName == null || rawName.isBlank()) {
                    return ValidationResult.error(
                            "IMPORT_FILE_INVALID_FORMAT",
                            "El archivo contiene una entrada comprimida sin nombre válido."
                    );
                }

                // Detección de secuencias de path traversal o rutas ambiguas
                if (rawName.contains("..") || rawName.startsWith("/") || rawName.startsWith("\\")) {
                    return ValidationResult.error(
                            "IMPORT_FILE_INVALID_FORMAT",
                            "El archivo contiene nombres de entrada comprimida no permitidos o ambiguos."
                    );
                }

                // Detección de entradas duplicadas o con variaciones de mayúsculas/minúsculas
                String normalizedName = rawName.replace('\\', '/').toLowerCase(Locale.ROOT);
                if (!normalizedNames.add(normalizedName)) {
                    return ValidationResult.error(
                            "IMPORT_FILE_INVALID_FORMAT",
                            "El archivo contiene entradas comprimidas duplicadas o ambiguas."
                    );
                }

                // Conteo de bytes reales descomprimidos en streaming continuo (aplica a archivos y directorios)
                long entryBytes = 0;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    entryBytes += read;
                    totalUncompressedBytes += read;

                    if (entryBytes > MAX_ENTRY_UNCOMPRESSED_BYTES) {
                        return ValidationResult.error(
                                "IMPORT_FILE_TOO_LARGE",
                                "Una de las entradas comprimidas excede el límite máximo de 10 MiB descomprimidos."
                        );
                    }

                    if (totalUncompressedBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                        return ValidationResult.error(
                                "IMPORT_FILE_TOO_LARGE",
                                "El contenido total descomprimido del archivo excede el límite máximo de 30 MiB."
                        );
                    }
                }

                // Una entrada marcada como directorio no debe contener datos
                if (entry.isDirectory() && entryBytes > 0) {
                    return ValidationResult.error(
                            "IMPORT_FILE_INVALID_FORMAT",
                            "El archivo contiene una entrada de directorio con contenido de datos no permitido."
                    );
                }

                zis.closeEntry();
            }
        } catch (ZipException e) {
            return ValidationResult.error(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo comprimido está incompleto, corrupto o truncado."
            );
        } catch (IOException e) {
            return ValidationResult.error(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo comprimido está incompleto, corrupto o truncado."
            );
        }

        if (entryCount == 0) {
            return ValidationResult.error(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo comprimido está incompleto, corrupto o truncado."
            );
        }

        return ValidationResult.valid();
    }

    private OoxmlZipSecurityValidator() {}
}
