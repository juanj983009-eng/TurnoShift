import { useState, useRef, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { absenceApi } from '../../api/absenceApi';
import { organizationApi } from '../../api/organizationApi';
import { ApiProblemError } from '../../types/api';
import type { AbsenceRequestResponse, ConflictingShiftDto } from '../../types/absence';
import type { AccessibleSiteDto } from '../../types/organization';
import { ABSENCE_REASON_LABELS } from '../../types/absence';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/absenceUtils';
import { formatDateReadable, formatTimeRange, getMonday } from '../../utils/dateUtils';
import { Link } from '../../components/routing/Router';
import { IconClose, IconAlertTriangle, IconCheck, IconArrowRight } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './Absences.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface ApproveAbsenceModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly request: AbsenceRequestResponse;
  readonly timeZone: string;
  readonly onApproved: (approved: AbsenceRequestResponse) => void;
}

export function ApproveAbsenceModal({
  isOpen,
  onClose,
  request,
  timeZone,
  onApproved
}: ApproveAbsenceModalProps) {
  const [comment, setComment] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Estados específicos para conflicto de planificación (409)
  const [isPublishedConflict, setIsPublishedConflict] = useState<boolean>(false);
  const [conflictingShifts, setConflictingShifts] = useState<readonly ConflictingShiftDto[]>([]);
  const [hasExternalConflicts, setHasExternalConflicts] = useState<boolean>(false);
  const [accessibleSites, setAccessibleSites] = useState<AccessibleSiteDto[]>([]);

  const pendingRef = useRef<IdempotentRequestState | null>(null);

  // Cargar sedes accesibles para validar alcance del usuario
  useEffect(() => {
    if (isOpen) {
      organizationApi
        .listAccessibleSites()
        .then(setAccessibleSites)
        .catch(() => setAccessibleSites([]));
    }
  }, [isOpen]);

  // Resetear formulario al abrir el modal
  useEffect(() => {
    if (isOpen) {
      setComment('');
      setErrorMsg(null);
      setIsPublishedConflict(false);
      setConflictingShifts([]);
      setHasExternalConflicts(false);
      pendingRef.current = null;
    }
  }, [isOpen]);

  // Manejar tecla Escape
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

  const handleApprove = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    setErrorMsg(null);
    setIsPublishedConflict(false);
    setConflictingShifts([]);
    setHasExternalConflicts(false);

    const payload = {
      comment: comment.trim() || undefined
    };

    const signature = JSON.stringify({ requestId: request.id, payload, action: 'APPROVE' });
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const approved = await absenceApi.approveAbsenceRequest(request.id, payload, key);
      pendingRef.current = null;
      onApproved(approved);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        if (err.status === 409 || err.code === 'PUBLISHED_ASSIGNMENT_CONFLICT') {
          setIsPublishedConflict(true);
          setErrorMsg(err.detail || 'La ausencia entra en conflicto con turnos ya publicados del colaborador.');
          setConflictingShifts(err.conflictingShifts || []);
          setHasExternalConflicts(err.hasExternalConflicts === true);
        } else {
          setErrorMsg(err.detail || `Error (${err.code}): No se pudo aprobar la solicitud.`);
        }
      } else {
        setErrorMsg('Error de conexión al aprobar la solicitud.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const reasonLabel = ABSENCE_REASON_LABELS[request.reasonCode] || request.reasonCode;
  const startFormatted = `${formatDateReadable(request.startsAt, timeZone)} ${formatTimeRange(request.startsAt, request.endsAt, timeZone)}`;

  return createPortal(
    <ModalBackdrop tone="teal"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog catalog-dialog--md"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="approve-absence-title"
      >
        <div className="catalog-dialog__header">
          <div className="catalog-dialog__header-title">
            <span className="catalog-dialog__icon" style={{ background: '#d1fae5', color: '#065f46' }} aria-hidden="true">
              <IconCheck size={20} />
            </span>
            <div style={{ flex: 1, minWidth: 0 }}>
              <h2 id="approve-absence-title">Aprobar solicitud de ausencia</h2>
              <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
                Autoriza la solicitud e integra la indisponibilidad en la planificación oficial.
              </p>
            </div>
          </div>
          <button
            type="button"
            className="catalog-dialog__close-btn modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <form onSubmit={handleApprove} className="catalog-dialog__form">
          {/* Alerta de Conflicto de Turnos Publicados (HTTP 409) */}
          {isPublishedConflict ? (
            <div className="absence-conflict-alert" role="alert" style={{ marginBottom: 'var(--space-3)' }}>
              <div className="absence-conflict-alert__header" style={{ display: 'flex', alignItems: 'center', gap: '8px', color: '#b91c1c', fontWeight: 600 }}>
                <IconAlertTriangle size={18} />
                <span>Conflicto con turnos publicados vigentes</span>
              </div>
              <p className="absence-conflict-alert__text" style={{ margin: '6px 0', fontSize: '12px', color: '#7f1d1d' }}>
                {errorMsg}
              </p>

              {/* Turnos en conflicto dentro del alcance visible */}
              {conflictingShifts.length > 0 && (
                <div style={{ marginTop: '10px' }}>
                  <div style={{ fontSize: '11px', fontWeight: 600, color: '#991b1b', textTransform: 'uppercase', marginBottom: '4px' }}>
                    Turnos en conflicto en tus sedes autorizadas ({conflictingShifts.length}):
                  </div>
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '6px', maxHeight: '140px', overflowY: 'auto' }}>
                    {conflictingShifts.map((shift, idx) => {
                      const rangeStr = `${formatDateReadable(shift.startsAt, timeZone)} ${formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}`;

                      // Validar que la sede esté dentro del alcance accesible del usuario
                      const matchedSite = accessibleSites.find(
                        (s) =>
                          (shift.siteId && s.id === shift.siteId) ||
                          (shift.siteName && s.name.trim().toLowerCase() === shift.siteName.trim().toLowerCase())
                      );
                      const isSiteInScope = matchedSite !== undefined;
                      const targetSiteId = matchedSite?.id || shift.siteId;
                      const targetSiteName = matchedSite?.name || shift.siteName || 'Sede';
                      const localWeek = getMonday(new Date(shift.startsAt), timeZone);
                      const planningUrl = targetSiteId
                        ? `/app/planificacion?siteId=${encodeURIComponent(targetSiteId)}&week=${encodeURIComponent(localWeek)}`
                        : null;

                      return (
                        <div
                          key={shift.shiftId || idx}
                          style={{
                            display: 'flex',
                            justifyContent: 'space-between',
                            alignItems: 'center',
                            background: '#ffffff',
                            border: '1px solid #fecaca',
                            borderRadius: '6px',
                            padding: '6px 10px',
                            fontSize: '11.5px'
                          }}
                        >
                          <div>
                            <strong>{rangeStr}</strong>
                            <div style={{ color: '#6b7280', fontSize: '11px' }}>
                              {targetSiteName && <span>Sede: {targetSiteName} · </span>}
                              {shift.positionName && <span>Puesto: {shift.positionName}</span>}
                            </div>
                          </div>
                          {isSiteInScope && planningUrl ? (
                            <Link
                              to={planningUrl}
                              onClick={onClose}
                              className="btn btn--secondary"
                              style={{ fontSize: '11px', padding: '3px 8px', textDecoration: 'none', display: 'inline-flex', alignItems: 'center', gap: '3px' }}
                              title={`Abrir planificador en ${targetSiteName} para la semana del ${localWeek}`}
                            >
                              <span>Ver cuadrante</span>
                              <IconArrowRight size={11} />
                            </Link>
                          ) : (
                            <span
                              className="badge-warning"
                              style={{ fontSize: '10.5px', padding: '2px 6px', borderRadius: '4px' }}
                              title="Este turno pertenece a una sede fuera de tu ámbito de supervisión"
                            >
                              Fuera de alcance
                            </span>
                          )}
                        </div>
                      );
                    })}
                  </div>
                </div>
              )}

              {/* Aviso de conflictos externos fuera del alcance del usuario */}
              {hasExternalConflicts && (
                <div
                  style={{
                    marginTop: '10px',
                    padding: '8px 10px',
                    background: '#fef2f2',
                    border: '1px dashed #f87171',
                    borderRadius: '6px',
                    fontSize: '11.5px',
                    color: '#991b1b'
                  }}
                >
                  <strong>Aviso de alcance:</strong> Existen turnos publicados en conflicto en sedes fuera de tu alcance de supervisión. Los detalles están protegidos por políticas de confidencialidad y deben coordinarse con la administración o los supervisores de dichas sedes antes de autorizar la ausencia.
                </div>
              )}

              <p className="absence-conflict-alert__text" style={{ marginTop: '10px', fontSize: '11px', color: '#4b5563', fontStyle: 'italic' }}>
                TurnoShift no modifica ni borra turnos publicados automáticamente para proteger los compromisos del equipo. Debe reorganizarse el cuadrante antes de poder autorizar esta ausencia.
              </p>
            </div>
          ) : errorMsg ? (
            <div className="alert-banner alert-banner--error" role="alert">
              <IconAlertTriangle size={16} />
              <span>{errorMsg}</span>
            </div>
          ) : null}

          <div className="absence-card__dates">
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Colaborador:</span>
              <span><strong>{request.employeeDisplayName || 'Colaborador'}</strong> {request.employeeCode && `(${request.employeeCode})`}</span>
            </div>
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Motivo:</span>
              <span><strong>{reasonLabel}</strong></span>
            </div>
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Periodo:</span>
              <span>{startFormatted}</span>
            </div>

            {/* Desglose anual si está presente (Bloque 4) */}
            {request.vacationBreakdown && request.vacationBreakdown.length > 0 && (
              <div className="absence-card__date-row" style={{ alignItems: 'flex-start' }}>
                <span className="absence-card__date-label">Desglose anual:</span>
                <div style={{ display: 'inline-flex', gap: '6px', flexWrap: 'wrap' }}>
                  {request.vacationBreakdown.map((b) => (
                    <span key={b.periodYear} className="badge-neutral" style={{ padding: '2px 8px', borderRadius: '4px', fontSize: '11px' }}>
                      {b.periodYear}: <strong>{b.daysRequested} {b.daysRequested === 1 ? 'día' : 'días'}</strong>
                    </span>
                  ))}
                </div>
              </div>
            )}

            {request.explanation && (
              <div className="absence-card__date-row">
                <span className="absence-card__date-label">Explicación:</span>
                <span style={{ fontStyle: 'italic' }}>{request.explanation}</span>
              </div>
            )}
          </div>

          <div className="form-group" style={{ marginTop: 'var(--space-3)' }}>
            <label htmlFor="approve-comment" className="form-label">
              Comentario u observaciones de aprobación (opcional)
            </label>
            <textarea
              id="approve-comment"
              className="form-textarea"
              rows={2}
              maxLength={500}
              placeholder="Ej. Aprobado según el plan de turnos del equipo..."
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              disabled={isSubmitting}
            />
          </div>

          <div className="catalog-dialog__footer">
            <button
              type="button"
              className="btn btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="btn btn--primary"
              disabled={isSubmitting}
            >
              {isSubmitting ? 'Aprobando...' : 'Confirmar aprobación'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
