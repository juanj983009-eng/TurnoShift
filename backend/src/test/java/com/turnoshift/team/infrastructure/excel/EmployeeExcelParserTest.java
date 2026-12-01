package com.turnoshift.team.infrastructure.excel;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas unitarias de EmployeeExcelParser (Fase 1)")
class EmployeeExcelParserTest {

    private EmployeeExcelParser parser;

    @BeforeEach
    void setUp() {
        parser = new EmployeeExcelParser();
    }

    // =========================================================================
    // 1. Libro válido y preservación de numeración
    // =========================================================================

    @Test
    @DisplayName("Libro válido con filas útiles devuelve Success con filas inmutables y fila física exacta")
    void parse_validWorkbook_returnsSuccess() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Colaboradores");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
            createRow(sheet, 2, "EMP-002", "Ana Gomez", "ENF-GEN");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.Success success = (ExcelParseResult.Success) result;
        assertThat(success.rows()).hasSize(2);

        ParsedEmployeeRow row1 = success.rows().get(0);
        assertThat(row1.rowNumber()).isEqualTo(2); // Fila física 2
        assertThat(row1.code()).isEqualTo("EMP-001");
        assertThat(row1.displayName()).isEqualTo("Carlos Mendoza");
        assertThat(row1.positionCode()).isEqualTo("MED-URG");

        ParsedEmployeeRow row2 = success.rows().get(1);
        assertThat(row2.rowNumber()).isEqualTo(3); // Fila física 3
        assertThat(row2.code()).isEqualTo("EMP-002");
        assertThat(row2.displayName()).isEqualTo("Ana Gomez");
        assertThat(row2.positionCode()).isEqualTo("ENF-GEN");
    }

    // =========================================================================
    // 2. Cabeceras incorrectas y columnas adicionales
    // =========================================================================

    @Test
    @DisplayName("Cabeceras con nombres incorrectos devuelve IMPORT_TEMPLATE_STRUCTURE_INVALID")
    void parse_wrongHeaderNames_returnsStructureInvalid() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "cod", "nombre", "puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    @Test
    @DisplayName("Cabeceras en orden invertido devuelve IMPORT_TEMPLATE_STRUCTURE_INVALID")
    void parse_headersWrongOrder_returnsStructureInvalid() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "nombre", "codigo", "codigo_puesto");
            createRow(sheet, 1, "Carlos Mendoza", "EMP-001", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    @Test
    @DisplayName("Columna adicional en fila de cabecera devuelve IMPORT_TEMPLATE_STRUCTURE_INVALID")
    void parse_extraColumnInHeader_returnsStructureInvalid() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            Row row = sheet.createRow(0);
            row.createCell(0).setCellValue("codigo");
            row.createCell(1).setCellValue("nombre");
            row.createCell(2).setCellValue("codigo_puesto");
            row.createCell(3).setCellValue("columna_extra");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    @Test
    @DisplayName("Fila de datos con contenido en columna adicional (columna D) genera error de fila")
    void parse_extraColumnInDataRow_returnsValidationFailed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("EMP-001");
            row1.createCell(1).setCellValue("Carlos Mendoza");
            row1.createCell(2).setCellValue("MED-URG");
            row1.createCell(3).setCellValue("Dato extra no permitido");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "columna_adicional".equals(e.column()) &&
                        "EXTRA_COLUMN_NOT_ALLOWED".equals(e.code())
        );
    }

    // =========================================================================
    // 3. Archivo vacío, corrupto y formato distinto renombrado a .xlsx
    // =========================================================================

    @Test
    @DisplayName("InputStream nulo devuelve IMPORT_FILE_REQUIRED")
    void parse_nullStream_returnsFileRequired() {
        ExcelParseResult result = parser.parse(null);

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_REQUIRED");
    }

    @Test
    @DisplayName("Archivo vacío (0 bytes) devuelve IMPORT_FILE_EMPTY")
    void parse_zeroBytes_returnsFileEmpty() {
        ExcelParseResult result = parser.parse(new ByteArrayInputStream(new byte[0]));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_EMPTY");
    }

    @Test
    @DisplayName("Archivo con bytes corruptos que no es ZIP devuelve IMPORT_FILE_INVALID_FORMAT")
    void parse_corruptNonZip_returnsInvalidFormat() {
        byte[] corruptBytes = "Esto claramente no es un archivo ZIP ni Excel".getBytes(StandardCharsets.UTF_8);

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(corruptBytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
    }

    @Test
    @DisplayName("Archivo ZIP que no es paquete OOXML de hoja de cálculo devuelve IMPORT_FILE_INVALID_FORMAT")
    void parse_genericZipNotOoxml_returnsInvalidFormat() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("archivo.txt"));
            zos.write("contenido de texto plano".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(baos.toByteArray()));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
    }

    @Test
    @DisplayName("Libro con cabeceras pero sin filas útiles devuelve IMPORT_FILE_EMPTY")
    void parse_onlyHeadersNoData_returnsFileEmpty() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Vacio");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_EMPTY");
    }

    // =========================================================================
    // 4. Fórmulas, tipos de celda no admitidos y códigos con ceros iniciales
    // =========================================================================

    @Test
    @DisplayName("Celdas con fórmulas son rechazadas sin evaluar con FORMULA_NOT_ALLOWED")
    void parse_formulaCell_returnsFormulaNotAllowed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row = sheet.createRow(1);
            Cell c0 = row.createCell(0);
            c0.setCellFormula("CONCATENATE(\"EMP-\", \"01\")");
            row.createCell(1).setCellValue("Carlos Mendoza");
            row.createCell(2).setCellValue("MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "codigo".equals(e.column()) &&
                        "FORMULA_NOT_ALLOWED".equals(e.code())
        );
    }

    @Test
    @DisplayName("Celdas numéricas son rechazadas con CELL_TYPE_NOT_ALLOWED")
    void parse_numericCell_returnsCellTypeNotAllowed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(12345); // Numérico no permitido
            row.createCell(1).setCellValue("Carlos Mendoza");
            row.createCell(2).setCellValue("MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "codigo".equals(e.column()) &&
                        "CELL_TYPE_NOT_ALLOWED".equals(e.code())
        );
    }

    @Test
    @DisplayName("Celdas booleanas son rechazadas con CELL_TYPE_NOT_ALLOWED")
    void parse_booleanCell_returnsCellTypeNotAllowed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("EMP-001");
            row.createCell(1).setCellValue(true); // Booleano no permitido
            row.createCell(2).setCellValue("MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "nombre".equals(e.column()) &&
                        "CELL_TYPE_NOT_ALLOWED".equals(e.code())
        );
    }

    @Test
    @DisplayName("Códigos con ceros iniciales en celdas de texto se preservan intactos")
    void parse_leadingZeroInTextCell_preservesExactValue() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "00123", "Carlos Mendoza", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.Success success = (ExcelParseResult.Success) result;
        assertThat(success.rows().get(0).code()).isEqualTo("00123");
    }

    // =========================================================================
    // 5. Duplicados en archivo, minúsculas y límites de longitud
    // =========================================================================

    @Test
    @DisplayName("Códigos duplicados dentro del archivo reportan DUPLICATE_CODE_IN_FILE indicando la fila previa")
    void parse_duplicateCodeInFile_returnsDuplicateError() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
            createRow(sheet, 2, "EMP-001", "Otro Colaborador", "ENF-GEN"); // Duplicado de fila 2
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 3 &&
                        "codigo".equals(e.column()) &&
                        "DUPLICATE_CODE_IN_FILE".equals(e.code()) &&
                        e.detail().contains("fila 2")
        );
    }

    @Test
    @DisplayName("Códigos con minúsculas no se convierten a mayúsculas y fallan con CODE_INVALID_FORMAT")
    void parse_lowercaseCode_failsWithoutConversion() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "emp-001", "Carlos Mendoza", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "codigo".equals(e.column()) &&
                        "CODE_INVALID_FORMAT".equals(e.code())
        );
    }

    @Test
    @DisplayName("Códigos menores a 2 caracteres o mayores a 32 fallan con CODE_LENGTH_INVALID")
    void parse_codeLengthInvalid_fails() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "A", "Carlos Mendoza", "MED-URG"); // 1 char
            createRow(sheet, 2, "A".repeat(33), "Ana Gomez", "MED-URG"); // 33 chars
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e -> e.row() == 2 && "CODE_LENGTH_INVALID".equals(e.code()));
        assertThat(vf.errors()).anyMatch(e -> e.row() == 3 && "CODE_LENGTH_INVALID".equals(e.code()));
    }

    @Test
    @DisplayName("Nombres que superan los 100 caracteres fallan con NAME_LENGTH_EXCEEDED")
    void parse_nameLengthExceeded_fails() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "A".repeat(101), "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e -> e.row() == 2 && "NAME_LENGTH_EXCEEDED".equals(e.code()));
    }

    @Test
    @DisplayName("Código de puesto con minúsculas o formato inválido falla con POSITION_CODE_INVALID_FORMAT")
    void parse_invalidPositionCode_fails() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "med-urg"); // minúsculas
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "codigo_puesto".equals(e.column()) &&
                        "POSITION_CODE_INVALID_FORMAT".equals(e.code())
        );
    }

    // =========================================================================
    // 6. Límite de 500 filas admitidas y 501 rechazadas
    // =========================================================================

    @Test
    @DisplayName("Exactamente 500 filas útiles son admitidas con Success")
    void parse_500Rows_accepted() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            for (int i = 1; i <= 500; i++) {
                createRow(sheet, i, "EMP-" + i, "Colaborador " + i, "PUESTO-1");
            }
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.Success success = (ExcelParseResult.Success) result;
        assertThat(success.rows()).hasSize(500);
    }

    @Test
    @DisplayName("501 filas útiles son rechazadas globalmente con IMPORT_ROW_LIMIT_EXCEEDED sin resultados parciales")
    void parse_501Rows_rejectedGlobally() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            for (int i = 1; i <= 501; i++) {
                createRow(sheet, i, "EMP-" + i, "Colaborador " + i, "PUESTO-1");
            }
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_ROW_LIMIT_EXCEEDED");
    }

    // =========================================================================
    // 7. Filas vacías intermedias con datos válidos posteriores
    // =========================================================================

    @Test
    @DisplayName("Filas vacías intermedias se omiten conservando la fila física exacta de las filas posteriores")
    void parse_emptyRowsInterspersed_preservesPhysicalRowNumbers() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
            // Fila 2 y 3 vacías
            sheet.createRow(2);
            sheet.createRow(3);
            createRow(sheet, 4, "EMP-002", "Ana Gomez", "ENF-GEN");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.Success success = (ExcelParseResult.Success) result;
        assertThat(success.rows()).hasSize(2);

        assertThat(success.rows().get(0).rowNumber()).isEqualTo(2); // Fila física 2
        assertThat(success.rows().get(1).rowNumber()).isEqualTo(5); // Fila física 5
    }

    // =========================================================================
    // 8. Filas lejanas o límites de recorrido: rechazo, nunca truncamiento
    // =========================================================================

    @Test
    @DisplayName("Filas lejanas que superan MAX_SCANNED_ROWS son rechazadas con IMPORT_ROW_LIMIT_EXCEEDED sin truncar")
    void parse_distantRowBeyondMaxScanned_rejectedNotTruncated() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
            // Fila física 2005 (índice 2004) con datos
            createRow(sheet, 2004, "EMP-999", "Lejano", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_ROW_LIMIT_EXCEEDED");
    }

    // =========================================================================
    // 9. Hojas adicionales con contenido
    // =========================================================================

    @Test
    @DisplayName("Hojas adicionales con contenido provocan rechazo IMPORT_TEMPLATE_STRUCTURE_INVALID")
    void parse_extraSheetWithContent_rejected() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet1 = wb.createSheet("Colaboradores");
            createRow(sheet1, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet1, 1, "EMP-001", "Carlos Mendoza", "MED-URG");

            Sheet sheet2 = wb.createSheet("OtraHoja");
            Row r = sheet2.createRow(0);
            r.createCell(0).setCellValue("Dato oculto no admitido");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    @Test
    @DisplayName("Hoja adicional completamente vacía se tolera limpiamente")
    void parse_extraSheetCompletelyEmpty_tolerated() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet1 = wb.createSheet("Colaboradores");
            createRow(sheet1, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet1, 1, "EMP-001", "Carlos Mendoza", "MED-URG");

            // Hoja 2 vacía sin filas
            wb.createSheet("HojaVacia");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.Success success = (ExcelParseResult.Success) result;
        assertThat(success.rows()).hasSize(1);
    }

    // =========================================================================
    // 10. Límite de archivo y tamaño
    // =========================================================================

    @Test
    @DisplayName("Flujo de bytes que excede 2 MiB es rechazado con IMPORT_FILE_TOO_LARGE")
    void parse_streamExceeds2MiB_returnsFileTooLarge() {
        // Stream simulado de 2 MiB + 10 bytes
        InputStream bigStream = new InputStream() {
            private int bytesRead = 0;
            private final int limit = 2 * 1024 * 1024 + 10;

            @Override
            public int read() {
                if (bytesRead >= limit) return -1;
                bytesRead++;
                return 0x50; // byte arbitrario
            }
        };

        ExcelParseResult result = parser.parse(bigStream);

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_TOO_LARGE");
    }

    // =========================================================================
    // 11. Más de 50 errores con resultado acotado
    // =========================================================================

    @Test
    @DisplayName("Más de 50 errores se acotan a 50 con totalErrorsCount y hasMoreErrors = true")
    void parse_moreThan50Errors_cappedResult() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Errores");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            for (int i = 1; i <= 65; i++) {
                // Genera 65 filas, cada una con un código inválido en minúsculas
                createRow(sheet, i, "emp-" + i, "Colaborador " + i, "MED-URG");
            }
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).hasSize(50); // Acotado a 50
        assertThat(vf.totalErrorsCount()).isEqualTo(65);
        assertThat(vf.hasMoreErrors()).isTrue();
    }

    // =========================================================================
    // 12. Tipos de celdas adicionales (Fecha y Error de cálculo)
    // =========================================================================

    @Test
    @DisplayName("Celda de tipo fecha es rechazada con CELL_TYPE_NOT_ALLOWED")
    void parse_dateCell_returnsCellTypeNotAllowed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row = sheet.createRow(1);
            Cell cell0 = row.createCell(0);
            cell0.setCellValue(LocalDate.now());
            row.createCell(1).setCellValue("Carlos Mendoza");
            row.createCell(2).setCellValue("MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "codigo".equals(e.column()) &&
                        "CELL_TYPE_NOT_ALLOWED".equals(e.code())
        );
    }

    @Test
    @DisplayName("Celda con valor de error (#VALOR!, etc.) es rechazada con CELL_TYPE_NOT_ALLOWED")
    void parse_errorCell_returnsCellTypeNotAllowed() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("EMP-001");
            Cell cell1 = row.createCell(1);
            cell1.setCellErrorValue(FormulaError.VALUE.getCode());
            row.createCell(2).setCellValue("MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.ValidationFailed.class);
        ExcelParseResult.ValidationFailed vf = (ExcelParseResult.ValidationFailed) result;
        assertThat(vf.errors()).anyMatch(e ->
                e.row() == 2 &&
                        "nombre".equals(e.column()) &&
                        "CELL_TYPE_NOT_ALLOWED".equals(e.code())
        );
    }

    // =========================================================================
    // 13. Exigencia estricta de cabeceras
    // =========================================================================

    @Test
    @DisplayName("Cabecera con variación de mayúsculas ('Codigo') es rechazada estrictamente")
    void parse_headerCaseVariation_returnsStructureInvalid() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "Codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    @Test
    @DisplayName("Cabecera con espacios marginales ('codigo ') es rechazada estrictamente")
    void parse_headerWithTrailingSpaces_returnsStructureInvalid() throws IOException {
        byte[] bytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Datos");
            createRow(sheet, 0, "codigo ", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
        });

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_TEMPLATE_STRUCTURE_INVALID");
    }

    // =========================================================================
    // 14. Pruebas de integración de protecciones de seguridad
    // =========================================================================

    @Test
    @DisplayName("ZIP truncado que inicia con firma PK es rechazado con IMPORT_FILE_INVALID_FORMAT")
    void parse_truncatedZipStartingWithPk_returnsInvalidFormat() throws IOException {
        byte[] bytes = createTruncatedZipStartingWithPk();

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(error.detail()).contains("incompleto, corrupto o truncado");
    }

    @Test
    @DisplayName("Archivo con más de 100 entradas ZIP es rechazado en comprobación previa con IMPORT_FILE_TOO_LARGE")
    void parse_excessZipEntries_rejectedInPreCheck() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (int i = 0; i < 101; i++) {
                ZipEntry entry = new ZipEntry("entry_" + i + ".xml");
                zos.putNextEntry(entry);
                zos.write("test".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(baos.toByteArray()));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(error.detail()).contains("máximo 100");
    }

    @Test
    @DisplayName("Archivo con descompresión acumulada superior a 30 MiB es rechazado en comprobación previa con IMPORT_FILE_TOO_LARGE")
    void parse_excessAccumulatedUncompressedSize_rejectedInPreCheck() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            byte[] chunk = new byte[8192];
            for (int i = 0; i < 4; i++) {
                ZipEntry entry = new ZipEntry("part_" + i + ".xml");
                zos.putNextEntry(entry);
                long written = 0;
                long targetSize = 8 * 1024 * 1024L; // 8 MiB cada una
                while (written < targetSize) {
                    int toWrite = (int) Math.min(chunk.length, targetSize - written);
                    zos.write(chunk, 0, toWrite);
                    written += toWrite;
                }
                zos.closeEntry();
            }
        }

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(baos.toByteArray()));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_TOO_LARGE");
        assertThat(error.detail()).contains("30 MiB");
    }

    @Test
    @DisplayName("Libro con tipo principal macroEnabled (.xlsm) devuelve IMPORT_FILE_INVALID_FORMAT")
    void parse_macroEnabledWorkbook_returnsInvalidFormat() throws IOException {
        byte[] bytes = createMacroEnabledWorkbook();

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(error.detail()).contains("macros .xlsm");
    }

    @Test
    @DisplayName("Libro protegido con contraseña o cifrado devuelve IMPORT_FILE_INVALID_FORMAT con mensaje de cifrado")
    void parse_encryptedWorkbook_returnsInvalidFormat() throws Exception {
        byte[] bytes = createEncryptedWorkbook("SecretPass123!");

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(bytes));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(error.detail()).contains("protegido con contraseña o cifrado");
    }

    @Test
    @DisplayName("Archivo con directorio que contiene datos es rechazado globalmente sin resultados válidos")
    void parse_zipWithDirectoryContainingData_returnsGlobalErrorWithoutValidResults() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            // Entrada marcada como directorio con contenido ilegal
            ZipEntry dir = new ZipEntry("xl/worksheets/");
            zos.putNextEntry(dir);
            zos.write("payload ilegal".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        ExcelParseResult result = parser.parse(new ByteArrayInputStream(baos.toByteArray()));

        assertThat(result).isInstanceOf(ExcelParseResult.GlobalError.class);
        assertThat(result).isNotInstanceOf(ExcelParseResult.Success.class);
        ExcelParseResult.GlobalError error = (ExcelParseResult.GlobalError) result;
        assertThat(error.code()).isEqualTo("IMPORT_FILE_INVALID_FORMAT");
        assertThat(error.detail()).contains("directorio con contenido de datos no permitido");
    }

    // =========================================================================
    // Métodos auxiliares de generación reproducible de pruebas
    // =========================================================================

    private byte[] createWorkbook(Consumer<XSSFWorkbook> customizer) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            customizer.accept(wb);
            wb.write(baos);
            return baos.toByteArray();
        }
    }

    private void createRow(Sheet sheet, int rowIndex, String col0, String col1, String col2) {
        Row row = sheet.createRow(rowIndex);
        row.createCell(0).setCellValue(col0);
        row.createCell(1).setCellValue(col1);
        row.createCell(2).setCellValue(col2);
    }

    private byte[] createTruncatedZipStartingWithPk() throws IOException {
        byte[] valid = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Colaboradores");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
        });
        return Arrays.copyOf(valid, 30);
    }

    private byte[] createMacroEnabledWorkbook() throws IOException {
        byte[] plainBytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Colaboradores");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
        });

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(plainBytes));
             ZipOutputStream zos = new ZipOutputStream(baos)) {

            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                zos.putNextEntry(new ZipEntry(entry.getName()));
                if ("[Content_Types].xml".equalsIgnoreCase(entry.getName())) {
                    String contentTypesXml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    String modified = contentTypesXml.replace(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                            "application/vnd.ms-excel.sheet.macroEnabled.main+xml"
                    );
                    zos.write(modified.getBytes(StandardCharsets.UTF_8));
                } else {
                    zis.transferTo(zos);
                }
                zos.closeEntry();
                zis.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private byte[] createEncryptedWorkbook(String password) throws Exception {
        byte[] plainBytes = createWorkbook(wb -> {
            Sheet sheet = wb.createSheet("Colaboradores");
            createRow(sheet, 0, "codigo", "nombre", "codigo_puesto");
            createRow(sheet, 1, "EMP-001", "Carlos Mendoza", "MED-URG");
        });

        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            EncryptionInfo info = new EncryptionInfo(EncryptionMode.standard);
            Encryptor encryptor = info.getEncryptor();
            encryptor.confirmPassword(password);

            try (OPCPackage opc = OPCPackage.open(new ByteArrayInputStream(plainBytes))) {
                try (OutputStream os = encryptor.getDataStream(fs)) {
                    opc.save(os);
                }
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            fs.writeFilesystem(baos);
            return baos.toByteArray();
        }
    }
}
