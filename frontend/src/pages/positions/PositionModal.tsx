/**
 * TurnoShift — Position Modal (Alta y Edición)
 * Modal accesible para el registro y actualización de puestos de trabajo (HU-06).
 */

import { useState, useEffect, useCallback, type FormEvent } from 'react';
import type { PositionResponse } from '../../types/position';
import type { CertificationResponse } from '../../types/certification';
import { certificationApi } from '../../api/certificationApi';
import { IconClose, IconLock, IconAward } from '../../components/common/Icons';
import positionArt from '../../assets/illustrations/headers-3d/positions.png';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

export interface PositionFormData {
  readonly code?: string;
  readonly name: string;
  readonly selectedCertificationIds?: string[];
  readonly initialCertificationIds?: string[];
  readonly expectedRequirementsLockVersion?: number;
}

interface PositionModalProps {
  readonly isOpen: boolean;
  readonly mode: 'create' | 'edit';
  readonly position: PositionResponse | null;
  readonly isSubmitting: boolean;
  readonly serverError: string | null;
  readonly codeServerError: string | null;
  readonly onClose: () => void;
  readonly onSubmit: (data: PositionFormData) => Promise<void>;
}

export function PositionModal({
  isOpen,
  mode,
  position,
  isSubmitting,
  serverError,
  codeServerError,
  onClose,
  onSubmit
}: PositionModalProps) {
  const [code, setCode] = useState<string>('');
  const [name, setName] = useState<string>('');
  const [codeClientError, setCodeClientError] = useState<string | null>(null);
  const [nameClientError, setNameClientError] = useState<string | null>(null);

  // Catálogo de certificaciones y requisitos del puesto
  const [catalogCerts, setCatalogCerts] = useState<CertificationResponse[]>([]);
  const [selectedCertIds, setSelectedCertIds] = useState<string[]>([]);
  const [initialCertIds, setInitialCertIds] = useState<string[]>([]);
  const [requirementsLockVersion, setRequirementsLockVersion] = useState<number>(0);
  const [isLoadingRequirements, setIsLoadingRequirements] = useState<boolean>(false);
  const [requirementsLoadError, setRequirementsLoadError] = useState<string | null>(null);
  const [requirementsLoaded, setRequirementsLoaded] = useState<boolean>(false);

  // Cargar catálogo de certificaciones y requisitos existentes
  const loadData = useCallback(async () => {
    setIsLoadingRequirements(true);
    setRequirementsLoadError(null);
    try {
      const certs = await certificationApi.getCertifications();
      setCatalogCerts(certs);

      if (mode === 'edit' && position) {
        setCode(position.code);
        setName(position.name);
        const reqs = await certificationApi.getPositionCertifications(position.id);
        const assignedIds = reqs.requirements.map((r) => r.certificationId);
        setSelectedCertIds(assignedIds);
        setInitialCertIds(assignedIds);
        setRequirementsLockVersion(reqs.lockVersion);
      } else {
        setCode('');
        setName('');
        setSelectedCertIds([]);
        setInitialCertIds([]);
        setRequirementsLockVersion(0);
      }
      setRequirementsLoaded(true);
    } catch {
      setRequirementsLoadError(
        'No fue posible cargar el catálogo de certificaciones ni los requisitos del puesto.'
      );
      setRequirementsLoaded(false);
    } finally {
      setIsLoadingRequirements(false);
    }
  }, [mode, position]);

  // Sincronizar datos al abrir o cambiar de modo
  useEffect(() => {
    if (!isOpen) return;

    setCodeClientError(null);
    setNameClientError(null);
    loadData();
  }, [isOpen, loadData]);

  // Cerrar al pulsar Escape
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

  const handleToggleCert = (certId: string) => {
    setSelectedCertIds((prev) =>
      prev.includes(certId) ? prev.filter((id) => id !== certId) : [...prev, certId]
    );
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    let hasError = false;
    setCodeClientError(null);
    setNameClientError(null);

    // Validación de código solo en modo creación
    if (mode === 'create') {
      if (code.length < 2 || code.length > 32) {
        setCodeClientError('El código debe tener entre 2 y 32 caracteres.');
        hasError = true;
      } else if (!/^[A-Z0-9-]+$/.test(code)) {
        setCodeClientError(
          'El código solo puede contener letras mayúsculas, dígitos y guiones (ej. CAJ-01). No se permiten minúsculas.'
        );
        hasError = true;
      }
    }

    // Validación de nombre en ambos modos
    if (name.length < 1 || name.length > 100) {
      setNameClientError('El nombre debe tener entre 1 y 100 caracteres.');
      hasError = true;
    } else if (name.trim().length === 0) {
      setNameClientError('El nombre no puede consistir únicamente en espacios en blanco.');
      hasError = true;
    }

    if (hasError) return;

    if (!requirementsLoaded || requirementsLoadError) {
      setRequirementsLoadError('Debes reintentar la carga del catálogo y requisitos antes de guardar.');
      return;
    }

    // Enviar sin modificar ni recortar silenciosamente los valores
    await onSubmit({
      code: mode === 'create' ? code : undefined,
      name,
      selectedCertificationIds: selectedCertIds,
      initialCertificationIds: initialCertIds,
      expectedRequirementsLockVersion: requirementsLockVersion
    });
  };

  const isEdit = mode === 'edit';
  const effectiveCodeError = codeServerError || codeClientError;
  const isCodeValid = isEdit || (/^[A-Z0-9-]+$/.test(code) && code.length >= 2 && code.length <= 32);
  const isNameValid = name.trim().length > 0 && name.length <= 100;
  const isFormValid = isCodeValid && isNameValid && requirementsLoaded && requirementsLoadError === null;

  return (
    <ModalBackdrop
      tone="violet"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog position-modal-card"
        role="dialog"
        aria-modal="true"
        aria-labelledby="position-modal-title"
      >
        <div className="modal-header position-modal-header">
          <div className="position-modal-header__identity">
            <img className="catalog-dialog__art" src={positionArt} alt="" />
            <h2 id="position-modal-title" className="modal-title">
              {isEdit ? `Editar puesto: ${position?.name}` : 'Nuevo puesto de trabajo'}
            </h2>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <form className="modal-form" onSubmit={handleSubmit} noValidate>
          <div className="modal-body position-modal-body">
            {/* Mensaje de error general de servidor */}
            {serverError && (
              <div className="config-banner config-banner--conflict" role="alert">
                <span className="config-banner__left">{serverError}</span>
              </div>
            )}

            <div className="position-modal__row">
              {/* Campo Código */}
              <div className="config-field position-modal-field">
                <div className="config-field__header">
                  <label htmlFor="position-code-input" className="config-field__label">
                    Código del puesto
                  </label>
                  {isEdit && (
                    <span className="config-badge config-badge--lock">
                      <IconLock size={12} />
                      <span>Inmutable</span>
                    </span>
                  )}
                </div>

                {isEdit ? (
                  <input
                    id="position-code-input"
                    type="text"
                    className="config-field__input config-field__input--disabled"
                    value={code}
                    readOnly
                    disabled
                  />
                ) : (
                  <input
                    id="position-code-input"
                    type="text"
                    className={`config-field__input ${effectiveCodeError ? 'config-field__input--error' : ''}`}
                    value={code}
                    onChange={(e) => {
                      setCode(e.target.value);
                      if (codeClientError) setCodeClientError(null);
                    }}
                    placeholder="Ej. CAJ-01"
                    maxLength={32}
                    disabled={isSubmitting}
                    aria-invalid={effectiveCodeError ? 'true' : 'false'}
                    aria-describedby={effectiveCodeError ? 'code-error' : 'code-helper'}
                    autoFocus
                  />
                )}

                <p id="code-helper" className="config-field__helper" style={{ margin: 0 }}>
                  {isEdit
                    ? 'Código inmutable tras la creación.'
                    : '2–32 caracteres: mayúsculas, números y guiones'}
                </p>

                {effectiveCodeError && (
                  <p id="code-error" className="config-field__error" role="alert" style={{ margin: 0 }}>
                    {effectiveCodeError}
                  </p>
                )}
              </div>

              {/* Campo Nombre */}
              <div className="config-field position-modal-field">
                <div className="config-field__header">
                  <label htmlFor="position-name-input" className="config-field__label">
                    Nombre del puesto
                  </label>
                </div>

                <input
                  id="position-name-input"
                  type="text"
                  className={`config-field__input ${nameClientError ? 'config-field__input--error' : ''}`}
                  value={name}
                  onChange={(e) => {
                    setName(e.target.value);
                    if (nameClientError) setNameClientError(null);
                  }}
                  placeholder="Ej. Cajero principal"
                  maxLength={100}
                  disabled={isSubmitting}
                  aria-invalid={nameClientError ? 'true' : 'false'}
                  aria-describedby={nameClientError ? 'name-error' : undefined}
                  autoFocus={isEdit}
                />

                {nameClientError && (
                  <p id="name-error" className="config-field__error" role="alert" style={{ margin: 0 }}>
                    {nameClientError}
                  </p>
                )}
              </div>
            </div>

            {/* Certificaciones */}
            <div className="position-cert-section">
              <div className="position-cert-section__header">
                <label className="config-field__label position-cert-section__title">
                  <IconAward size={15} />
                  <span>Certificaciones</span>
                </label>
                <p className="position-cert-section__rule">
                  Las certificaciones seleccionadas deben estar vigentes durante todo el turno
                </p>
              </div>

              {isLoadingRequirements ? (
                <p className="position-cert-empty">Cargando certificaciones...</p>
              ) : requirementsLoadError ? (
                <div className="position-cert-error" role="alert">
                  <span>{requirementsLoadError}</span>
                  <button
                    type="button"
                    className="positions-btn-secondary position-cert-retry"
                    onClick={loadData}
                  >
                    Reintentar carga
                  </button>
                </div>
              ) : catalogCerts.length === 0 ? (
                <p className="position-cert-empty">No hay certificaciones registradas</p>
              ) : (
                <div
                  className="position-cert-list"
                  role="group"
                  aria-label="Seleccionar certificaciones obligatorias para el puesto"
                >
                  {catalogCerts.map((cert) => {
                    const isSelected = selectedCertIds.includes(cert.id);
                    const isInactive = !cert.isActive;
                    const isDisabled = isInactive && !isSelected;

                    return (
                      <label
                        key={cert.id}
                        className={`position-cert-item ${isSelected ? 'position-cert-item--selected' : ''} ${isDisabled ? 'position-cert-item--disabled' : ''}`}
                      >
                        <input
                          type="checkbox"
                          checked={isSelected}
                          disabled={isDisabled || isSubmitting}
                          onChange={() => handleToggleCert(cert.id)}
                        />
                        <span className="position-cert-item__label">
                          <strong>{cert.name}</strong>
                          <span className="position-cert-item__code">{cert.code}</span>
                          {isInactive && (
                            <span className={`position-cert-item__badge ${isSelected ? 'position-cert-item__badge--warn' : ''}`}>
                              {isSelected ? 'Inactiva · conservada' : 'Inactiva'}
                            </span>
                          )}
                        </span>
                      </label>
                    );
                  })}
                </div>
              )}
            </div>
          </div>

          <div className="modal-footer position-modal-footer">
            <button
              type="button"
              className="modal-btn-cancel position-modal__btn"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="modal-btn-primary position-modal__btn"
              disabled={isSubmitting || isLoadingRequirements || !isFormValid}
              title={requirementsLoadError ? 'Reintenta la carga del catálogo antes de guardar' : undefined}
            >
              {isSubmitting ? (
                <>
                  <span className="config-btn-spinner" aria-hidden="true" />
                  <span>{isEdit ? 'Guardando…' : 'Creando…'}</span>
                </>
              ) : (
                <span>{isEdit ? 'Guardar cambios' : 'Crear puesto'}</span>
              )}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
