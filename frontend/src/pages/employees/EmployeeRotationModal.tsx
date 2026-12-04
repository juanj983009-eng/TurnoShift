import { SuccessNotice } from '../../components/common/SuccessNotice';
/**
 * TurnoShift — Employee Rotation Subscriptions Modal (Bloque 6 - Entrega 6.4)
 * Consulta, asignación y retiro de suscripciones a ciclos rotativos para un colaborador.
 */

import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, type FormEvent } from 'react';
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
  IconPlus
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './EmployeeRotationModal.css';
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

  return (
    <ModalBackdrop
      tone="violet"
      onClose={isSubmitting ? undefined : onClose}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) onClose();
      }}
      className="catalog-dialog-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="rot-modal-title"
    >
      <div className="catalog-dialog-card employee-rotation-dialog">
        {/* Cabecera */}
        <div className="catalog-dialog-header employee-rotation__header">
          <div className="employee-rotation__identity">
            <div className="employee-rotation__icon" aria-hidden="true">
              <IconRefresh size={20} />
            </div>
            <div>
              <h2 id="rot-modal-title" className="catalog-dialog-title" style={{ margin: 0 }}>
                Ciclos rotativos
              </h2>
              <p className="employee-rotation__subtitle">
                {employee.displayName} · {employee.code || 'Sin código'} · {positions.find((p) => p.id === employee.positionId)?.name || 'Sin puesto'}
              </p>
            </div>
          </div>
          <button
            type="button"
            className="catalog-dialog-close-btn employee-rotation__close"
            onClick={onClose}
            aria-label="Cerrar modal"
            disabled={isSubmitting}
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Contenido */}
        <div className="catalog-dialog-body employee-rotation__body">
          {generalError && (
            <div className="vacation-banner vacation-banner--error" style={{ marginBottom: '16px' }} role="alert">
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
                <IconAlertTriangle size={18} />
                {generalError}
              </span>
            </div>
          )}

          <SuccessNotice message={successNotice} onDismiss={() => setSuccessNotice(null)} />

          {/* Botón o Formulario de Asignación */}
          {!isFormOpen ? (
            <div className="employee-rotation__toolbar">
              <div className="employee-rotation__section-title">Ciclos asignados <span>{subscriptions.length}</span></div>
              {(isAdmin || isSupervisor) && (
                <button
                  type="button"
                  className="employee-rotation__button employee-rotation__button--primary"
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
            <div className="employee-rotation__form-panel">
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '12px' }}>
                <h4 style={{ margin: 0, fontSize: '14px', fontWeight: 600 }}>
                  Asignar ciclo rotativo
                </h4>
                <button
                  type="button"
                  className="employee-rotation__form-close"
                  aria-label="Cerrar formulario de asignación"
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

              <form onSubmit={handleAssign} className="employee-rotation__form">
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label htmlFor="rotation-pattern" className="config-field__label">Patrón del ciclo *</label>
                    <select
                      id="rotation-pattern"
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
                          {p.name} · {p.cycleLengthDays} días
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label htmlFor="rotation-site" className="config-field__label">Sede *</label>
                    <select
                      id="rotation-site"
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
                    <label className="config-field__label">Fecha de referencia del ciclo *</label>
                    <DatePicker
                      className="config-field__input"
                      aria-label="Fecha de referencia del ciclo" value={anchorDate}
                      onSelectDate={(value) => setAnchorDate(value)}
                      required
                    />
                    <small style={{ fontSize: '11px', color: 'var(--muted)' }}>
                      Fecha que sirve de referencia para el ciclo.
                    </small>
                  </div>

                  <div>
                    <label htmlFor="rotation-offset" className="config-field__label">Desfase inicial *</label>
                    <input
                      id="rotation-offset"
                      type="number"
                      min={0}
                      max={maxPhaseOffset}
                      className="config-field__input"
                      value={phaseOffset}
                      onChange={(e) => setPhaseOffset(parseInt(e.target.value, 10) || 0)}
                      required
                    />
                    <small style={{ fontSize: '11px', color: 'var(--muted)' }}>
                      Desfase permitido: de 0 a {maxPhaseOffset} días.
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
                      placeholder="Sin fecha de fin"
                    />
                  </div>
                </div>

                <div>
                  <label htmlFor="rotation-position" className="config-field__label">Puesto específico (opcional)</label>
                  <select
                    id="rotation-position"
                    className="config-field__input"
                    value={customPositionId}
                    onChange={(e) => setCustomPositionId(e.target.value)}
                  >
                    <option value="">Usar puesto del ciclo o del colaborador</option>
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
                    className="employee-rotation__button employee-rotation__button--secondary"
                    onClick={() => setIsFormOpen(false)}
                    disabled={isSubmitting}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="employee-rotation__button employee-rotation__button--primary"
                    disabled={isSubmitting}
                  >
                    {isSubmitting ? 'Asignando...' : 'Guardar asignación'}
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
          ) : subscriptions.length === 0 && isFormOpen ? null : subscriptions.length === 0 ? (
            <div className="employee-rotation__empty">
              <span className="employee-rotation__empty-icon" aria-hidden="true"><IconRefresh size={21} /></span>
              <strong>Sin ciclos asignados</strong>
              <p>Este colaborador aún no tiene ciclos rotativos registrados.</p>
              {patterns.length === 0 && (isAdmin || isSupervisor) && <small>Primero crea un ciclo rotativo en Configuración.</small>}
            </div>
          ) : (
            <div className="employee-rotation__table-wrap">
              <table className="employee-rotation__table">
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
                  {subscriptions.map((sub) => {
                    const matchedPattern = patterns.find((p) => p.id === sub.patternId);
                    const matchedSite = sites.find((s) => s.id === sub.siteId);
                    const patternName = sub.patternName || matchedPattern?.name || 'Ciclo rotativo';
                    const cycleDays = sub.patternCycleLengthDays ?? matchedPattern?.cycleLengthDays;
                    const siteName = sub.siteName || matchedSite?.name || 'Sede asignada';
                    const isSubActive = (sub as { isActive?: boolean }).isActive ?? sub.active;
                    return (
                    <tr key={sub.id}>
                      <td>
                        <strong>{patternName}</strong>
                        <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                          {cycleDays !== undefined ? `Ciclo de ${cycleDays} días` : 'Ciclo rotativo'}
                        </div>
                      </td>
                      <td>{siteName}</td>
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
                        <span className={`employee-rotation__badge ${isSubActive ? 'employee-rotation__badge--active' : 'employee-rotation__badge--inactive'}`}>
                          {isSubActive ? 'Activa' : 'Inactiva'}
                        </span>
                      </td>
                      {(isAdmin || isSupervisor) && (
                        <td style={{ textAlign: 'right' }}>
                          <button
                            type="button"
                            className="employee-rotation__retire-btn"
                            onClick={() => handleDeleteSubscription({ ...sub, patternName })}
                            title="Retirar suscripción"
                          >
                            <IconClose size={12} />
                            Retirar
                          </button>
                        </td>
                      )}
                    </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Pie */}
        <div className="catalog-dialog-footer employee-rotation__footer">
          <button
            type="button"
            className="employee-rotation__button employee-rotation__button--secondary"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cerrar
          </button>
        </div>
      </div>
    </ModalBackdrop>
  );
}
