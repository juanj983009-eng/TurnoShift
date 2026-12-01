/**
 * TurnoShift — Employee Rotation Subscriptions Modal (Bloque 6 - Entrega 6.4)
 * Consulta, asignación y retiro de suscripciones a ciclos rotativos para un colaborador.
 */

import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { rotationApi } from '../../api/rotationApi';
import { positionApi } from '../../api/positionApi';
import { organizationApi } from '../../api/organizationApi';
import type { EmployeeResponse } from '../../types/employee';
import type {
  EmployeeRotationSubscriptionResponse,
  RotationPatternResponse,
  CreateRotationSubscriptionRequest
} from '../../types/rotation';
import type { PositionResponse } from '../../types/position';
import type { SiteResponse } from '../../types/organization';
import { ApiProblemError } from '../../types/api';
import {
  IconClose,
  IconRefresh,
  IconAlertTriangle,
  IconCheck,
  IconPlus
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface EmployeeRotationModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly employee: EmployeeResponse | null;
  readonly isAdmin: boolean;
  readonly isSupervisor: boolean;
  readonly timeZone?: string;
}

export function EmployeeRotationModal({
  isOpen,
  onClose,
  employee,
  isAdmin,
  isSupervisor
}: EmployeeRotationModalProps) {
  if (!isOpen || !employee) return null;

  const [subscriptions, setSubscriptions] = useState<EmployeeRotationSubscriptionResponse[]>([]);
  const [patterns, setPatterns] = useState<RotationPatternResponse[]>([]);
  const [sites, setSites] = useState<SiteResponse[]>([]);
  const [positions, setPositions] = useState<PositionResponse[]>([]);

  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [successNotice, setSuccessNotice] = useState<string | null>(null);

  // Formulario Asignar
  const [isFormOpen, setIsFormOpen] = useState<boolean>(false);
  const [selectedPatternId, setSelectedPatternId] = useState<string>('');
  const [selectedSiteId, setSelectedSiteId] = useState<string>(employee.siteId || '');
  const [anchorDate, setAnchorDate] = useState<string>(() => new Date().toISOString().slice(0, 10));
  const [phaseOffset, setPhaseOffset] = useState<number>(0);
  const [validFrom, setValidFrom] = useState<string>(() => new Date().toISOString().slice(0, 10));
  const [validUntil, setValidUntil] = useState<string>('');
  const [customPositionId, setCustomPositionId] = useState<string>('');

  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  // Cargar datos
  const loadData = async () => {
    setIsLoading(true);
    setGeneralError(null);
    try {
      const [subsData, patternsData, sitesData, posData] = await Promise.all([
        rotationApi.getRotationSubscriptions({ employeeId: employee.id }),
        rotationApi.getRotationPatterns({ activeOnly: true }),
        organizationApi.listSites().catch(() => []),
        positionApi.getPositions(true).catch(() => [])
      ]);
      setSubscriptions(subsData);
      setPatterns(patternsData);
      setSites(sitesData);
      setPositions(posData);

      if (patternsData.length > 0 && !selectedPatternId) {
        setSelectedPatternId(patternsData[0].id);
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No se pudieron cargar las suscripciones a ciclos rotativos.');
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, [employee.id]);

  const selectedPattern = patterns.find((p) => p.id === selectedPatternId);
  const maxPhaseOffset = selectedPattern ? Math.max(0, selectedPattern.cycleLengthDays - 1) : 0;

  // Enviar Asignación
  const handleAssign = async (e: FormEvent) => {
    e.preventDefault();
    if (isSubmitting || !employee) return;

    if (!selectedPatternId) {
      setSubmitError('Debes seleccionar un patrón rotativo.');
      return;
    }

    if (!selectedSiteId) {
      setSubmitError('Debes seleccionar la sede de la suscripción.');
      return;
    }

    if (!anchorDate) {
      setSubmitError('La fecha de anclaje es obligatoria.');
      return;
    }

    if (phaseOffset < 0 || phaseOffset > maxPhaseOffset) {
      setSubmitError(`El desfase debe estar entre 0 y ${maxPhaseOffset} días para este ciclo.`);
      return;
    }

    if (!validFrom) {
      setSubmitError('La fecha de inicio de vigencia es obligatoria.');
      return;
    }

    if (validUntil && validUntil < validFrom) {
      setSubmitError('La fecha de fin de vigencia no puede ser anterior al inicio.');
      return;
    }

    setIsSubmitting(true);
    setSubmitError(null);

    const req: CreateRotationSubscriptionRequest = {
      siteId: selectedSiteId,
      employeeId: employee.id,
      patternId: selectedPatternId,
      anchorDate,
      phaseOffsetDays: phaseOffset,
      validFrom,
      validUntil: validUntil.trim().length > 0 ? validUntil : null,
      customPositionId: customPositionId.trim().length > 0 ? customPositionId : null
    };

    try {
      await rotationApi.createRotationSubscription(req);
      setSuccessNotice('Suscripción al ciclo rotativo asignada exitosamente.');
      setIsFormOpen(false);
      setValidUntil('');
      setPhaseOffset(0);
      await loadData();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setSubmitError(err.detail || err.title);
      } else {
        setSubmitError('Error al asignar la suscripción rotativa.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Retirar suscripción
  const handleDeleteSubscription = async (sub: EmployeeRotationSubscriptionResponse) => {
    if (!window.confirm(`¿Retirar suscripción al patrón '${sub.patternName}' para ${employee.displayName}?`)) {
      return;
    }
    setGeneralError(null);
    setSuccessNotice(null);
    try {
      await rotationApi.deleteRotationSubscription(sub.id);
      setSuccessNotice(`Suscripción al patrón '${sub.patternName}' retirada.`);
      await loadData();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No se pudo retirar la suscripción.');
      }
    }
  };

  return createPortal(
    <ModalBackdrop tone="violet" className="catalog-dialog-backdrop" role="dialog" aria-modal="true" aria-labelledby="rot-modal-title">
      <div className="catalog-dialog-card" style={{ maxWidth: '780px', maxHeight: '90vh' }}>
        {/* Cabecera */}
        <div className="catalog-dialog-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
            <div
              style={{
                width: '36px',
                height: '36px',
                borderRadius: '8px',
                backgroundColor: '#e0e7ff',
                color: '#3730a3',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center'
              }}
            >
              <IconRefresh size={20} />
            </div>
            <div>
              <h2 id="rot-modal-title" className="catalog-dialog-title" style={{ margin: 0 }}>
                Ciclos Rotativos — {employee.displayName}
              </h2>
              <p style={{ margin: '2px 0 0 0', fontSize: '13px', color: 'var(--muted)' }}>
                Código: {employee.code || 'N/A'} • Puesto Principal: {positions.find((p) => p.id === employee.positionId)?.name || 'Sin puesto'}
              </p>
            </div>
          </div>
          <button
            type="button"
            className="catalog-dialog-close-btn"
            onClick={onClose}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Contenido */}
        <div className="catalog-dialog-body" style={{ overflowY: 'auto', padding: '20px' }}>
          {generalError && (
            <div className="vacation-banner vacation-banner--error" style={{ marginBottom: '16px' }} role="alert">
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
                <IconAlertTriangle size={18} />
                {generalError}
              </span>
            </div>
          )}

          {successNotice && (
            <div className="vacation-banner vacation-banner--success" style={{ marginBottom: '16px' }} role="status">
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
                <IconCheck size={18} />
                {successNotice}
              </span>
            </div>
          )}

          {/* Botón o Formulario de Asignación */}
          {!isFormOpen ? (
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '16px' }}>
              <span style={{ fontSize: '14px', fontWeight: 600 }}>
                Suscripciones configuradas ({subscriptions.length})
              </span>
              {(isAdmin || isSupervisor) && (
                <button
                  type="button"
                  className="planning-btn planning-btn--primary"
                  style={{ fontSize: '13px', padding: '6px 12px' }}
                  onClick={() => {
                    setIsFormOpen(true);
                    setSubmitError(null);
                  }}
                  disabled={patterns.length === 0}
                >
                  <IconPlus size={14} />
                  Asignar a ciclo rotativo
                </button>
              )}
            </div>
          ) : (
            <div
              style={{
                backgroundColor: 'var(--bg-subtle, #f9fafb)',
                border: '1px solid var(--border-subtle)',
                borderRadius: '8px',
                padding: '16px',
                marginBottom: '20px'
              }}
            >
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '12px' }}>
                <h4 style={{ margin: 0, fontSize: '14px', fontWeight: 600 }}>
                  Nueva Suscripción a Ciclo Rotativo
                </h4>
                <button
                  type="button"
                  className="break-types-btn-action"
                  onClick={() => setIsFormOpen(false)}
                  disabled={isSubmitting}
                >
                  <IconClose size={14} />
                </button>
              </div>

              {submitError && (
                <div className="vacation-banner vacation-banner--error" style={{ marginBottom: '12px' }}>
                  <IconAlertTriangle size={16} />
                  <span>{submitError}</span>
                </div>
              )}

              <form onSubmit={handleAssign} style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label className="config-field__label">Patrón del ciclo *</label>
                    <select
                      className="config-field__input"
                      value={selectedPatternId}
                      onChange={(e) => {
                        setSelectedPatternId(e.target.value);
                        setPhaseOffset(0);
                      }}
                      required
                    >
                      {patterns.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name} ({p.cycleLengthDays} días — {p.workDaysCount}T/{p.restDaysCount}D)
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label className="config-field__label">Sede de prestación *</label>
                    <select
                      className="config-field__input"
                      value={selectedSiteId}
                      onChange={(e) => setSelectedSiteId(e.target.value)}
                      required
                    >
                      {sites.map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.name} ({s.code})
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label className="config-field__label">Fecha de anclaje (Día 0 de referencia) *</label>
                    <DatePicker
                      className="config-field__input"
                      aria-label="Fecha de anclaje" value={anchorDate}
                      onSelectDate={(value) => setAnchorDate(value)}
                      required
                    />
                    <small style={{ fontSize: '11px', color: 'var(--muted)' }}>
                      Fecha civil de anclaje del ciclo en la zona horaria institucional.
                    </small>
                  </div>

                  <div>
                    <label className="config-field__label">Desfase de fase (0 a {maxPhaseOffset} días) *</label>
                    <input
                      type="number"
                      min={0}
                      max={maxPhaseOffset}
                      className="config-field__input"
                      value={phaseOffset}
                      onChange={(e) => setPhaseOffset(parseInt(e.target.value, 10) || 0)}
                      required
                    />
                    <small style={{ fontSize: '11px', color: 'var(--muted)' }}>
                      Índice del ciclo en que inicia el colaborador en la fecha de anclaje.
                    </small>
                  </div>
                </div>

                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label className="config-field__label">Vigente desde *</label>
                    <DatePicker
                      className="config-field__input"
                      aria-label="Vigente desde" value={validFrom}
                      onSelectDate={(value) => setValidFrom(value)}
                      required
                    />
                  </div>

                  <div>
                    <label className="config-field__label">Vigente hasta (opcional)</label>
                    <DatePicker
                      className="config-field__input"
                      aria-label="Vigente hasta" value={validUntil}
                      onSelectDate={(value) => setValidUntil(value)}
                      placeholder="Dejar vacío para vigencia indefinida"
                    />
                  </div>
                </div>

                <div>
                  <label className="config-field__label">Puesto específico (opcional)</label>
                  <select
                    className="config-field__input"
                    value={customPositionId}
                    onChange={(e) => setCustomPositionId(e.target.value)}
                  >
                    <option value="">Conservar puesto del patrón o principal del colaborador</option>
                    {positions.map((p) => (
                      <option key={p.id} value={p.id}>
                        {p.name}
                      </option>
                    ))}
                  </select>
                </div>

                <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '8px', marginTop: '8px' }}>
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    onClick={() => setIsFormOpen(false)}
                    disabled={isSubmitting}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="planning-btn planning-btn--primary"
                    disabled={isSubmitting}
                  >
                    {isSubmitting ? 'Asignando...' : 'Guardar suscripción'}
                  </button>
                </div>
              </form>
            </div>
          )}

          {/* Tabla de suscripciones */}
          {isLoading ? (
            <div style={{ textAlign: 'center', padding: '24px', color: 'var(--muted)' }}>
              Cargando historial de suscripciones rotativas...
            </div>
          ) : subscriptions.length === 0 ? (
            <div style={{ textAlign: 'center', padding: '24px', color: 'var(--muted)', border: '1px dashed var(--border-subtle)', borderRadius: '8px' }}>
              Este colaborador no tiene suscripciones a ciclos rotativos activas o registradas.
            </div>
          ) : (
            <div className="rotation-patterns-table-wrapper">
              <table className="rotation-patterns-table">
                <thead>
                  <tr>
                    <th>Patrón / Ciclo</th>
                    <th>Sede</th>
                    <th>Anclaje / Desfase</th>
                    <th>Vigencia</th>
                    <th>Estado</th>
                    {(isAdmin || isSupervisor) && <th style={{ textAlign: 'right' }}>Acción</th>}
                  </tr>
                </thead>
                <tbody>
                  {subscriptions.map((sub) => (
                    <tr key={sub.id}>
                      <td>
                        <strong>{sub.patternName}</strong>
                        <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                          Ciclo de {sub.patternCycleLengthDays} días
                        </div>
                      </td>
                      <td>{sub.siteName || 'Sede asignada'}</td>
                      <td>
                        <div style={{ fontSize: '12px' }}>
                          Anclaje: <strong>{sub.anchorDate}</strong>
                        </div>
                        <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                          Desfase: Día {sub.phaseOffsetDays}
                        </div>
                      </td>
                      <td>
                        <div style={{ fontSize: '12px' }}>
                          Desde: {sub.validFrom}
                        </div>
                        <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                          {sub.validUntil ? `Hasta: ${sub.validUntil}` : 'Indefinida'}
                        </div>
                      </td>
                      <td>
                        <span className={`rotation-badge ${sub.active ? 'rotation-badge--active' : 'rotation-badge--inactive'}`}>
                          {sub.active ? 'Activa' : 'Inactiva'}
                        </span>
                      </td>
                      {(isAdmin || isSupervisor) && (
                        <td style={{ textAlign: 'right' }}>
                          <button
                            type="button"
                            className="break-types-btn-action"
                            style={{ color: 'var(--danger-text, #991b1b)' }}
                            onClick={() => handleDeleteSubscription(sub)}
                            title="Retirar suscripción"
                          >
                            <IconClose size={12} />
                            Retirar
                          </button>
                        </td>
                      )}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Pie */}
        <div className="catalog-dialog-footer">
          <button
            type="button"
            className="planning-btn planning-btn--secondary"
            onClick={onClose}
          >
            Cerrar
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
