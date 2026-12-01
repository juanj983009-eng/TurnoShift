/**
 * TurnoShift — Certifications Catalog Modal
 * Gestión y consulta del catálogo corporativo de certificaciones (Documento 38 - Entrega 2.5).
 * Accesible para ADMINISTRADOR (alta, edición, activación/desactivación)
 * y SUPERVISOR (consulta).
 */

import { useState, useEffect, useRef, useCallback, useMemo, type FormEvent } from 'react';
import { certificationApi } from '../../api/certificationApi';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import type {
  CertificationResponse,
  ComplianceImpact
} from '../../types/certification';
import {
  IconClose,
  IconPlus,
  IconEdit,
  IconCheck,
  IconAlertTriangle,
  IconRefresh,
  IconSearch,
  IconLock
} from '../../components/common/Icons';
import positionArt from '../../assets/illustrations/headers-3d/positions.png';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface CertificationsCatalogModalProps {
  readonly isOpen: boolean;
  readonly isAdmin: boolean;
  readonly onClose: () => void;
  readonly onImpactDetected?: (impact: ComplianceImpact) => void;
}

type FormMode = 'list' | 'create' | 'edit';

export function CertificationsCatalogModal({
  isOpen,
  isAdmin,
  onClose,
  onImpactDetected
}: CertificationsCatalogModalProps) {
  const [certifications, setCertifications] = useState<CertificationResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState<string>('');

  // Modo de formulario: listado principal, alta o edición
  const [formMode, setFormMode] = useState<FormMode>('list');
  const [selectedCert, setSelectedCert] = useState<CertificationResponse | null>(null);

  // Campos de formulario
  const [code, setCode] = useState<string>('');
  const [name, setName] = useState<string>('');
  const [description, setDescription] = useState<string>('');
  const [formClientError, setFormClientError] = useState<string | null>(null);
  const [formServerError, setFormServerError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [successBanner, setSuccessBanner] = useState<string | null>(null);
  const [conflictBanner, setConflictBanner] = useState<string | null>(null);

  // Idempotencia conservada en fallos de red
  const pendingMutationKeyRef = useRef<string | null>(null);

  // Carga de certificaciones
  const loadCertifications = useCallback(async () => {
    setIsLoading(true);
    setLoadError(null);
    try {
      const data = await certificationApi.getCertifications();
      setCertifications(data);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setLoadError(err.detail || err.title || 'Error al cargar certificaciones.');
      } else {
        setLoadError('Error de conexión al cargar el catálogo.');
      }
    } finally {
      setIsLoading(false);
    }
  }, []);

  useEffect(() => {
    if (isOpen) {
      loadCertifications();
      setFormMode('list');
      setSelectedCert(null);
      setSuccessBanner(null);
      setConflictBanner(null);
      setFormServerError(null);
      setFormClientError(null);
      pendingMutationKeyRef.current = null;
    }
  }, [isOpen, loadCertifications]);

  // Tecla Escape para cerrar (cuando no se esté guardando)
  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) {
        if (formMode !== 'list') {
          setFormMode('list');
          setSelectedCert(null);
          setFormServerError(null);
          setFormClientError(null);
        } else {
          onClose();
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, formMode, isSubmitting, onClose]);

  // Filtrado reactivo de búsqueda
  const filteredCerts = useMemo(() => {
    if (!searchQuery.trim()) return certifications;
    const q = searchQuery.toLowerCase();
    return certifications.filter(
      (c) =>
        c.code.toLowerCase().includes(q) ||
        c.name.toLowerCase().includes(q) ||
        (c.description && c.description.toLowerCase().includes(q))
    );
  }, [certifications, searchQuery]);

  if (!isOpen) return null;

  // Apertura de alta
  const handleStartCreate = () => {
    if (!isAdmin) return;
    setCode('');
    setName('');
    setDescription('');
    setSelectedCert(null);
    setFormClientError(null);
    setFormServerError(null);
    pendingMutationKeyRef.current = null;
    setFormMode('create');
  };

  // Apertura de edición
  const handleStartEdit = (cert: CertificationResponse) => {
    if (!isAdmin) return;
    setCode(cert.code);
    setName(cert.name);
    setDescription(cert.description || '');
    setSelectedCert(cert);
    setFormClientError(null);
    setFormServerError(null);
    pendingMutationKeyRef.current = null;
    setFormMode('edit');
  };

  // Guardar formulario (Crear o Editar)
  const handleSaveForm = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || isSubmitting) return;

    setFormClientError(null);
    setFormServerError(null);

    // Validación cliente
    if (formMode === 'create') {
      if (code.length < 2 || code.length > 32) {
        setFormClientError('El código debe tener entre 2 y 32 caracteres.');
        return;
      }
      if (!/^[A-Z0-9-]+$/.test(code)) {
        setFormClientError('El código solo puede contener mayúsculas, números y guiones (ej. RCP-BASICA).');
        return;
      }
    }

    if (!name.trim() || name.length > 100) {
      setFormClientError('El nombre debe tener entre 1 y 100 caracteres y no consistir únicamente de espacios.');
      return;
    }

    if (description && description.length > 500) {
      setFormClientError('La descripción no puede superar los 500 caracteres.');
      return;
    }

    setIsSubmitting(true);
    const key = pendingMutationKeyRef.current || generateIdempotencyKey();
    pendingMutationKeyRef.current = key;

    try {
      if (formMode === 'create') {
        const created = await certificationApi.createCertification(
          {
            code: code.trim(),
            name: name.trim(),
            description: description.trim() ? description.trim() : null
          },
          key
        );
        pendingMutationKeyRef.current = null;
        setCertifications((prev) => [created, ...prev]);
        setSuccessBanner(`Certificación "${created.code}" creada exitosamente.`);
        setFormMode('list');
      } else if (formMode === 'edit' && selectedCert) {
        const updated = await certificationApi.updateCertification(
          selectedCert.id,
          {
            name: name.trim(),
            description: description.trim() ? description.trim() : null,
            expectedLockVersion: selectedCert.lockVersion
          },
          key
        );
        pendingMutationKeyRef.current = null;
        setCertifications((prev) =>
          prev.map((c) => (c.id === updated.id ? updated : c))
        );
        setSuccessBanner(`Certificación "${updated.code}" actualizada exitosamente.`);
        setFormMode('list');
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setFormServerError('Error de conexión. Se conservó la clave de operación para que puedas reintentar de forma segura.');
        } else {
          pendingMutationKeyRef.current = null;
          if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
            setConflictBanner('La certificación fue modificada por otro usuario. Recargando el catálogo...');
            await loadCertifications();
            setFormMode('list');
          } else {
            setFormServerError(err.detail || err.title || 'Error al procesar la certificación.');
          }
        }
      } else {
        pendingMutationKeyRef.current = null;
        setFormServerError('Error inesperado al guardar.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Conmutación de estado Activo/Inactivo
  const handleToggleStatus = async (cert: CertificationResponse) => {
    if (!isAdmin || isSubmitting) return;

    const newStatus = cert.active ? 'INACTIVE' : 'ACTIVE';
    const actionWord = cert.active ? 'desactivar' : 'activar';
    const confirmMessage = cert.active
      ? `¿Deseas desactivar la certificación "${cert.code}"? Los puestos que ya la exigen conservarán el requisito visible, pero no podrá ser asignada como nuevo requisito.`
      : `¿Deseas activar la certificación "${cert.code}"?`;

    if (!window.confirm(confirmMessage)) return;

    setIsSubmitting(true);
    setConflictBanner(null);
    setSuccessBanner(null);

    const key = generateIdempotencyKey();

    try {
      const updated = await certificationApi.changeCertificationStatus(
        cert.id,
        {
          status: newStatus,
          expectedLockVersion: cert.lockVersion
        },
        key
      );

      setCertifications((prev) =>
        prev.map((c) => (c.id === updated.id ? updated : c))
      );
      setSuccessBanner(
        `Certificación "${updated.code}" ${updated.active ? 'activada' : 'desactivada'} correctamente.`
      );

      // Si causó impacto en turnos publicados vigentes
      if (updated.complianceImpact && updated.complianceImpact.hasAffectedPublishedShifts) {
        if (onImpactDetected) {
          onImpactDetected(updated.complianceImpact);
        }
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
          setConflictBanner(
            'El estado de la certificación fue modificado concurrentemente por otra sesión. Recargando datos...'
          );
          await loadCertifications();
        } else {
          setConflictBanner(err.detail || `Error al ${actionWord} la certificación.`);
        }
      } else {
        setConflictBanner(`Error inesperado al ${actionWord}.`);
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <ModalBackdrop
      tone="blue"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog cert-catalog-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="cert-catalog-modal-title"
      >
        {/* Cabecera del Modal */}
        <div className="modal-header cert-catalog-header">
          <div className="cert-catalog-header__identity">
            <img className="catalog-dialog__art" src={positionArt} alt="" />
            <div>
              <h2 id="cert-catalog-modal-title" className="modal-title">
                Catálogo de certificaciones y habilitaciones
              </h2>
              <p className="cert-catalog-header__subtitle">
                Certificaciones que pueden exigirse por puesto
              </p>
            </div>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar catálogo"
          >
            <IconClose size={18} />
          </button>
        </div>

        {/* Cuerpo del Modal */}
        <div className="modal-body cert-catalog-body">
          {/* Mensajes de feedback */}
          {successBanner && (
            <div className="config-banner config-banner--success" role="status" style={{ marginBottom: '1rem' }}>
              <IconCheck size={16} />
              <span>{successBanner}</span>
            </div>
          )}

          {conflictBanner && (
            <div className="config-banner config-banner--conflict" role="alert" style={{ marginBottom: '1rem' }}>
              <IconAlertTriangle size={16} />
              <span>{conflictBanner}</span>
            </div>
          )}

          {!isAdmin && (
            <div className="positions-notice-banner" role="status" style={{ marginBottom: '1rem' }}>
              <span>
                <strong>Modo consulta:</strong> Tienes permisos de visualización del catálogo corporativo. Las modificaciones de certificaciones y requisitos están reservadas al Administrador.
              </span>
            </div>
          )}

          {/* VISTA 1: FORMULARIO (ALTA / EDICIÓN) */}
          {formMode !== 'list' && (
            <form onSubmit={handleSaveForm} style={{ marginBottom: '1.5rem', background: '#f8fafc', padding: '1.25rem', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <h3 style={{ margin: '0 0 1rem 0', fontSize: '1rem', color: 'var(--ink)' }}>
                {formMode === 'create' ? 'Nueva Certificación Corporativa' : `Editar Certificación: ${selectedCert?.code}`}
              </h3>

              {formServerError && (
                <div className="config-banner config-banner--conflict" role="alert" style={{ marginBottom: '1rem' }}>
                  <IconAlertTriangle size={16} />
                  <span>{formServerError}</span>
                </div>
              )}

              {/* Campo Código */}
              <div className="config-field" style={{ marginBottom: '1rem' }}>
                <div className="config-field__header">
                  <label htmlFor="cert-code-input" className="config-field__label">
                    Código de certificación *
                  </label>
                  {formMode === 'edit' && (
                    <span className="config-badge config-badge--lock">
                      <IconLock size={12} />
                      <span>Código inmutable</span>
                    </span>
                  )}
                </div>
                {formMode === 'edit' ? (
                  <input
                    id="cert-code-input"
                    type="text"
                    className="config-field__input config-field__input--disabled"
                    value={code}
                    readOnly
                    disabled
                  />
                ) : (
                  <input
                    id="cert-code-input"
                    type="text"
                    className="config-field__input"
                    value={code}
                    onChange={(e) => setCode(e.target.value.toUpperCase())}
                    placeholder="Ej. RCP-BASICA, MANIP-ALIM"
                    maxLength={32}
                    disabled={isSubmitting}
                    required
                    autoFocus
                  />
                )}
                <p className="config-field__helper" style={{ fontSize: '0.75rem', marginTop: '4px', color: 'var(--muted)' }}>
                  Entre 2 y 32 caracteres (solo mayúsculas, números y guiones).
                </p>
              </div>

              {/* Campo Nombre */}
              <div className="config-field" style={{ marginBottom: '1rem' }}>
                <label htmlFor="cert-name-input" className="config-field__label">
                  Nombre descriptivo *
                </label>
                <input
                  id="cert-name-input"
                  type="text"
                  className="config-field__input"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Ej. Reanimación Cardiopulmonar Básica"
                  maxLength={100}
                  disabled={isSubmitting}
                  required
                />
              </div>

              {/* Campo Descripción */}
              <div className="config-field" style={{ marginBottom: '1rem' }}>
                <label htmlFor="cert-desc-input" className="config-field__label">
                  Descripción (opcional)
                </label>
                <textarea
                  id="cert-desc-input"
                  className="config-field__input"
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  placeholder="Detalles sobre el alcance o vigencia recomendada de la certificación..."
                  maxLength={500}
                  rows={3}
                  disabled={isSubmitting}
                  style={{ resize: 'vertical' }}
                />
              </div>

              {formClientError && (
                <p className="config-field__error" role="alert" style={{ marginBottom: '1rem', color: 'var(--danger)' }}>
                  {formClientError}
                </p>
              )}

              <div style={{ display: 'flex', gap: '0.75rem', justifyContent: 'flex-end' }}>
                <button
                  type="button"
                  className="modal-btn-cancel"
                  onClick={() => {
                    setFormMode('list');
                    setSelectedCert(null);
                    setFormServerError(null);
                    setFormClientError(null);
                  }}
                  disabled={isSubmitting}
                >
                  Cancelar
                </button>
                <button
                  type="submit"
                  className="positions-btn-primary"
                  disabled={isSubmitting}
                >
                  {isSubmitting ? 'Guardando...' : formMode === 'create' ? 'Registrar certificación' : 'Guardar cambios'}
                </button>
              </div>
            </form>
          )}

          {/* VISTA 2: LISTADO Y ACCIONES */}
          {formMode === 'list' && (
            <>
              {isLoading ? (
                <div className="config-loading-state" role="status" style={{ padding: '2rem 0' }}>
                  <span className="config-spinner-large" aria-hidden="true" />
                  <span className="config-loading-text">Cargando catálogo...</span>
                </div>
              ) : loadError ? (
                <div className="config-error-state" role="alert" style={{ padding: '2rem 0' }}>
                  <IconAlertTriangle size={32} className="config-error-icon" />
                  <p className="config-error-detail">{loadError}</p>
                  <button type="button" className="config-btn-retry" onClick={loadCertifications}>
                    <IconRefresh size={16} />
                    <span>Reintentar</span>
                  </button>
                </div>
              ) : certifications.length === 0 ? (
                <div className="cert-catalog-empty">
                  <p className="cert-catalog-empty__text">Aún no hay certificaciones</p>
                  {isAdmin && (
                    <button
                      type="button"
                      className="positions-btn-primary cert-catalog-btn"
                      onClick={handleStartCreate}
                      disabled={isSubmitting}
                    >
                      <IconPlus size={16} />
                      <span>Nueva certificación</span>
                    </button>
                  )}
                </div>
              ) : (
                <>
                  <div className="cert-catalog-toolbar">
                    <div className="cert-catalog-search">
                      <IconSearch size={16} className="cert-catalog-search__icon" aria-hidden="true" />
                      <input
                        type="text"
                        className="cert-catalog-search__input"
                        value={searchQuery}
                        onChange={(e) => setSearchQuery(e.target.value)}
                        placeholder="Buscar por código o nombre..."
                        aria-label="Buscar certificaciones"
                      />
                      {searchQuery && (
                        <button
                          type="button"
                          className="cert-catalog-search__clear"
                          onClick={() => setSearchQuery('')}
                          aria-label="Limpiar búsqueda"
                        >
                          <IconClose size={14} />
                        </button>
                      )}
                    </div>

                    {isAdmin && (
                      <button
                        type="button"
                        className="positions-btn-primary cert-catalog-btn"
                        onClick={handleStartCreate}
                        disabled={isSubmitting}
                      >
                        <IconPlus size={16} />
                        <span>Nueva certificación</span>
                      </button>
                    )}
                  </div>

                  {filteredCerts.length === 0 ? (
                    <div className="cert-catalog-empty">
                      <p className="cert-catalog-empty__text">
                        No hay coincidencias para &laquo;{searchQuery.trim()}&raquo;.
                      </p>
                      <button
                        type="button"
                        className="modal-btn-cancel cert-catalog-btn"
                        onClick={() => setSearchQuery('')}
                      >
                        Limpiar búsqueda
                      </button>
                    </div>
                  ) : (
                    <div className="cert-catalog-table-wrap">
                      <table className="positions-table cert-catalog-table" aria-label="Catálogo corporativo de certificaciones">
                        <thead>
                          <tr>
                            <th scope="col">Certificación</th>
                            <th scope="col" style={{ width: '100px' }}>Estado</th>
                            {isAdmin && (
                              <th scope="col" style={{ width: '180px', textAlign: 'right' }}>
                                Acciones
                              </th>
                            )}
                          </tr>
                        </thead>
                        <tbody>
                          {filteredCerts.map((cert) => (
                            <tr key={cert.id}>
                              <td>
                                <div className="cert-catalog-row__name">{cert.name}</div>
                                <div className="cert-catalog-row__code">{cert.code}</div>
                                {cert.description && (
                                  <div className="cert-catalog-row__desc">{cert.description}</div>
                                )}
                              </td>
                              <td>
                                <span
                                  className={`positions-status-badge ${cert.active ? 'positions-status-badge--active' : 'positions-status-badge--inactive'}`}
                                  style={{ fontSize: '0.6875rem' }}
                                >
                                  {cert.active ? 'Activa' : 'Inactiva'}
                                </span>
                              </td>
                              {isAdmin && (
                                <td className="positions-actions-cell">
                                  <button
                                    type="button"
                                    className="positions-btn-edit"
                                    onClick={() => handleStartEdit(cert)}
                                    disabled={isSubmitting}
                                    aria-label={`Editar certificación ${cert.code}`}
                                  >
                                    <IconEdit size={14} />
                                    <span>Editar</span>
                                  </button>
                                  <button
                                    type="button"
                                    className={`positions-btn-toggle ${cert.active ? 'positions-btn-toggle--deactivate' : 'positions-btn-toggle--activate'}`}
                                    onClick={() => handleToggleStatus(cert)}
                                    disabled={isSubmitting}
                                    aria-label={`${cert.active ? 'Desactivar' : 'Activar'} certificación ${cert.code}`}
                                  >
                                    <span>{cert.active ? 'Desactivar' : 'Activar'}</span>
                                  </button>
                                </td>
                              )}
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </>
              )}
            </>
          )}
        </div>
      </div>
    </ModalBackdrop>
  );
}
