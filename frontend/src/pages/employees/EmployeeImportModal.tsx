/**
 * TurnoShift — Employee Import Modal (Fase 5 - Documento 33)
 * Diálogo accesible para la importación atómica de colaboradores desde archivos Excel (.xlsx).
 */

import { useState, useEffect, useRef, type DragEvent, type ChangeEvent, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { employeeApi } from '../../api/employeeApi';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import type { ImportRowError } from '../../types/employee';
import { ImportErrorsTable } from './ImportErrorsTable';
import {
  IconClose,
  IconUpload,
  IconDownload,
  IconFile,
  IconAlertTriangle,
  IconRefresh
} from '../../components/common/Icons';
import teamArt from '../../assets/illustrations/headers-3d/team.png';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface EmployeeImportModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly onSuccess: (importedCount: number) => Promise<void>;
}

const MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024; // 2 MiB (2,097,152 bytes)

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function EmployeeImportModal({ isOpen, onClose, onSuccess }: EmployeeImportModalProps) {
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [isDragOver, setIsDragOver] = useState<boolean>(false);
  const [isDownloadingTemplate, setIsDownloadingTemplate] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [isConfirmed, setIsConfirmed] = useState<boolean>(false);

  // Errores
  const [fileClientError, setFileClientError] = useState<string | null>(null);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [isNetworkRetryable, setIsNetworkRetryable] = useState<boolean>(false);

  // Errores de validación estructurados del backend
  const [validationErrors, setValidationErrors] = useState<readonly ImportRowError[]>([]);
  const [totalErrorsCount, setTotalErrorsCount] = useState<number>(0);
  const [hasMoreErrors, setHasMoreErrors] = useState<boolean>(false);

  // Referencias para accesibilidad e idempotencia
  const fileInputRef = useRef<HTMLInputElement>(null);
  const activeIdempotencyKeyRef = useRef<string>(generateIdempotencyKey());
  const filePickerRef = useRef<HTMLButtonElement>(null);

  // Reiniciar estado al abrir el modal
  useEffect(() => {
    if (!isOpen) return;

    setSelectedFile(null);
    setIsDragOver(false);
    setIsDownloadingTemplate(false);
    setIsSubmitting(false);
    setIsConfirmed(false);
    setFileClientError(null);
    setGeneralError(null);
    setIsNetworkRetryable(false);
    setValidationErrors([]);
    setTotalErrorsCount(0);
    setHasMoreErrors(false);
    activeIdempotencyKeyRef.current = generateIdempotencyKey();

    const timer = setTimeout(() => {
      filePickerRef.current?.focus();
    }, 60);

    return () => clearTimeout(timer);
  }, [isOpen]);

  // Cerrar con Escape
  useEffect(() => {
    if (!isOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) {
        onClose();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, isSubmitting, onClose]);

  if (!isOpen) return null;

  // Validación local del archivo seleccionado
  const validateAndSetFile = (file: File) => {
    setFileClientError(null);
    setGeneralError(null);
    setIsNetworkRetryable(false);
    setValidationErrors([]);
    setTotalErrorsCount(0);
    setHasMoreErrors(false);
    setIsConfirmed(false);

    // Cada nuevo archivo seleccionado debe generar una clave de idempotencia distinta
    activeIdempotencyKeyRef.current = generateIdempotencyKey();

    const lowerName = file.name.toLowerCase();
    if (!lowerName.endsWith('.xlsx')) {
      setFileClientError('El archivo debe tener formato Excel (.xlsx). No se admiten archivos .xls, .csv ni .xlsm.');
      setSelectedFile(null);
      return;
    }

    if (file.size === 0) {
      setFileClientError('El archivo seleccionado está vacío (0 bytes).');
      setSelectedFile(null);
      return;
    }

    if (file.size > MAX_FILE_SIZE_BYTES) {
      setFileClientError(
        `El archivo supera el tamaño máximo permitido de 2 MiB (${formatFileSize(file.size)} seleccionados).`
      );
      setSelectedFile(null);
      return;
    }

    setSelectedFile(file);
  };

  const handleFileInputChange = (e: ChangeEvent<HTMLInputElement>) => {
    const files = e.target.files;
    if (files && files.length > 0) {
      validateAndSetFile(files[0]);
    }
    // Permite volver a seleccionar el mismo archivo si se desea reintentar desde el explorador
    e.target.value = '';
  };

  const handleDragOver = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    if (!isSubmitting) {
      setIsDragOver(true);
    }
  };

  const handleDragLeave = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    setIsDragOver(false);
  };

  const handleDrop = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    setIsDragOver(false);
    if (isSubmitting) return;

    const files = e.dataTransfer.files;
    if (files && files.length > 0) {
      validateAndSetFile(files[0]);
    }
  };

  // Descarga de plantilla oficial
  const handleDownloadTemplate = async () => {
    if (isDownloadingTemplate || isSubmitting) return;
    setIsDownloadingTemplate(true);
    setGeneralError(null);
    try {
      await employeeApi.downloadImportTemplate();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 403) {
          setGeneralError('No tienes permisos de administrador para descargar la plantilla.');
        } else if (err.isNetworkError) {
          setGeneralError('Error de conexión al descargar la plantilla. Verifica tu red.');
        } else {
          setGeneralError(err.detail || 'No fue posible descargar la plantilla oficial.');
        }
      } else {
        setGeneralError('Ocurrió un error inesperado al descargar la plantilla.');
      }
    } finally {
      setIsDownloadingTemplate(false);
    }
  };

  // Envío del lote de importación
  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!selectedFile || !isConfirmed || isSubmitting) return;

    setIsSubmitting(true);
    setGeneralError(null);
    setFileClientError(null);
    setValidationErrors([]);
    setTotalErrorsCount(0);
    setHasMoreErrors(false);

    try {
      const result = await employeeApi.importEmployees(selectedFile, activeIdempotencyKeyRef.current);
      // Éxito: cerrar modal y actualizar directorio
      await onSuccess(result.importedCount);
      onClose();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setIsNetworkRetryable(true);
          setGeneralError(
            'Error de conexión con el servidor. Se conservó la clave de operación para que puedas reintentar de forma segura.'
          );
        } else {
          // Error HTTP del servidor: regenerar clave para futuros envíos
          activeIdempotencyKeyRef.current = generateIdempotencyKey();
          setIsNetworkRetryable(false);

          if (err.code === 'IMPORT_VALIDATION_FAILED') {
            const raw = err.problem as {
              totalErrorsCount?: number;
              hasMoreErrors?: boolean;
              errors?: ImportRowError[];
            };
            const errorsList = Array.isArray(raw.errors) ? raw.errors : [];
            setValidationErrors(errorsList);
            setTotalErrorsCount(raw.totalErrorsCount ?? errorsList.length);
            setHasMoreErrors(Boolean(raw.hasMoreErrors));
            setGeneralError(
              err.detail ||
                'Se encontraron inconsistencias en los datos del archivo. Corrige los problemas indicados abajo.'
            );
          } else if (err.code === 'EMPLOYEE_LICENSE_LIMIT_REACHED') {
            setGeneralError(
              err.detail ||
                'El lote de colaboradores supera el cupo de licencias activas disponible en tu empresa.'
            );
          } else if (err.code === 'NO_ACTIVE_SITE') {
            setGeneralError(
              err.detail ||
                'La organización no cuenta con una sede activa para asociar a los colaboradores.'
            );
          } else if (err.code === 'POSITION_NOT_FOUND' || err.code === 'POSITION_INACTIVE') {
            setGeneralError(
              err.detail ||
                'Uno o más puestos de trabajo especificados en el archivo no existen o se encuentran inactivos.'
            );
          } else if (err.code === 'IMPORT_FILE_TOO_LARGE' || err.status === 413) {
            setGeneralError(
              err.detail || 'El archivo supera el límite absoluto de 2 MiB admitido por el servidor.'
            );
          } else if (err.code === 'IMPORT_FILE_INVALID_FORMAT') {
            setGeneralError(
              err.detail || 'El archivo no es un libro Excel (.xlsx) válido o se encuentra corrupto.'
            );
          } else if (err.code === 'IMPORT_TEMPLATE_STRUCTURE_INVALID') {
            setGeneralError(
              err.detail ||
                'La estructura del archivo no coincide. Las columnas deben ser exactamente: codigo, nombre y codigo_puesto.'
            );
          } else if (err.code === 'IMPORT_FILE_EMPTY') {
            setGeneralError('El archivo no contiene filas de colaboradores para importar.');
          } else if (err.code === 'IDEMPOTENCY_KEY_REUSED' || err.code === 'IDEMPOTENCY_KEY_EXPIRED') {
            setGeneralError('Conflicto con la clave de operación previa. Se generó una nueva clave para reintentar.');
          } else if (err.status === 403) {
            setGeneralError('No tienes permisos de administrador para realizar esta importación.');
          } else if (err.status === 415) {
            setGeneralError('El servidor rechazó el formato de envío. Debe enviarse como multipart/form-data.');
          } else {
            setGeneralError(
              err.detail || err.title || 'Ocurrió un error al procesar el archivo de colaboradores.'
            );
          }
        }
      } else {
        activeIdempotencyKeyRef.current = generateIdempotencyKey();
        setIsNetworkRetryable(false);
        setGeneralError('Ocurrió un error inesperado al enviar el archivo.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return createPortal(
    <ModalBackdrop tone="violet"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card modal-card--import catalog-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="employee-import-title"
        aria-describedby="employee-import-desc"
      >
        {/* Cabecera */}
        <div className="modal-header">
          <img className="catalog-dialog__art" src={teamArt} alt="" />
          <h2 id="employee-import-title" className="modal-title">
            Importar colaboradores desde Excel
          </h2>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal de importación"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form className="modal-form" onSubmit={handleSubmit} noValidate>
          <div className="modal-body">
            <input
              ref={fileInputRef}
              type="file"
              accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              hidden
              onChange={handleFileInputChange}
              disabled={isSubmitting}
            />

            <button
              ref={filePickerRef}
              type="button"
              className={`import-dropzone ${isDragOver ? 'import-dropzone--drag' : ''} ${
                fileClientError ? 'import-dropzone--error' : ''
              } ${selectedFile ? 'import-dropzone--has-file' : ''}`}
              onDragOver={handleDragOver}
              onDragLeave={handleDragLeave}
              onDrop={handleDrop}
              onClick={() => fileInputRef.current?.click()}
              disabled={isSubmitting}
              aria-describedby={selectedFile ? undefined : 'employee-import-desc'}
            >
              <span className="import-dropzone__icon" aria-hidden="true">
                {selectedFile ? <IconFile size={21} /> : <IconUpload size={21} />}
              </span>

              <span className="import-dropzone__text">
                {selectedFile ? (
                  <>
                    <strong className="import-dropzone__filename">{selectedFile.name}</strong>
                    <span className="import-dropzone__meta">{formatFileSize(selectedFile.size)}</span>
                  </>
                ) : (
                  <>
                    <strong>Seleccionar archivo Excel</strong>
                    <span className="import-dropzone__meta">.xlsx · Hasta 2 MiB · 1 a 500 filas</span>
                  </>
                )}
              </span>
              {selectedFile && <span className="import-dropzone__change">Cambiar archivo</span>}
            </button>
            <p id="employee-import-desc" className="import-drop-hint">También puedes arrastrar el archivo al área de carga.</p>

            <div className="import-template-bar">
              <div className="import-template-bar__info">
                <IconFile size={18} className="import-template-bar__icon" />
                <span className="import-template-bar__title">Plantilla de Excel</span>
              </div>
              <button
                type="button"
                className="import-template-btn"
                onClick={handleDownloadTemplate}
                disabled={isDownloadingTemplate || isSubmitting}
                aria-label="Descargar plantilla oficial de Excel"
              >
                {isDownloadingTemplate ? (
                  <><span className="spinner-sm" aria-hidden="true" /> Descargando…</>
                ) : (
                  <><IconDownload size={15} /> Descargar plantilla</>
                )}
              </button>
            </div>


            {/* Error local de selección de archivo */}
            {fileClientError && (
              <div className="employees-banner employees-banner--conflict" role="alert">
                <IconAlertTriangle size={16} />
                <span>{fileClientError}</span>
              </div>
            )}

            {/* Error General del Servidor */}
            {generalError && (
              <div className="employees-banner employees-banner--conflict" role="alert">
                <IconAlertTriangle size={16} />
                <div className="import-error-banner-content">
                  <span>{generalError}</span>
                  {isNetworkRetryable && (
                    <span className="import-error-retry-hint">
                      <IconRefresh size={13} />
                      Reintenta con el botón inferior conservando la misma operación.
                    </span>
                  )}
                </div>
              </div>
            )}

            {/* Tabla Detallada de Errores por Fila (IMPORT_VALIDATION_FAILED) */}
            <ImportErrorsTable
              errors={validationErrors}
              totalErrorsCount={totalErrorsCount}
              hasMoreErrors={hasMoreErrors}
            />

            {/* Casilla de Confirmación Previa */}
            {selectedFile && !fileClientError && (
              <div className="import-confirmation-box">
                <label className="import-confirmation-label" htmlFor="import-confirm-checkbox">
                  <input
                    id="import-confirm-checkbox"
                    type="checkbox"
                    checked={isConfirmed}
                    onChange={(e) => setIsConfirmed(e.target.checked)}
                    disabled={isSubmitting}
                  />
                  <span>Confirmo que revisé los datos del archivo y quiero importar el lote.</span>
                </label>
              </div>
            )}
            <div className="import-rule">
              <IconAlertTriangle size={15} />
              <p>Si alguna fila tiene errores, se detiene la importación completa.</p>
            </div>
            <details className="import-requirements">
              <summary>Requisitos del archivo</summary>
              <p>Usa las columnas <code>codigo</code>, <code>nombre</code> y <code>codigo_puesto</code>. Los códigos deben ser únicos y los puestos deben estar activos.</p>
              <p>Los colaboradores se asignan a la sede activa principal.</p>
            </details>
          </div>

          {/* Acciones del Modal */}
          <div className="modal-footer">
            <button
              type="button"
              className="modal-btn-cancel"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>

            <button
              type="submit"
              className="modal-btn-primary"
              disabled={!selectedFile || !isConfirmed || isSubmitting || Boolean(fileClientError)}
            >
              {isSubmitting ? (
                <>
                  <span className="spinner-sm" aria-hidden="true" />
                  <span>{isNetworkRetryable ? 'Reintentando importación...' : 'Importando archivo...'}</span>
                </>
              ) : isNetworkRetryable ? (
                <>
                  <IconRefresh size={16} />
                  <span>Reintentar importación</span>
                </>
              ) : (
                <>
                  <IconUpload size={16} />
                  <span>Importar colaboradores</span>
                </>
              )}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
