package com.turnoshift.team.infrastructure.excel;

import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackageRelationshipCollection;
import org.apache.poi.openxml4j.opc.PackageRelationshipTypes;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Componente de infraestructura para la lectura y validación sintáctica segura de archivos Excel (.xlsx).
 *
 * Invariantes de seguridad y arquitectura:
 * - Sin dependencias de JDBC, persistencia, Spring Security ni estado de sesión.
 * - Validación multinivel de formato: magic bytes, contenedor ZIP y paquete OOXML estándar.
 * - Rechazo estricto de libros cifrados, macros (.xlsm), plantillas y fórmulas sin evaluarlas.
 * - Exigencia de celdas de tipo texto para todos los campos a importar.
 * - Protección inmutable contra Zip Bombs y descompresión desmedida.
 * - Límites absolutos: 2 MiB, 500 registros útiles y 2000 filas físicas de recorrido máximo.
 * - Rechazo global sin resultados parciales ante cualquier exceso de límites.
 * - Cero eco de datos personales en errores y registros.
 */
@Component
public class EmployeeExcelParser {

    public static final int MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024; // 2 MiB
    public static final int MAX_USEFUL_ROWS = 500;
    public static final int MAX_SCANNED_ROWS = 2000;
    public static final int MAX_ERRORS_RETURNED = 50;
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 30 * 1024 * 1024L; // 30 MiB

    public static final String HEADER_CODE = "codigo";
    public static final String HEADER_NAME = "nombre";
    public static final String HEADER_POSITION = "codigo_puesto";

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9-]+$");
    private static final int CODE_MIN_LENGTH = 2;
    private static final int CODE_MAX_LENGTH = 32;

    private static final int NAME_MIN_LENGTH = 1;
    private static final int NAME_MAX_LENGTH = 100;

    private static final int POSITION_CODE_MIN_LENGTH = 2;
    private static final int POSITION_CODE_MAX_LENGTH = 32;

    static {
        // Configuración global estable e inmutable de Apache POI para mitigar Zip Bombs
        ZipSecureFile.setMinInflateRatio(0.01);            // Ratio mínimo de compresión seguro (1%)
        ZipSecureFile.setMaxEntrySize(10 * 1024 * 1024L);  // Máximo 10 MiB por entrada XML individual
        ZipSecureFile.setMaxFileCount(100L);               // Máximo 100 entradas en el archivo ZIP
        ZipSecureFile.setMaxTextSize(10 * 1024 * 1024L);   // Máximo 10 MiB de texto por entrada
    }

    /**
     * Analiza y valida sintácticamente el flujo del archivo Excel suministrado.
     *
     * @param inputStream Flujo de entrada con los bytes del archivo.
     * @return {@link ExcelParseResult} con el resultado sellado de la operación.
     */
    public ExcelParseResult parse(InputStream inputStream) {
        if (inputStream == null) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_REQUIRED",
                    "El archivo a importar es obligatorio."
            );
        }

        byte[] bytes;
        try {
            bytes = readBoundedStream(inputStream, MAX_FILE_SIZE_BYTES);
        } catch (FileSizeLimitExceededException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_TOO_LARGE",
                    "El archivo excede el tamaño máximo permitido de 2 MiB."
            );
        } catch (IOException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "No fue posible leer el archivo suministrado."
            );
        }

        if (bytes.length == 0) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_EMPTY",
                    "El archivo suministrado está vacío."
            );
        }

        // Validación de seguridad previa en streaming antes de materializar el paquete en OPCPackage / XSSFWorkbook
        OoxmlZipSecurityValidator.ValidationResult securityResult = OoxmlZipSecurityValidator.validate(bytes);
        if (!securityResult.isValid()) {
            return new ExcelParseResult.GlobalError(
                    securityResult.errorCode(),
                    securityResult.errorDetail()
            );
        }

        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             OPCPackage opcPackage = OPCPackage.open(bais)) {

            // Validar límite total de contenido descomprimido en el contenedor (defensa en profundidad)
            long totalUncompressedSize = 0;
            for (PackagePart part : opcPackage.getParts()) {
                long partSize = part.getSize();
                if (partSize > 0) {
                    totalUncompressedSize += partSize;
                }
                if (totalUncompressedSize > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                    return new ExcelParseResult.GlobalError(
                            "IMPORT_FILE_TOO_LARGE",
                            "El contenido descomprimido del archivo excede el límite máximo de seguridad permitido."
                    );
                }
            }

            // Validar relación principal de documento OOXML
            PackageRelationshipCollection coreRels =
                    opcPackage.getRelationshipsByType(PackageRelationshipTypes.CORE_DOCUMENT);
            if (coreRels.isEmpty()) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_FILE_INVALID_FORMAT",
                        "El archivo no contiene un documento principal de hoja de cálculo OOXML."
                );
            }

            PackageRelationship coreRel = coreRels.getRelationship(0);
            PackagePart corePart = opcPackage.getPart(coreRel);
            if (corePart == null) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_FILE_INVALID_FORMAT",
                        "El paquete OOXML no contiene la parte principal del libro de cálculo."
                );
            }

            String contentType = corePart.getContentType();
            if (!XSSFRelation.WORKBOOK.getContentType().equalsIgnoreCase(contentType)) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_FILE_INVALID_FORMAT",
                        "Tipo de libro no admitido. Solo se admiten archivos .xlsx estándar (no se admiten macros .xlsm ni plantillas)."
                );
            }

            try (XSSFWorkbook workbook = new XSSFWorkbook(opcPackage)) {
                return parseWorkbook(workbook);
            }

        } catch (EncryptedDocumentException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo está protegido con contraseña o cifrado y no puede ser procesado."
            );
        } catch (NotOfficeXmlFileException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo no corresponde a un libro de cálculo OpenXML (.xlsx) válido."
            );
        } catch (OpenXML4JException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo está corrupto o no cumple con el formato .xlsx esperado."
            );
        } catch (POIXMLException e) {
            if (e.getCause() instanceof EncryptedDocumentException) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_FILE_INVALID_FORMAT",
                        "El archivo está protegido con contraseña o cifrado y no puede ser procesado."
                );
            }
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "El archivo está corrupto o no cumple con la estructura XML esperada."
            );
        } catch (IOException e) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_INVALID_FORMAT",
                    "Error de lectura al procesar el libro de cálculo."
            );
        }
    }

    private ExcelParseResult parseWorkbook(XSSFWorkbook workbook) {
        int numberOfSheets = workbook.getNumberOfSheets();
        if (numberOfSheets == 0) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_TEMPLATE_STRUCTURE_INVALID",
                    "El libro de cálculo no contiene ninguna hoja."
            );
        }

        // Rechazar si existen hojas adicionales con contenido
        for (int i = 1; i < numberOfSheets; i++) {
            Sheet extraSheet = workbook.getSheetAt(i);
            if (sheetHasAnyContent(extraSheet)) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_TEMPLATE_STRUCTURE_INVALID",
                        "El archivo no debe contener hojas adicionales con datos. Elimine o vacíe las hojas adicionales."
                );
            }
        }

        Sheet sheet = workbook.getSheetAt(0);
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_TEMPLATE_STRUCTURE_INVALID",
                    "La primera hoja no contiene la fila de cabeceras requerida."
            );
        }

        // Validar cabeceras exactas en columnas A, B y C (estricto: minúsculas exactas sin espacios)
        String h0 = getCellExactString(headerRow.getCell(0));
        String h1 = getCellExactString(headerRow.getCell(1));
        String h2 = getCellExactString(headerRow.getCell(2));

        if (!HEADER_CODE.equals(h0) ||
                !HEADER_NAME.equals(h1) ||
                !HEADER_POSITION.equals(h2)) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_TEMPLATE_STRUCTURE_INVALID",
                    "Las cabeceras deben ser exactamente 'codigo', 'nombre', 'codigo_puesto' en minúsculas y sin espacios en las columnas A, B y C."
            );
        }

        // Validar que no existan columnas adicionales en la fila de cabeceras
        int lastHeaderCell = headerRow.getLastCellNum();
        if (lastHeaderCell > 3) {
            for (int c = 3; c < lastHeaderCell; c++) {
                Cell cell = headerRow.getCell(c);
                if (!isCellBlank(cell)) {
                    return new ExcelParseResult.GlobalError(
                            "IMPORT_TEMPLATE_STRUCTURE_INVALID",
                            "El archivo contiene columnas adicionales no admitidas a partir de la columna D."
                    );
                }
            }
        }

        List<ParsedEmployeeRow> validRows = new ArrayList<>();
        List<ImportRowError> errorList = new ArrayList<>();
        int[] totalErrorsCounter = new int[1];
        Map<String, Integer> seenCodes = new HashMap<>();
        int usefulRowsCount = 0;
        int scannedRowsCount = 0;

        for (Row row : sheet) {
            if (row.getRowNum() == 0) {
                continue; // Saltar cabecera
            }

            scannedRowsCount++;
            int physicalRow = row.getRowNum() + 1;

            // Protección de recorrido: si se superan las filas físicas máximas de recorrido
            if (physicalRow > MAX_SCANNED_ROWS || scannedRowsCount > MAX_SCANNED_ROWS) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_ROW_LIMIT_EXCEEDED",
                        "El archivo excede el límite máximo de filas de recorrido (" + MAX_SCANNED_ROWS + ")."
                );
            }

            if (isRowBlank(row)) {
                // Omitir fila vacía sin perder la numeración física de las demás
                continue;
            }

            usefulRowsCount++;
            if (usefulRowsCount > MAX_USEFUL_ROWS) {
                return new ExcelParseResult.GlobalError(
                        "IMPORT_ROW_LIMIT_EXCEEDED",
                        "El archivo excede el límite máximo permitido de " + MAX_USEFUL_ROWS + " registros útiles."
                );
            }

            // Validar columnas adicionales en la fila de datos
            boolean hasExtraContent = false;
            int lastCell = row.getLastCellNum();
            if (lastCell > 3) {
                for (int c = 3; c < lastCell; c++) {
                    Cell extraCell = row.getCell(c);
                    if (!isCellBlank(extraCell)) {
                        hasExtraContent = true;
                        break;
                    }
                }
            }
            if (hasExtraContent) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        physicalRow,
                        "columna_adicional",
                        "EXTRA_COLUMN_NOT_ALLOWED",
                        "La fila contiene datos en columnas adicionales no admitidas a partir de la columna D."
                ));
            }

            // 1. Validar columna 0 (codigo)
            String validatedCode = validateCodeCell(row.getCell(0), physicalRow, errorList, totalErrorsCounter, seenCodes);

            // 2. Validar columna 1 (nombre)
            String validatedName = validateNameCell(row.getCell(1), physicalRow, errorList, totalErrorsCounter);

            // 3. Validar columna 2 (codigo_puesto)
            String validatedPositionCode = validatePositionCodeCell(row.getCell(2), physicalRow, errorList, totalErrorsCounter);

            if (!hasExtraContent && validatedCode != null && validatedName != null && validatedPositionCode != null) {
                validRows.add(new ParsedEmployeeRow(physicalRow, validatedCode, validatedName, validatedPositionCode));
            }
        }

        if (usefulRowsCount == 0) {
            return new ExcelParseResult.GlobalError(
                    "IMPORT_FILE_EMPTY",
                    "El archivo no contiene registros útiles de colaboradores para importar."
            );
        }

        if (totalErrorsCounter[0] > 0) {
            boolean hasMore = totalErrorsCounter[0] > MAX_ERRORS_RETURNED;
            return new ExcelParseResult.ValidationFailed(
                    errorList,
                    totalErrorsCounter[0],
                    hasMore
            );
        }

        return new ExcelParseResult.Success(validRows);
    }

    private String validateCodeCell(
            Cell cell,
            int physicalRow,
            List<ImportRowError> errorList,
            int[] totalErrorsCounter,
            Map<String, Integer> seenCodes
    ) {
        if (cell == null || isCellBlank(cell)) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "FIELD_REQUIRED", "El código del colaborador es obligatorio."
            ));
            return null;
        }

        if (cell.getCellType() == CellType.FORMULA) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "FORMULA_NOT_ALLOWED", "No se permiten fórmulas en el código del colaborador."
            ));
            return null;
        }

        if (cell.getCellType() != CellType.STRING) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "CELL_TYPE_NOT_ALLOWED", "El código debe tener formato de texto. No se admiten números, fechas, booleanos ni valores de error."
            ));
            return null;
        }

        String raw = cell.getStringCellValue();
        String trimmed = raw != null ? raw.trim() : "";

        if (trimmed.isEmpty()) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "FIELD_REQUIRED", "El código del colaborador es obligatorio."
            ));
            return null;
        }

        if (trimmed.length() < CODE_MIN_LENGTH || trimmed.length() > CODE_MAX_LENGTH) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "CODE_LENGTH_INVALID", "El código debe tener entre 2 y 32 caracteres."
            ));
            return null;
        }

        if (!CODE_PATTERN.matcher(trimmed).matches()) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "CODE_INVALID_FORMAT", "El código solo puede contener letras mayúsculas, dígitos y guiones (sin minúsculas ni espacios)."
            ));
            return null;
        }

        if (seenCodes.containsKey(trimmed)) {
            int previousRow = seenCodes.get(trimmed);
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo", "DUPLICATE_CODE_IN_FILE", "El código está duplicado dentro del archivo (coincide con la fila " + previousRow + ")."
            ));
            return null;
        }

        seenCodes.put(trimmed, physicalRow);
        return trimmed;
    }

    private String validateNameCell(
            Cell cell,
            int physicalRow,
            List<ImportRowError> errorList,
            int[] totalErrorsCounter
    ) {
        if (cell == null || isCellBlank(cell)) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "nombre", "FIELD_REQUIRED", "El nombre del colaborador es obligatorio."
            ));
            return null;
        }

        if (cell.getCellType() == CellType.FORMULA) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "nombre", "FORMULA_NOT_ALLOWED", "No se permiten fórmulas en el nombre del colaborador."
            ));
            return null;
        }

        if (cell.getCellType() != CellType.STRING) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "nombre", "CELL_TYPE_NOT_ALLOWED", "El nombre debe tener formato de texto. No se admiten números, fechas, booleanos ni valores de error."
            ));
            return null;
        }

        String raw = cell.getStringCellValue();
        String trimmed = raw != null ? raw.trim() : "";

        if (trimmed.isEmpty()) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "nombre", "FIELD_REQUIRED", "El nombre del colaborador es obligatorio."
            ));
            return null;
        }

        if (trimmed.length() > NAME_MAX_LENGTH) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "nombre", "NAME_LENGTH_EXCEEDED", "El nombre no puede superar los 100 caracteres."
            ));
            return null;
        }

        return trimmed;
    }

    private String validatePositionCodeCell(
            Cell cell,
            int physicalRow,
            List<ImportRowError> errorList,
            int[] totalErrorsCounter
    ) {
        if (cell == null || isCellBlank(cell)) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo_puesto", "FIELD_REQUIRED", "El código de puesto es obligatorio."
            ));
            return null;
        }

        if (cell.getCellType() == CellType.FORMULA) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo_puesto", "FORMULA_NOT_ALLOWED", "No se permiten fórmulas en el código de puesto."
            ));
            return null;
        }

        if (cell.getCellType() != CellType.STRING) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo_puesto", "CELL_TYPE_NOT_ALLOWED", "El código de puesto debe tener formato de texto. No se admiten números, fechas, booleanos ni valores de error."
            ));
            return null;
        }

        String raw = cell.getStringCellValue();
        String trimmed = raw != null ? raw.trim() : "";

        if (trimmed.isEmpty()) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow, "codigo_puesto", "FIELD_REQUIRED", "El código de puesto es obligatorio."
            ));
            return null;
        }

        if (trimmed.length() < POSITION_CODE_MIN_LENGTH ||
                trimmed.length() > POSITION_CODE_MAX_LENGTH ||
                !CODE_PATTERN.matcher(trimmed).matches()) {
            addError(errorList, totalErrorsCounter, new ImportRowError(
                    physicalRow,
                    "codigo_puesto",
                    "POSITION_CODE_INVALID_FORMAT",
                    "El código de puesto debe tener entre 2 y 32 caracteres y contener solo mayúsculas, dígitos y guiones."
            ));
            return null;
        }

        return trimmed;
    }

    private void addError(List<ImportRowError> errorList, int[] totalErrorsCounter, ImportRowError error) {
        totalErrorsCounter[0]++;
        if (errorList.size() < MAX_ERRORS_RETURNED) {
            errorList.add(error);
        }
    }

    private boolean isCellBlank(Cell cell) {
        if (cell == null) {
            return true;
        }
        if (cell.getCellType() == CellType.BLANK) {
            return true;
        }
        if (cell.getCellType() == CellType.STRING) {
            String val = cell.getStringCellValue();
            return val == null || val.trim().isEmpty();
        }
        return false;
    }

    private boolean isRowBlank(Row row) {
        if (row == null) {
            return true;
        }
        short firstCell = row.getFirstCellNum();
        short lastCell = row.getLastCellNum();
        if (firstCell < 0 || lastCell <= 0) {
            return true;
        }
        for (int c = firstCell; c < lastCell; c++) {
            Cell cell = row.getCell(c);
            if (!isCellBlank(cell)) {
                return false;
            }
        }
        return true;
    }

    private boolean sheetHasAnyContent(Sheet sheet) {
        if (sheet == null) {
            return false;
        }
        for (Row row : sheet) {
            if (!isRowBlank(row)) {
                return true;
            }
        }
        return false;
    }

    private String getCellExactString(Cell cell) {
        if (cell == null || cell.getCellType() != CellType.STRING) {
            return null;
        }
        return cell.getStringCellValue();
    }

    private String getCellStringValue(Cell cell) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.STRING) {
            return cell.getStringCellValue() != null ? cell.getStringCellValue().trim() : null;
        }
        return null;
    }

    private byte[] readBoundedStream(InputStream in, int maxBytes) throws IOException, FileSizeLimitExceededException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int totalRead = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            totalRead += read;
            if (totalRead > maxBytes) {
                throw new FileSizeLimitExceededException();
            }
            baos.write(buffer, 0, read);
        }
        return baos.toByteArray();
    }

    private static class FileSizeLimitExceededException extends Exception {}
}
