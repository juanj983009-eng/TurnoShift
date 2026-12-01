import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useCallback, useRef } from 'react';
import { shiftDropApi } from '../../api/shiftDropApi';
import { ApiProblemError } from '../../types/api';
import type {
  ShiftDropClaimResponse,
  ShiftDropDetailResponse
} from '../../types/shiftDrop';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconClose,
  IconClock,
  IconShieldAlert,
  IconRefresh, IconCalendar } from '../../components/common/Icons';
import { ApproveShiftDropModal } from './ApproveShiftDropModal';
import '../../styles/catalog-dialog.css';

interface ShiftDropDetailModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly dropId: string | null;
  readonly timeZone: string;
  readonly onDropUpdated: () => void;
}

export function ShiftDropDetailModal({
  isOpen,
  onClose,
  dropId,
  timeZone,
  onDropUpdated
}: ShiftDropDetailModalProps) {
  const [detail, setDetail] = useState<ShiftDropDetailResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);

  // Candidato seleccionado para aprobar
  const [selectedClaimForApproval, setSelectedClaimForApproval] = useState<ShiftDropClaimResponse | null>(null);

  // Estados de rechazo
  const [rejectingClaimId, setRejectingClaimId] = useState<string | null>(null);
  const [isRejectingDrop, setIsRejectingDrop] = useState<boolean>(false);
  const [actionError, setActionError] = useState<string | null>(null);

  const rejectPendingRef = useRef<{ signature: string; key: string } | null>(null);

  const fetchDetail = useCallback(async () => {
    if (!dropId) return;
    setIsLoading(true);
    setErrorProblem(null);
    setActionError(null);
    try {
      const data = await shiftDropApi.getShiftDropDetail(dropId);
      setDetail(data);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setErrorProblem(err);
      } else {
        setErrorProblem(ApiProblemError.createNetworkError());
      }
    } finally {
      setIsLoading(false);
    }
  }, [dropId]);

  useEffect(() => {
    if (isOpen && dropId) {
      fetchDetail();
      setSelectedClaimForApproval(null);
      rejectPendingRef.current = null;
    }
  }, [isOpen, dropId, fetchDetail]);

  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isRejectingDrop && !rejectingClaimId) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, isRejectingDrop, rejectingClaimId, onClose]);

  if (!isOpen || !dropId) return null;

  const drop = detail?.drop;
  const claims = detail?.claims || [];
  const events = detail?.events || [];

  const handleRejectClaim = async (claim: ShiftDropClaimResponse) => {
    const reason = window.prompt('Indica el motivo de rechazo de este candidato (opcional):');
    if (reason === null) return; // cancelado por usuario

    const signature = JSON.stringify({ action: 'rejectClaim', claimId: claim.id, version: claim.lockVersion, reason });
    const pending = rejectPendingRef.current;
    const key = pending && pending.signature === signature ? pending.key : generateIdempotencyKey();
    rejectPendingRef.current = { signature, key };

    setRejectingClaimId(claim.id);
    setActionError(null);

    try {
      await shiftDropApi.rejectClaim(
        dropId,
        claim.id,
        {
          expectedVersion: claim.lockVersion,
          reason: reason.trim() || undefined
        },
        key
      );
      rejectPendingRef.current = null;
      await fetchDetail();
      onDropUpdated();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setActionError(err.detail || err.title || 'Error al rechazar postulación.');
      } else {
        setActionError('Error de red al rechazar la postulación.');
      }
    } finally {
      setRejectingClaimId(null);
    }
  };

  const handleRejectDrop = async () => {
    if (!drop) return;
    const reason = window.prompt('Indica el motivo del rechazo de esta cesión (opcional):');
    if (reason === null) return; // cancelado por usuario

    const signature = JSON.stringify({ action: 'rejectDrop', dropId: drop.id, version: drop.lockVersion, reason });
    const pending = rejectPendingRef.current;
    const key = pending && pending.signature === signature ? pending.key : generateIdempotencyKey();
    rejectPendingRef.current = { signature, key };

    setIsRejectingDrop(true);
    setActionError(null);

    try {
      await shiftDropApi.rejectShiftDrop(
        drop.id,
        {
          expectedVersion: drop.lockVersion,
          reason: reason.trim() || undefined
        },
        key
      );
      rejectPendingRef.current = null;
      await fetchDetail();
      onDropUpdated();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setActionError(err.detail || err.title || 'Error al rechazar la cesión.');
      } else {
        setActionError('Error de red al rechazar la cesión.');
      }
    } finally {
      setIsRejectingDrop(false);
    }
  };

  const isDropActive = drop && drop.status === 'DISPONIBLE_EN_BOLSA';

  return (
    <ModalBackdrop
      tone="blue"
      className="catalog-dialog-overlay"
      onClick={(event) => { if (event.target === event.currentTarget) onClose(); }}
      role="presentation"
    >
      <div
        className="catalog-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="shift-drop-detail-modal-title"
        onClick={(e) => e.stopPropagation()}
        style={{ maxWidth: '720px' }}
      >
        <div className="catalog-dialog__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCalendar size={18} />
          </ModalHeaderIcon>
          <div>
            <span
              style={{
                fontSize: '11px',
                fontWeight: 700,
                color: 'var(--color-primary, #0284c7)',
                textTransform: 'uppercase',
                letterSpacing: '0.05em'
              }}
            >
              Supervisión de Cobertura
            </span>
            <h2 id="shift-drop-detail-modal-title" className="catalog-dialog__title" style={{ margin: '4px 0 0 0' }}>
              Gestión de Cesión y Postulantes
            </h2>
          </div>
        </div>
          <button
            type="button"
            className="catalog-dialog__close"
            onClick={(event) => { if (event.target === event.currentTarget) onClose(); }}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="catalog-dialog__body" style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
          {isLoading ? (
            <div style={{ padding: 'var(--space-6)', textAlign: 'center', color: 'var(--text-muted)' }}>
              Cargando detalle de la cesión y postulaciones...
            </div>
          ) : errorProblem ? (
            <div
              style={{
                display: 'flex',
                gap: 'var(--space-2)',
                padding: 'var(--space-3)',
                background: '#fef2f2',
                border: '1px solid #fecaca',
                borderRadius: 'var(--radius-md)',
                color: '#991b1b',
                fontSize: 'var(--text-xs)'
              }}
              role="alert"
            >
              <span style={{ flexShrink: 0, marginTop: '2px', display: 'inline-flex' }}>
                <IconShieldAlert size={18} />
              </span>
              <div>
                <strong>{errorProblem.title || 'Error al consultar la cesión'}</strong>
                <div>{errorProblem.detail}</div>
              </div>
            </div>
          ) : drop ? (
            <>
              {/* Resumen del Turno */}
              <div
                style={{
                  background: 'var(--surface-sunken, #f8fafc)',
                  padding: 'var(--space-3)',
                  borderRadius: 'var(--radius-md)',
                  border: '1px solid var(--border)'
                }}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start' }}>
                  <div>
                    <strong style={{ fontSize: 'var(--text-sm)', color: 'var(--text-main)' }}>
                      Titular: {drop.titularEmployeeName || 'Empleado'}
                    </strong>
                    <div style={{ fontSize: 'var(--text-xs)', color: 'var(--text-muted)', marginTop: '2px' }}>
                      Puesto: {drop.positionName || 'Puesto'}
                    </div>
                  </div>
                  <span
                    className={`shift-drop-badge ${
                      isDropActive
                        ? 'shift-drop-badge--active'
                        : drop.status === 'APROBADA'
                        ? 'shift-drop-badge--approved'
                        : 'shift-drop-badge--withdrawn'
                    }`}
                  >
                    {drop.status}
                  </span>
                </div>

                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 'var(--space-3)',
                    fontSize: 'var(--text-xs)',
                    color: 'var(--text-main)',
                    marginTop: 'var(--space-2)'
                  }}
                >
                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                    <IconClock size={14} />
                    {formatDateReadable(drop.startsAt, timeZone)} · {formatTimeRange(drop.startsAt, drop.endsAt, timeZone)}
                  </span>
                  {drop.plannedBreaksCount > 0 && (
                    <span>☕ {drop.plannedBreaksCount} pausas previstas</span>
                  )}
                </div>

                {drop.reasonNote && (
                  <div style={{ fontSize: 'var(--text-xs)', fontStyle: 'italic', marginTop: '6px', color: 'var(--ink-secondary)' }}>
                    Motivo declarado: «{drop.reasonNote}»
                  </div>
                )}
              </div>

              {actionError && (
                <div
                  style={{
                    padding: 'var(--space-2) var(--space-3)',
                    background: '#fef2f2',
                    border: '1px solid #fecaca',
                    borderRadius: 'var(--radius-sm)',
                    color: '#991b1b',
                    fontSize: 'var(--text-xs)'
                  }}
                >
                  {actionError}
                </div>
              )}

              {/* Lista de Postulantes */}
              <div>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 'var(--space-2)' }}>
                  <h3 style={{ fontSize: 'var(--text-sm)', fontWeight: 700, margin: 0 }}>
                    Candidatos Postulados ({claims.length})
                  </h3>
                  <button
                    type="button"
                    className="swap-btn swap-btn--outline"
                    onClick={fetchDetail}
                    style={{ fontSize: '11px', padding: '2px 8px' }}
                  >
                    <IconRefresh size={12} />
                    Refrescar
                  </button>
                </div>

                {claims.length === 0 ? (
                  <div style={{ padding: 'var(--space-4)', background: '#f8fafc', borderRadius: 'var(--radius-sm)', textAlign: 'center', fontSize: 'var(--text-xs)', color: 'var(--text-muted)' }}>
                    Aún no hay compañeros postulados para cubrir esta cesión.
                  </div>
                ) : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-2)' }}>
                    {claims.map((claim) => {
                      const isPending = claim.status === 'PENDIENTE';
                      return (
                        <div
                          key={claim.id}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'space-between',
                            padding: 'var(--space-3)',
                            background: '#fff',
                            border: '1px solid var(--border)',
                            borderRadius: 'var(--radius-md)',
                            gap: 'var(--space-3)'
                          }}
                        >
                          <div style={{ flex: 1, minWidth: 0 }}>
                            <div style={{ display: 'flex', alignItems: 'center', gap: 'var(--space-2)' }}>
                              <strong style={{ fontSize: 'var(--text-sm)' }}>
                                {claim.candidateEmployeeName || 'Candidato'}
                              </strong>
                              <span
                                className={`open-shift-badge ${
                                  claim.status === 'APROBADA'
                                    ? 'open-shift-badge--claim-approved'
                                    : claim.status === 'PENDIENTE'
                                    ? 'open-shift-badge--claim-pending'
                                    : 'open-shift-badge--claim-rejected'
                                }`}
                              >
                                {claim.status}
                              </span>
                            </div>
                            <div style={{ fontSize: '11px', color: 'var(--text-muted)', marginTop: '2px' }}>
                              Postulado el {formatDateReadable(claim.createdAt, timeZone)}
                            </div>
                            {claim.candidateNote && (
                              <div style={{ fontSize: 'var(--text-xs)', fontStyle: 'italic', color: 'var(--ink-secondary)', marginTop: '4px' }}>
                                Nota: «{claim.candidateNote}»
                              </div>
                            )}
                            {claim.rejectionReason && (
                              <div style={{ fontSize: '11px', color: '#dc2626', marginTop: '2px' }}>
                                Rechazo: {claim.rejectionReason}
                              </div>
                            )}
                          </div>

                          {isPending && isDropActive && (
                            <div style={{ display: 'flex', gap: 'var(--space-2)', flexShrink: 0 }}>
                              <button
                                type="button"
                                className="swap-btn swap-btn--outline"
                                style={{ fontSize: 'var(--text-xs)', color: '#dc2626', borderColor: '#fca5a5' }}
                                onClick={() => handleRejectClaim(claim)}
                                disabled={rejectingClaimId === claim.id}
                              >
                                {rejectingClaimId === claim.id ? 'Rechazando...' : 'Rechazar'}
                              </button>
                              <button
                                type="button"
                                className="swap-btn swap-btn--primary"
                                style={{
                                  fontSize: 'var(--text-xs)',
                                  background: '#059669',
                                  color: '#fff',
                                  borderColor: '#059669'
                                }}
                                onClick={() => setSelectedClaimForApproval(claim)}
                              >
                                Previsualizar y Aprobar
                              </button>
                            </div>
                          )}
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>

              {/* Historial de eventos */}
              {events.length > 0 && (
                <div style={{ marginTop: 'var(--space-2)' }}>
                  <h4 style={{ fontSize: 'var(--text-xs)', fontWeight: 600, color: 'var(--text-muted)', margin: '0 0 var(--space-2) 0' }}>
                    Trazabilidad de la solicitud
                  </h4>
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '4px' }}>
                    {events.map((ev) => (
                      <div
                        key={ev.id}
                        style={{
                          fontSize: '11px',
                          color: 'var(--text-muted)',
                          padding: '4px 8px',
                          background: '#f8fafc',
                          borderRadius: '4px',
                          display: 'flex',
                          justifyContent: 'space-between'
                        }}
                      >
                        <span>
                          #{ev.sequenceNumber} • {ev.previousStatus ? `${ev.previousStatus} → ` : ''}
                          <strong>{ev.newStatus}</strong> {ev.reasonNote ? `(${ev.reasonNote})` : ''}
                        </span>
                        <span>{formatDateReadable(ev.occurredAt, timeZone)}</span>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </>
          ) : null}
        </div>

        <div
          className="catalog-dialog__footer"
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            padding: 'var(--space-4)',
            borderTop: '1px solid var(--border)'
          }}
        >
          {isDropActive ? (
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              style={{ color: '#dc2626', borderColor: '#fca5a5' }}
              onClick={handleRejectDrop}
              disabled={isRejectingDrop}
            >
              {isRejectingDrop ? 'Rechazando cesión...' : 'Rechazar Solicitud de Cesión'}
            </button>
          ) : (
            <div />
          )}

          <button
            type="button"
            className="swap-btn swap-btn--outline"
            onClick={(event) => { if (event.target === event.currentTarget) onClose(); }}
          >
            Cerrar
          </button>
        </div>
      </div>

      {/* Modal de Aprobación en Dos Fases */}
      {selectedClaimForApproval && drop && (
        <ApproveShiftDropModal
          isOpen={true}
          onClose={() => setSelectedClaimForApproval(null)}
          drop={drop}
          claim={selectedClaimForApproval}
          timeZone={timeZone}
          onApproved={() => {
            fetchDetail();
            onDropUpdated();
          }}
        />
      )}
    </ModalBackdrop>
  );
}
