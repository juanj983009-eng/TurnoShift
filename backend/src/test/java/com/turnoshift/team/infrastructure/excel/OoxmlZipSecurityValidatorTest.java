package com.turnoshift.team.infrastructure.excel;

import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas unitarias de OoxmlZipSecurityValidator")
class OoxmlZipSecurityValidatorTest {

    @Test
    @DisplayName("Archivo nulo o vacío devuelve IMPORT_FILE_EMPTY")
    void validate_nullOrEmpty_returnsEmpty() {
        OoxmlZipSecurityValidator.ValidationResult resNull = OoxmlZipSecurityValidator.validate(null);
        assertThat(resNull.isValid()).isFalse();
        assertThat(resNull.errorCode()).isEqualTo("IMPORT_FILE_EMPTY");

        OoxmlZipSecurityValidator.ValidationResult resEmpty = OoxmlZipSecurityValidator.validate(new byte[0]);
        assertThat(resEmpty.isValid()).isFalse();
        assertThat(resEmpty.errorCode()).isEqualTo("IMPORT_FILE_EMPTY");
    }

    @Test
    @DisplayName("Archivo que excede 2 MiB comprimidos devuelve IMPORT_FILE_TOO_LARGE")
    void validate_exceedsMaxFileSize_returnsTooLarge() {
        byte[] bigFile = new byte[OoxmlZipSecurityValidator.MAX_FILE_SIZE_BYTES + 1];
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(bigFile);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(res.errorDetail()).contains("2 MiB");
    }

    @Test
    @DisplayName("Firma no ZIP ni OLE2 devuelve IMPORT_FILE_INVALID_FORMAT")
    void validate_invalidMagicBytes_returnsInvalidFormat() {
        byte[] invalidBytes = "This is not a zip or excel file".getBytes(StandardCharsets.UTF_8);
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(invalidBytes);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains("firma de archivo inválida");
    }

    @Test
    @DisplayName("Exceso de entradas ZIP (> 100) devuelve IMPORT_FILE_TOO_LARGE")
    void validate_exceedsZipEntryCount_returnsTooLarge() throws IOException {
        byte[] zipBytes = createZipWithEntryCount(101);
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipBytes);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(res.errorDetail()).contains("máximo 100");
    }

    @Test
    @DisplayName("Exceso descomprimido por entrada (> 10 MiB) devuelve IMPORT_FILE_TOO_LARGE")
    void validate_exceedsSingleEntryUncompressedBytes_returnsTooLarge() throws IOException {
        // Entrada de 10 MiB + 1 KiB
        byte[] zipBytes = createZipWithSingleEntrySize(10 * 1024 * 1024L + 1024L);
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipBytes);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(res.errorDetail()).contains("10 MiB");
    }

    @Test
    @DisplayName("Exceso descomprimido acumulado (> 30 MiB) con entradas individuales válidas (<= 10 MiB) devuelve IMPORT_FILE_TOO_LARGE")
    void validate_exceedsAccumulatedUncompressedBytes_returnsTooLarge() throws IOException {
        // 4 entradas de 8 MiB cada una = 32 MiB total (cada una < 10 MiB)
        byte[] zipBytes = createZipWithAccumulatedSize(4, 8 * 1024 * 1024L);
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipBytes);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(res.errorDetail()).contains("30 MiB");
    }

    @Test
    @DisplayName("Entradas comprimidas con nombres duplicados o equivalentes devuelven IMPORT_FILE_INVALID_FORMAT")
    void validate_duplicateEntryNames_returnsInvalidFormat() throws IOException {
        byte[] zipBytes = createZipWithDuplicateEntries();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipBytes);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains("duplicadas");
    }

    @Test
    @DisplayName("Entrada con secuencia de path traversal o ruta ambigua devuelve IMPORT_FILE_INVALID_FORMAT")
    void validate_ambiguousEntryName_returnsInvalidFormat() throws IOException {
        byte[] zipTraversal = createZipWithCustomEntryName("../secret.txt");
        OoxmlZipSecurityValidator.ValidationResult resTraversal = OoxmlZipSecurityValidator.validate(zipTraversal);
        assertThat(resTraversal.isValid()).isFalse();
        assertThat(resTraversal.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");

        byte[] zipLeadingSlash = createZipWithCustomEntryName("/xl/workbook.xml");
        OoxmlZipSecurityValidator.ValidationResult resLeading = OoxmlZipSecurityValidator.validate(zipLeadingSlash);
        assertThat(resLeading.isValid()).isFalse();
        assertThat(resLeading.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
    }

    @Test
    @DisplayName("ZIP truncado que inicia con PK\\x03\\x04 devuelve IMPORT_FILE_INVALID_FORMAT")
    void validate_truncatedZipStartingWithPk_returnsInvalidFormat() throws IOException {
        byte[] truncatedZip = createTruncatedZipStartingWithPk();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(truncatedZip);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains("incompleto, corrupto o truncado");
    }

    @Test
    @DisplayName("Archivo OLE2 cifrado devuelve IMPORT_FILE_INVALID_FORMAT con mensaje de cifrado")
    void validate_ole2EncryptedFile_returnsInvalidFormatEncryptionMessage() throws IOException {
        byte[] encryptedOle2 = createOle2EncryptedFile();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(encryptedOle2);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains("protegido con contraseña o cifrado");
    }

    @Test
    @DisplayName("Archivo OLE2 binario heredado (.xls) devuelve IMPORT_FILE_INVALID_FORMAT con mensaje de formato heredado")
    void validate_ole2LegacyFile_returnsInvalidFormatLegacyMessage() throws IOException {
        byte[] legacyOle2 = createOle2LegacyFile();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(legacyOle2);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains(".xls");
    }

    @Test
    @DisplayName("ZIP válido dentro de todos los límites devuelve isValid = true")
    void validate_validZip_returnsValid() throws IOException {
        byte[] validZip = createValidZip();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(validZip);
        assertThat(res.isValid()).isTrue();
        assertThat(res.errorCode()).isNull();
        assertThat(res.errorDetail()).isNull();
    }

    @Test
    @DisplayName("Directorio vacío en ZIP se tolera limpiamente")
    void validate_emptyDirectory_isAllowed() throws IOException {
        byte[] zipWithEmptyDir = createZipWithEmptyDirectory();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipWithEmptyDir);
        assertThat(res.isValid()).isTrue();
    }

    @Test
    @DisplayName("Entrada marcada como directorio que contiene datos es rechazada con IMPORT_FILE_INVALID_FORMAT")
    void validate_directoryWithData_returnsInvalidFormat() throws IOException {
        byte[] zipWithDirData = createZipWithDirectoryContainingData();
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipWithDirData);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(res.errorDetail()).contains("directorio con contenido de datos no permitido");
    }

    @Test
    @DisplayName("Contenido excesivo (> 10 MiB) en entrada marcada como directorio es rechazado con IMPORT_FILE_TOO_LARGE")
    void validate_directoryWithExcessiveContent_returnsFileTooLarge() throws IOException {
        byte[] zipWithDirExcess = createZipWithDirectoryExcessiveData(10 * 1024 * 1024L + 1024L);
        OoxmlZipSecurityValidator.ValidationResult res = OoxmlZipSecurityValidator.validate(zipWithDirExcess);
        assertThat(res.isValid()).isFalse();
        assertThat(res.errorCode()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(res.errorDetail()).contains("10 MiB");
    }

    // =========================================================================
    // Métodos auxiliares de generación sintética acotada
    // =========================================================================

    private byte[] createZipWithEntryCount(int count) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (int i = 0; i < count; i++) {
                ZipEntry entry = new ZipEntry("entry_" + i + ".xml");
                zos.putNextEntry(entry);
                zos.write("data".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithSingleEntrySize(long uncompressedBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry = new ZipEntry("large_entry.xml");
            zos.putNextEntry(entry);
            byte[] chunk = new byte[8192];
            long written = 0;
            while (written < uncompressedBytes) {
                int toWrite = (int) Math.min(chunk.length, uncompressedBytes - written);
                zos.write(chunk, 0, toWrite);
                written += toWrite;
            }
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithAccumulatedSize(int entryCount, long entrySize) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            byte[] chunk = new byte[8192];
            for (int i = 0; i < entryCount; i++) {
                ZipEntry entry = new ZipEntry("part_" + i + ".xml");
                zos.putNextEntry(entry);
                long written = 0;
                while (written < entrySize) {
                    int toWrite = (int) Math.min(chunk.length, entrySize - written);
                    zos.write(chunk, 0, toWrite);
                    written += toWrite;
                }
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithDuplicateEntries() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry e1 = new ZipEntry("xl/workbook.xml");
            zos.putNextEntry(e1);
            zos.write("test1".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            ZipEntry e2 = new ZipEntry("xl/WORKBOOK.XML");
            zos.putNextEntry(e2);
            zos.write("test2".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithCustomEntryName(String entryName) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry = new ZipEntry(entryName);
            zos.putNextEntry(entry);
            zos.write("test".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createTruncatedZipStartingWithPk() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry = new ZipEntry("test.xml");
            zos.putNextEntry(entry);
            zos.write("payload".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        byte[] fullZip = baos.toByteArray();
        return Arrays.copyOf(fullZip, 25);
    }

    private byte[] createOle2EncryptedFile() throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            fs.createDocument(new ByteArrayInputStream(new byte[]{1, 2, 3}), "EncryptionInfo");
            fs.writeFilesystem(baos);
            return baos.toByteArray();
        }
    }

    private byte[] createOle2LegacyFile() throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            fs.createDocument(new ByteArrayInputStream(new byte[]{1, 2, 3}), "Workbook");
            fs.writeFilesystem(baos);
            return baos.toByteArray();
        }
    }

    private byte[] createValidZip() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry = new ZipEntry("[Content_Types].xml");
            zos.putNextEntry(entry);
            zos.write("<Types></Types>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithEmptyDirectory() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            // Entrada de directorio vacía
            ZipEntry dir = new ZipEntry("xl/worksheets/");
            zos.putNextEntry(dir);
            zos.closeEntry();

            // Archivo válido acompañante
            ZipEntry file = new ZipEntry("[Content_Types].xml");
            zos.putNextEntry(file);
            zos.write("<Types></Types>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithDirectoryContainingData() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            // Entrada marcada como directorio con payload de datos
            ZipEntry dir = new ZipEntry("xl/worksheets/");
            zos.putNextEntry(dir);
            zos.write("datos ilegales dentro de directorio".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private byte[] createZipWithDirectoryExcessiveData(long uncompressedBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            // Entrada de directorio con datos excesivos
            ZipEntry dir = new ZipEntry("xl/worksheets/");
            zos.putNextEntry(dir);
            byte[] chunk = new byte[8192];
            long written = 0;
            while (written < uncompressedBytes) {
                int toWrite = (int) Math.min(chunk.length, uncompressedBytes - written);
                zos.write(chunk, 0, toWrite);
                written += toWrite;
            }
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
