/**
 * TurnoShift — Employee Certifications Modal
 * Consulta y gestión de acreditaciones personales de un colaborador (Documento 38 - Entrega 2.5).
 * Permite registrar acreditaciones, renovaciones futuras, modificar vigencias y revocar con motivo.
 * Distingue estado administrativo de vigencia temporal sin confundir ACTIVE con "vigente hoy".
 */

import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, useRef, useCallback, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { Link } from '../../components/routing/Router';
import type { EmployeeResponse } from '../../types/employee';
import type {
  EmployeeCertificationResponse,
  CertificationResponse,
  ComplianceImpact
} from '../../types/certification';
import { certificationApi } from '../../api/certificationApi';
import { getAccreditationStatus } from '../../utils/certificationStatus';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import {
  IconClose,
  IconPlus,
  IconEdit,
  IconCheck,
  IconAlertTriangle,
  IconRefresh,
  IconShieldAlert,
  IconAward
} from '../../components/common/Icons';
import teamArt from '../../assets/illustrations/headers-3d/team.png';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface EmployeeCertificationsModalProps {
  readonly isOpen: boolean;
  readonly employee: EmployeeResponse | null;
  readonly isAdmin: boolean;
  readonly onClose: () => void;
  readonly onImpactDetected?: (impact: ComplianceImpact) => void;
}

type ModalView = 'list' | 'grant' | 'edit-validity' | 'revoke';

export function EmployeeCertificationsModal({
  isOpen,
  employee,
  isAdmin,
  onClose,
  onImpactDetected
}: EmployeeCertificationsModalProps) {
  const [accreditations, setAccreditations] = useState<EmployeeCertificationResponse[]>([]);
  const [activeCatalogCerts, setActiveCatalogCerts] = useState<CertificationResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  // Sub-vistas del modal
  const [modalView, setModalView] = useState<ModalView>('list');
  const [selectedAccreditation, setSelectedAccreditation] = useState<EmployeeCertificationResponse | null>(null);

  // Formulario: Conceder acreditación / renovación
  const [grantCertId, setGrantCertId] = useState<string>('');
  const [grantValidFrom, setGrantValidFrom] = useState<string>('');
  const [grantValidUntil, setGrantValidUntil] = useState<string>('');

  // Formulario: Modificar vigencia
  const [editValidFrom, setEditValidFrom] = useState<string>('');
  const [editValidUntil, setEditValidUntil] = useState<string>('');

  // Formulario: Revocar
  const [revocationReason, setRevocationReason] = useState<string>('');

  // Errores y estado de envío
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [actionServerError, setActionServerError] = useState<string | null>(null);
  const [actionClientError, setActionClientError] = useState<string | null>(null);
  const [successBanner, setSuccessBanner] = useState<string | null>(null);
  const [conflictBanner, setConflictBanner] = useState<string | null>(null);

  // Idempotencia conservada en fallos de red
  const pendingMutationKeyRef = useRef<string | null>(null);

  // Carga de acreditaciones y catálogo
  const loadData = useCallback(async () => {
    if (!employee) return;
    setIsLoading(true);
    setLoadError(null);
    try {
      const [accs, certs] = await Promise.all([
        certificationApi.getEmployeeCertifications(employee.id),
        isAdmin ? certificationApi.getCertifications(true) : Promise.resolve([])
      ]);
      setAccreditations(accs);
      setActiveCatalogCerts(certs);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setLoadError(err.detail || err.title || 'Error al cargar las acreditaciones.');
      } else {
        setLoadError('Error de conexión al cargar acreditaciones.');
      }
    } finally {
      setIsLoading(false);
    }
  }, [employee, isAdmin]);

  useEffect(() => {
    if (isOpen && employee) {
      loadData();
      setModalView('list');
      setSelectedAccreditation(null);
      setSuccessBanner(null);
      setConflictBanner(null);
      setActionServerError(null);
      setActionClientError(null);
      pendingMutationKeyRef.current = null;
    }
  }, [isOpen, employee, loadData]);

  // Escape key handler
  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) {
        if (modalView !== 'list') {
          setModalView('list');
          setSelectedAccreditation(null);
          setActionServerError(null);
          setActionClientError(null);
        } else {
          onClose();
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, modalView, isSubmitting, onClose]);

  if (!isOpen || !employee) return null;

  // Iniciar registro de acreditación / renovación
  const handleStartGrant = () => {
    if (!isAdmin) return;
    setGrantCertId(activeCatalogCerts[0]?.id || '');
    setGrantValidFrom(new Date().toISOString().substring(0, 10));
    setGrantValidUntil('');
    setActionClientError(null);
    setActionServerError(null);
    pendingMutationKeyRef.current = null;
    setModalView('grant');
  };

  // Iniciar edición de vigencia
  const handleStartEditValidity = (acc: EmployeeCertificationResponse) => {
    if (!isAdmin || acc.status === 'REVOKED') return;
    setSelectedAccreditation(acc);
    setEditValidFrom(acc.validFrom);
    setEditValidUntil(acc.validUntil || '');
    setActionClientError(null);
    setActionServerError(null);
    pendingMutationKeyRef.current = null;
    setModalView('edit-validity');
  };

  // Iniciar revocación
  const handleStartRevoke = (acc: EmployeeCertificationResponse) => {
    if (!isAdmin || acc.status === 'REVOKED') return;
    setSelectedAccreditation(acc);
    setRevocationReason('');
    setActionClientError(null);
    setActionServerError(null);
    pendingMutationKeyRef.current = null;
    setModalView('revoke');
  };

  // Enviar concesión de acreditación / renovación
  const handleGrantSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || isSubmitting) return;

    setActionClientError(null);
    setActionServerError(null);

    if (!grantCertId) {
      setActionClientError('Selecciona una certificación del catálogo.');
      return;
    }
    if (!grantValidFrom) {
      setActionClientError('La fecha de inicio de vigencia es obligatoria.');
      return;
    }
    if (grantValidUntil && grantValidUntil < grantValidFrom) {
      setActionClientError('La fecha de vencimiento no puede ser anterior a la de inicio.');
      return;
    }

    setIsSubmitting(true);
    const key = pendingMutationKeyRef.current || generateIdempotencyKey();
    pendingMutationKeyRef.current = key;

    try {
      const created = await certificationApi.grantEmployeeCertification(
        employee.id,
        {
          certificationId: grantCertId,
          validFrom: grantValidFrom,
          validUntil: grantValidUntil || null
        },
        key
      );

      pendingMutationKeyRef.current = null;
      setAccreditations((prev) => [created, ...prev]);
      setSuccessBanner(`Acreditación "${created.certificationCode}" registrada exitosamente.`);
      setModalView('list');
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setActionServerError('Error de conexión. Se conservó la clave de operación para que puedas reintentar.');
        } else {
          pendingMutationKeyRef.current = null;
          if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
            setConflictBanner('La información del colaborador fue modificada concurrentemente. Recargando datos...');
            await loadData();
            setModalView('list');
          } else {
            setActionServerError(err.detail || err.title || 'Error al registrar la acreditación.');
          }
        }
      } else {
        pendingMutationKeyRef.current = null;
        setActionServerError('Error inesperado al registrar.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Enviar modificación de vigencia
  const handleEditValiditySubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || !selectedAccreditation || isSubmitting) return;

    setActionClientError(null);
    setActionServerError(null);

    if (!editValidFrom) {
      setActionClientError('La fecha de inicio de vigencia es obligatoria.');
      return;
    }
    if (editValidUntil && editValidUntil < editValidFrom) {
      setActionClientError('La fecha de fin no puede ser anterior al inicio.');
      return;
    }

    setIsSubmitting(true);
    const key = pendingMutationKeyRef.current || generateIdempotencyKey();
    pendingMutationKeyRef.current = key;

    try {
      const updated = await certificationApi.updateEmployeeCertificationValidity(
        employee.id,
        selectedAccreditation.id,
        {
          validFrom: editValidFrom,
          validUntil: editValidUntil || null,
          expectedLockVersion: selectedAccreditation.lockVersion
        },
        key
      );

      pendingMutationKeyRef.current = null;
      setAccreditations((prev) =>
        prev.map((a) => (a.id === updated.id ? updated : a))
      );
      setSuccessBanner(`Vigencia de "${updated.certificationCode}" actualizada.`);
      setModalView('list');

      if (updated.complianceImpact && updated.complianceImpact.hasAffectedPublishedShifts) {
        if (onImpactDetected) {
          onImpactDetected(updated.complianceImpact);
        }
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setActionServerError('Error de conexión. Se conservó la clave de operación para reintentar.');
        } else {
          pendingMutationKeyRef.current = null;
          if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
            setConflictBanner('La acreditación fue modificada por otro usuario. Recargando datos...');
            await loadData();
            setModalView('list');
          } else {
            setActionServerError(err.detail || err.title || 'Error al actualizar vigencia.');
          }
        }
      } else {
        pendingMutationKeyRef.current = null;
        setActionServerError('Error inesperado al actualizar vigencia.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Enviar revocación
  const handleRevokeSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || !selectedAccreditation || isSubmitting) return;

    setActionClientError(null);
    setActionServerError(null);

    if (!revocationReason.trim() || revocationReason.trim().length === 0) {
      setActionClientError('El motivo de revocación es obligatorio para garantizar la trazabilidad formal.');
      return;
    }

    setIsSubmitting(true);
    const key = pendingMutationKeyRef.current || generateIdempotencyKey();
    pendingMutationKeyRef.current = key;

    try {
      const revoked = await certificationApi.revokeEmployeeCertification(
        employee.id,
        selectedAccreditation.id,
        {
          reason: revocationReason.trim(),
          expectedLockVersion: selectedAccreditation.lockVersion
        },
        key
      );

      pendingMutationKeyRef.current = null;
      setAccreditations((prev) =>
        prev.map((a) => (a.id === revoked.id ? revoked : a))
      );
      setSuccessBanner(`Acreditación "${revoked.certificationCode}" revocada exitosamente.`);
      setModalView('list');

      if (revoked.complianceImpact && revoked.complianceImpact.hasAffectedPublishedShifts) {
        if (onImpactDetected) {
          onImpactDetected(revoked.complianceImpact);
        }
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setActionServerError('Error de conexión. Se conservó la clave de operación para reintentar.');
        } else {
          pendingMutationKeyRef.current = null;
          if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
            setConflictBanner('La acreditación fue modificada concurrentemente. Recargando datos...');
            await loadData();
            setModalView('list');
          } else {
            setActionServerError(err.detail || err.title || 'Error al revocar la acreditación.');
          }
        }
      } else {
        pendingMutationKeyRef.current = null;
        setActionServerError('Error inesperado al revocar.');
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
        className="modal-card catalog-dialog"
        style={{ maxWidth: '860px', width: '95%' }}
        role="dialog"
        aria-modal="true"
        aria-labelledby="emp-cert-modal-title"
      >
        {/* Cabecera del Modal */}
        <div className="modal-header">
          <img className="catalog-dialog__art" src={teamArt} alt="" />
          <div>
            <h2 id="emp-cert-modal-title" className="modal-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              <IconAward size={22} />
              <span>Acreditaciones de {employee.displayName}</span>
            </h2>
            <p className="catalog-dialog__lead" style={{ margin: 0, fontSize: '0.8125rem', color: 'var(--muted)' }}>
              Código de colaborador: <strong>{employee.code}</strong> • Historial y renovaciones
            </p>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar acreditaciones"
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Cuerpo del Modal */}
        <div className="modal-body" style={{ maxHeight: 'calc(80vh - 120px)', overflowY: 'auto' }}>
          {/* Banners informativos */}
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
                <strong>Modo consulta:</strong> Visualizando el registro de acreditaciones dentro de tu alcance multisede autorizado.
              </span>
            </div>
          )}

          {/* VISTA: REGISTRAR ACREDITACIÓN / RENOVACIÓN */}
          {modalView === 'grant' && (
            <form onSubmit={handleGrantSubmit} style={{ marginBottom: '1.5rem', background: '#f8fafc', padding: '1.25rem', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <h3 style={{ margin: '0 0 1rem 0', fontSize: '1rem', color: 'var(--ink)' }}>
                Registrar Acreditación o Renovación Futura
              </h3>

              {actionServerError && (
                <div className="config-banner config-banner--conflict" role="alert" style={{ marginBottom: '1rem' }}>
                  <IconAlertTriangle size={16} />
                  <span>{actionServerError}</span>
                </div>
              )}

              <div className="config-field" style={{ marginBottom: '1rem' }}>
                <label htmlFor="grant-cert-select" className="config-field__label">
                  Certificación a acreditar *
                </label>
                <select
                  id="grant-cert-select"
                  className="config-field__input"
                  value={grantCertId}
                  onChange={(e) => setGrantCertId(e.target.value)}
                  disabled={isSubmitting}
                  required
                >
                  {activeCatalogCerts.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.code} — {c.name}
                    </option>
                  ))}
                </select>
              </div>

              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '1rem', marginBottom: '1rem' }}>
                <div className="config-field">
                  <label htmlFor="grant-from-input" className="config-field__label">
                    Inicio de vigencia (inclusivo) *
                  </label>
                  <DatePicker
                    id="grant-from-input"
                    className="config-field__input"
                    value={grantValidFrom}
                    onSelectDate={(value) => setGrantValidFrom(value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>
                <div className="config-field">
                  <label htmlFor="grant-until-input" className="config-field__label">
                    Vencimiento (inclusivo, opcional)
                  </label>
                  <DatePicker
                    id="grant-until-input"
                    className="config-field__input"
                    value={grantValidUntil}
                    onSelectDate={(value) => setGrantValidUntil(value)}
                    disabled={isSubmitting}
                  />
                  <p className="config-field__helper" style={{ fontSize: '0.75rem', marginTop: '2px', color: 'var(--muted)' }}>
                    Vacío si es indefinida.
                  </p>
                </div>
              </div>

              <p style={{ fontSize: '0.75rem', color: 'var(--muted)', margin: '0 0 1rem 0' }}>
                💡 Puedes registrar un periodo con fecha futura para programar la continuidad de una acreditación vigente sin revocarla anticipadamente.
              </p>

              {actionClientError && (
                <p className="config-field__error" role="alert" style={{ marginBottom: '1rem', color: 'var(--danger)' }}>
                  {actionClientError}
                </p>
              )}

              <div style={{ display: 'flex', gap: '0.75rem', justifyContent: 'flex-end' }}>
                <button
                  type="button"
                  className="modal-btn-cancel"
                  onClick={() => {
                    setModalView('list');
                    setActionServerError(null);
                    setActionClientError(null);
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
                  {isSubmitting ? 'Guardando...' : 'Registrar acreditación'}
                </button>
              </div>
            </form>
          )}

          {/* VISTA: MODIFICAR VIGENCIA */}
          {modalView === 'edit-validity' && selectedAccreditation && (
            <form onSubmit={handleEditValiditySubmit} style={{ marginBottom: '1.5rem', background: '#f8fafc', padding: '1.25rem', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <h3 style={{ margin: '0 0 1rem 0', fontSize: '1rem', color: 'var(--ink)' }}>
                Modificar Vigencia: {selectedAccreditation.certificationCode}
              </h3>

              {actionServerError && (
                <div className="config-banner config-banner--conflict" role="alert" style={{ marginBottom: '1rem' }}>
                  <IconAlertTriangle size={16} />
                  <span>{actionServerError}</span>
                </div>
              )}

              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '1rem', marginBottom: '1rem' }}>
                <div className="config-field">
                  <label htmlFor="edit-from-input" className="config-field__label">
                    Inicio de vigencia (inclusivo) *
                  </label>
                  <DatePicker
                    id="edit-from-input"
                    className="config-field__input"
                    value={editValidFrom}
                    onSelectDate={(value) => setEditValidFrom(value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>
                <div className="config-field">
                  <label htmlFor="edit-until-input" className="config-field__label">
                    Vencimiento (inclusivo, opcional)
                  </label>
                  <DatePicker
                    id="edit-until-input"
                    className="config-field__input"
                    value={editValidUntil}
                    onSelectDate={(value) => setEditValidUntil(value)}
                    disabled={isSubmitting}
                  />
                </div>
              </div>

              {actionClientError && (
                <p className="config-field__error" role="alert" style={{ marginBottom: '1rem', color: 'var(--danger)' }}>
                  {actionClientError}
                </p>
              )}

              <div style={{ display: 'flex', gap: '0.75rem', justifyContent: 'flex-end' }}>
                <button
                  type="button"
                  className="modal-btn-cancel"
                  onClick={() => {
                    setModalView('list');
                    setSelectedAccreditation(null);
                    setActionServerError(null);
                    setActionClientError(null);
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
                  {isSubmitting ? 'Guardando...' : 'Actualizar vigencia'}
                </button>
              </div>
            </form>
          )}

          {/* VISTA: REVOCAR FORMALMENTE */}
          {modalView === 'revoke' && selectedAccreditation && (
            <form onSubmit={handleRevokeSubmit} style={{ marginBottom: '1.5rem', background: '#fff5f5', padding: '1.25rem', borderRadius: 'var(--radius-md)', border: '1px solid #fed7d7' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px', marginBottom: '0.5rem', color: '#c53030' }}>
                <IconShieldAlert size={20} />
                <h3 style={{ margin: 0, fontSize: '1rem', color: '#c53030' }}>
                  Revocar Acreditación: {selectedAccreditation.certificationCode}
                </h3>
              </div>

              <p style={{ fontSize: '0.8125rem', color: '#742a2a', margin: '0 0 1rem 0' }}>
                La revocación refleja el estado real de inhabilitación técnica de forma inmediata. Se conservará la trazabilidad completa y no se eliminarán turnos publicados automáticamente, generándose el seguimiento de regularización correspondiente.
              </p>

              {actionServerError && (
                <div className="config-banner config-banner--conflict" role="alert" style={{ marginBottom: '1rem' }}>
                  <IconAlertTriangle size={16} />
                  <span>{actionServerError}</span>
                </div>
              )}

              <div className="config-field" style={{ marginBottom: '1rem' }}>
                <label htmlFor="revoke-reason-input" className="config-field__label" style={{ color: '#742a2a' }}>
                  Motivo obligatorio de la revocación *
                </label>
                <textarea
                  id="revoke-reason-input"
                  className="config-field__input"
                  value={revocationReason}
                  onChange={(e) => setRevocationReason(e.target.value)}
                  placeholder="Especifica detalladamente la justificación legal, técnica o administrativa de la revocación..."
                  maxLength={500}
                  rows={3}
                  disabled={isSubmitting}
                  required
                  style={{ borderColor: '#feb2b2', resize: 'vertical' }}
                  autoFocus
                />
              </div>

              {actionClientError && (
                <p className="config-field__error" role="alert" style={{ marginBottom: '1rem', color: '#c53030' }}>
                  {actionClientError}
                </p>
              )}

              <div style={{ display: 'flex', gap: '0.75rem', justifyContent: 'flex-end' }}>
                <button
                  type="button"
                  className="modal-btn-cancel"
                  onClick={() => {
                    setModalView('list');
                    setSelectedAccreditation(null);
                    setActionServerError(null);
                    setActionClientError(null);
                  }}
                  disabled={isSubmitting}
                >
                  Cancelar
                </button>
                <button
                  type="submit"
                  className="modal-btn-danger"
                  disabled={isSubmitting}
                  style={{ background: '#e53e3e', color: '#fff', border: 'none', padding: '8px 16px', borderRadius: 'var(--radius-md)', fontWeight: 600, cursor: 'pointer' }}
                >
                  {isSubmitting ? 'Revocando...' : 'Confirmar revocación formal'}
                </button>
              </div>
            </form>
          )}

          {/* VISTA: LISTA PRINCIPAL DE ACREDITACIONES E HISTORIAL */}
          {modalView === 'list' && (
            <>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1rem', flexWrap: 'wrap', gap: '0.5rem' }}>
                <div style={{ fontSize: '0.875rem', color: 'var(--ink)' }}>
                  Total acreditaciones registradas: <strong>{accreditations.length}</strong>
                </div>

                {isAdmin && (
                  <button
                    type="button"
                    className="positions-btn-primary"
                    onClick={handleStartGrant}
                    disabled={isSubmitting || isLoading || !!loadError || activeCatalogCerts.length === 0}
                    title={activeCatalogCerts.length === 0 ? 'No hay certificaciones activas en el catálogo' : 'Registrar acreditación o renovación'}
                  >
                    <IconPlus size={16} />
                    <span>Registrar Acreditación / Renovación</span>
                  </button>
                )}
              </div>

              {isAdmin && !isLoading && !loadError && activeCatalogCerts.length === 0 && (
                <div className="employee-certifications__catalog-notice" role="status">
                  <IconAward size={18} />
                  <div>
                    <strong>Primero necesitas una certificación activa</strong>
                    <p>Crea una certificación en el catálogo para poder asignarla a este colaborador.</p>
                    <Link to="/app/puestos" onClick={onClose}>Ir a puestos y abrir el catálogo de certificaciones →</Link>
                  </div>
                </div>
              )}

              {isLoading ? (
                <div className="config-loading-state" role="status" style={{ padding: '2rem 0' }}>
                  <span className="config-spinner-large" aria-hidden="true" />
                  <span className="config-loading-text">Cargando acreditaciones...</span>
                </div>
              ) : loadError ? (
                <div className="config-error-state" role="alert" style={{ padding: '2rem 0' }}>
                  <IconAlertTriangle size={32} className="config-error-icon" />
                  <p className="config-error-detail">{loadError}</p>
                  <button type="button" className="config-btn-retry" onClick={loadData}>
                    <IconRefresh size={16} />
                    <span>Reintentar</span>
                  </button>
                </div>
              ) : accreditations.length === 0 ? (
                <div style={{ padding: '2.5rem', textAlign: 'center', color: 'var(--muted)', background: '#fafafa', borderRadius: 'var(--radius-md)' }}>
                  <p style={{ margin: 0, fontWeight: 500, fontSize: '0.9375rem' }}>
                    Este colaborador no cuenta con acreditaciones registradas.
                  </p>
                  <p style={{ margin: '6px 0 0 0', fontSize: '0.8125rem' }}>
                    Si su puesto exige certificaciones obligatorias, los turnos asignados presentarán déficit de acreditación al validar o publicar.
                  </p>
                </div>
              ) : (
                <div className="positions-table-card" style={{ boxShadow: 'none', border: '1px solid var(--border-subtle)' }}>
                  <table className="positions-table" aria-label="Historial de acreditaciones del colaborador">
                    <thead>
                      <tr>
                        <th scope="col" style={{ width: '130px' }}>Certificación</th>
                        <th scope="col">Vigencia temporal</th>
                        <th scope="col" style={{ width: '160px' }}>Semáforo / Estado</th>
                        {isAdmin && (
                          <th scope="col" style={{ width: '170px', textAlign: 'right' }}>
                            Acciones
                          </th>
                        )}
                      </tr>
                    </thead>
                    <tbody>
                      {accreditations.map((acc) => {
                        const statusInfo = getAccreditationStatus(acc.status, acc.validFrom, acc.validUntil);
                        const isRevoked = acc.status === 'REVOKED';

                        return (
                          <tr key={acc.id} style={{ opacity: isRevoked ? 0.75 : 1 }}>
                            <td>
                              <span className="positions-code-badge" style={{ fontSize: '0.75rem', fontWeight: 600 }}>
                                {acc.certificationCode}
                              </span>
                              <div style={{ fontSize: '0.75rem', color: 'var(--ink)', marginTop: '2px', fontWeight: 500 }}>
                                {acc.certificationName}
                              </div>
                            </td>
                            <td>
                              <div style={{ fontSize: '0.8125rem', color: 'var(--ink)' }}>
                                <span>Desde: <strong>{formatDisplayDate(acc.validFrom)}</strong></span>
                                <span style={{ marginLeft: '8px' }}>
                                  Hasta: <strong>{acc.validUntil ? formatDisplayDate(acc.validUntil) : 'Indefinida'}</strong>
                                </span>
                              </div>
                              {isRevoked && (
                                <div style={{ fontSize: '0.6875rem', color: '#c53030', marginTop: '4px', background: '#fff5f5', padding: '2px 6px', borderRadius: '4px', border: '1px solid #feb2b2' }}>
                                  Revocada: {acc.revokedAt ? formatDisplayDate(acc.revokedAt) : 'Sí'} • Motivo: &ldquo;{acc.revocationReason}&rdquo;
                                </div>
                              )}
                            </td>
                            <td>
                              <span
                                style={{
                                  display: 'inline-flex',
                                  alignItems: 'center',
                                  gap: '4px',
                                  fontSize: '0.6875rem',
                                  fontWeight: 600,
                                  padding: '2px 8px',
                                  borderRadius: 'var(--radius-pill)',
                                  backgroundColor: getSemaphoreBg(statusInfo.kind),
                                  color: getSemaphoreTextColor(statusInfo.kind),
                                  border: `1px solid ${getSemaphoreBorder(statusInfo.kind)}`
                                }}
                                title={statusInfo.description}
                              >
                                {statusInfo.label}
                              </span>
                              <div style={{ fontSize: '0.625rem', color: 'var(--muted)', marginTop: '2px' }}>
                                Adm: {acc.status}
                              </div>
                            </td>
                            {isAdmin && (
                              <td className="positions-actions-cell">
                                {!isRevoked ? (
                                  <>
                                    <button
                                      type="button"
                                      className="positions-btn-edit"
                                      onClick={() => handleStartEditValidity(acc)}
                                      disabled={isSubmitting}
                                      aria-label={`Modificar vigencia de ${acc.certificationCode}`}
                                      title="Modificar rango de vigencia"
                                    >
                                      <IconEdit size={14} />
                                      <span>Vigencia</span>
                                    </button>
                                    <button
                                      type="button"
                                      className="positions-btn-toggle positions-btn-toggle--deactivate"
                                      onClick={() => handleStartRevoke(acc)}
                                      disabled={isSubmitting}
                                      aria-label={`Revocar acreditación ${acc.certificationCode}`}
                                      title="Revocar con motivo obligatorio"
                                    >
                                      <span>Revocar</span>
                                    </button>
                                  </>
                                ) : (
                                  <span style={{ fontSize: '0.75rem', color: 'var(--muted)' }}>Revocada</span>
                                )}
                              </td>
                            )}
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </>
          )}
        </div>

        {/* Pie del Modal */}
        <div className="modal-footer">
          <button
            type="button"
            className="modal-btn-cancel"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cerrar
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}

function formatDisplayDate(dateStr: string): string {
  if (!dateStr || dateStr.length < 10) return dateStr;
  const parts = dateStr.substring(0, 10).split('-');
  if (parts.length !== 3) return dateStr;
  return `${parts[2]}/${parts[1]}/${parts[0]}`;
}

function getSemaphoreBg(kind: string): string {
  switch (kind) {
    case 'VALID':
      return '#e9f7f1';
    case 'EXPIRING_SOON':
      return '#fef3c7';
    case 'FUTURE':
      return '#eff6ff';
    case 'EXPIRED':
      return '#fee2e2';
    case 'REVOKED':
    default:
      return '#f1f5f9';
  }
}

function getSemaphoreTextColor(kind: string): string {
  switch (kind) {
    case 'VALID':
      return '#065f46';
    case 'EXPIRING_SOON':
      return '#92400e';
    case 'FUTURE':
      return '#1e40af';
    case 'EXPIRED':
      return '#991b1b';
    case 'REVOKED':
    default:
      return '#475569';
  }
}

function getSemaphoreBorder(kind: string): string {
  switch (kind) {
    case 'VALID':
      return '#a7f3d0';
    case 'EXPIRING_SOON':
      return '#fcd34d';
    case 'FUTURE':
      return '#bfdbfe';
    case 'EXPIRED':
      return '#fca5a5';
    case 'REVOKED':
    default:
      return '#cbd5e1';
  }
}
