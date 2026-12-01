/**
 * TurnoShift — Rotation Patterns Management Section (Bloque 6 - Entrega 6.4)
 * Administración del catálogo organizacional de ciclos rotativos y editor visual.
 */

import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import { useState, useEffect, type FormEvent } from 'react';
import { rotationApi } from '../../api/rotationApi';
import { positionApi } from '../../api/positionApi';
import { organizationApi } from '../../api/organizationApi';
import type {
  RotationPatternResponse,
  RotationPatternDay,
  RotationPatternDayBreak,
  CreateRotationPatternRequest,
  UpdateRotationPatternRequest
} from '../../types/rotation';
import type { PositionResponse } from '../../types/position';
import type { SiteResponse } from '../../types/organization';
import { ApiProblemError } from '../../types/api';
import {
  IconRefresh,
  IconPlus,
  IconEdit,
  IconClose,
  IconCheck,
  IconAlertTriangle
} from '../../components/common/Icons';
import './RotationPatternsSection.css';

interface RotationPatternsSectionProps {
  isAdmin: boolean;
}

function timeToMinutes(timeStr: string): number {
  const [h, m] = timeStr.split(':').map(Number);
  return (h || 0) * 60 + (m || 0);
}

function breakStartTime(shiftStart: string, offsetMinutes: number): string {
  const minutes = (timeToMinutes(shiftStart) + offsetMinutes) % 1440;
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
}

function RotationTimePicker({ value, onChange, label }: {
  value: string;
  onChange: (value: string) => void;
  label: string;
}) {
  const [hour, minute] = value.split(':');
  return (
    <div className="rotation-time-picker" role="group" aria-label={label}>
      <select aria-label={`Hora de ${label}`} value={hour} onChange={(event) => onChange(`${event.target.value}:${minute}`)}>
        {Array.from({ length: 24 }, (_, number) => {
          const option = String(number).padStart(2, '0');
          return <option key={option} value={option}>{option}</option>;
        })}
      </select>
      <span aria-hidden="true">:</span>
      <select aria-label={`Minutos de ${label}`} value={minute} onChange={(event) => onChange(`${hour}:${event.target.value}`)}>
        {Array.from({ length: 60 }, (_, number) => {
          const option = String(number).padStart(2, '0');
          return <option key={option} value={option}>{option}</option>;
        })}
      </select>
    </div>
  );
}

export default function RotationPatternsSection({ isAdmin }: RotationPatternsSectionProps) {
  const [patterns, setPatterns] = useState<RotationPatternResponse[]>([]);
  const [positions, setPositions] = useState<PositionResponse[]>([]);
  const [sites, setSites] = useState<SiteResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // ── Modal Estado ──────────────────────────────────────────────────────────
  const [isModalOpen, setIsModalOpen] = useState<boolean>(false);
  const [editingPattern, setEditingPattern] = useState<RotationPatternResponse | null>(null);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [modalError, setModalError] = useState<string | null>(null);

  // ── Campos del Formulario ────────────────────────────────────────────────
  const [formName, setFormName] = useState<string>('');
  const [formDesc, setFormDesc] = useState<string>('');
  const [formSiteId, setFormSiteId] = useState<string>('');
  const [formCycleLength, setFormCycleLength] = useState<number>(7);
  const [formDays, setFormDays] = useState<RotationPatternDay[]>([]);
  const [selectedDay, setSelectedDay] = useState(0);

  // ── Carga Inicial ────────────────────────────────────────────────────────
  const loadData = async () => {
    setIsLoading(true);
    setGeneralError(null);
    try {
      const [patternsData, posData, sitesData] = await Promise.all([
        rotationApi.getRotationPatterns(),
        positionApi.getPositions(true),
        organizationApi.listSites().catch(() => [])
      ]);
      setPatterns(patternsData);
      setPositions(posData);
      setSites(sitesData);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No se pudo cargar el catálogo de patrones rotativos.');
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, []);

  // ── Inicializar Formulario para Crear / Editar ───────────────────────────
  const handleOpenCreate = () => {
    setSelectedDay(0);
    setEditingPattern(null);
    setFormName('');
    setFormDesc('');
    setFormSiteId('');
    setFormCycleLength(7);

    const defaultPosId = positions[0]?.id || null;
    const initialDays: RotationPatternDay[] = [];
    for (let i = 0; i < 7; i++) {
      const isWork = i < 5;
      initialDays.push({
        dayIndex: i,
        isWorkDay: isWork,
        startTime: isWork ? '08:00' : null,
        endDayOffset: 0,
        endTime: isWork ? '16:00' : null,
        durationMinutes: isWork ? 480 : 0,
        positionId: isWork ? defaultPosId : null,
        breaks: isWork
          ? [
              {
                breakType: 'ALMUERZO',
                startOffsetMinutes: 240,
                durationMinutes: 30,
                isComputable: false,
                reducesCoverage: true
              }
            ]
          : []
      });
    }
    setFormDays(initialDays);
    setModalError(null);
    setIsModalOpen(true);
  };

  const handleOpenEdit = (pat: RotationPatternResponse) => {
    setSelectedDay(0);
    setEditingPattern(pat);
    setFormName(pat.name);
    setFormDesc(pat.description || '');
    setFormSiteId(pat.siteId || '');
    setFormCycleLength(pat.cycleLengthDays);
    setFormDays(
      pat.days.map((d) => ({
        ...d,
        breaks: d.breaks ? d.breaks.map((b) => ({ ...b })) : []
      }))
    );
    setModalError(null);
    setIsModalOpen(true);
  };

  // ── Ajustar Longitud del Ciclo ───────────────────────────────────────────
  const handleCycleLengthChange = (newLen: number) => {
    if (newLen < 1 || newLen > 365) return;
    setFormCycleLength(newLen);
    setSelectedDay((current) => Math.min(current, newLen - 1));
    const defaultPosId = positions[0]?.id || null;

    setFormDays((prev) => {
      if (newLen === prev.length) return prev;
      if (newLen < prev.length) {
        return prev.slice(0, newLen);
      }
      const added: RotationPatternDay[] = [];
      for (let i = prev.length; i < newLen; i++) {
        added.push({
          dayIndex: i,
          isWorkDay: false,
          startTime: null,
          endDayOffset: 0,
          endTime: null,
          durationMinutes: 0,
          positionId: defaultPosId,
          breaks: []
        });
      }
      return [...prev, ...added];
    });
  };

  // ── Mutaciones de Días ───────────────────────────────────────────────────
  const updateDay = (dayIndex: number, updater: (d: RotationPatternDay) => RotationPatternDay) => {
    setFormDays((prev) => prev.map((d) => (d.dayIndex === dayIndex ? updater(d) : d)));
  };

  const addBreakToDay = (dayIndex: number) => {
    updateDay(dayIndex, (d) => ({
      ...d,
      breaks: [
        ...d.breaks,
        {
          breakType: 'DESCANSO',
          startOffsetMinutes: 120,
          durationMinutes: 15,
          isComputable: false,
          reducesCoverage: true
        }
      ]
    }));
  };

  const removeBreakFromDay = (dayIndex: number, breakIdx: number) => {
    updateDay(dayIndex, (d) => ({
      ...d,
      breaks: d.breaks.filter((_, idx) => idx !== breakIdx)
    }));
  };

  const updateBreakInDay = (
    dayIndex: number,
    breakIdx: number,
    updater: (b: RotationPatternDayBreak) => RotationPatternDayBreak
  ) => {
    updateDay(dayIndex, (d) => ({
      ...d,
      breaks: d.breaks.map((b, idx) => (idx === breakIdx ? updater(b) : b))
    }));
  };

  // ── Guardar Patrón ───────────────────────────────────────────────────────
  const handleSavePattern = async (e: FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    if (!formName.trim()) {
      setModalError('El nombre del patrón es obligatorio.');
      return;
    }

    if (formDays.length !== formCycleLength) {
      setModalError(`El número de días configurados (${formDays.length}) no coincide con la longitud (${formCycleLength}).`);
      return;
    }

    // Validar cada día de trabajo
    const processedDays: RotationPatternDay[] = [];
    for (const d of formDays) {
      if (!d.isWorkDay) {
        processedDays.push({
          ...d,
          startTime: null,
          endDayOffset: 0,
          endTime: null,
          durationMinutes: 0,
          positionId: null,
          breaks: []
        });
        continue;
      }

      if (!d.startTime || !d.endTime) {
        setSelectedDay(d.dayIndex);
        setModalError(`El día ${d.dayIndex + 1} de trabajo debe tener hora de inicio y fin.`);
        return;
      }

      if (!d.positionId) {
        setSelectedDay(d.dayIndex);
        setModalError(`El día ${d.dayIndex + 1} de trabajo debe tener un puesto asignado.`);
        return;
      }

      const startMin = timeToMinutes(d.startTime);
      const endMin = timeToMinutes(d.endTime);
      let duration: number;
      if (d.endDayOffset === 1) {
        duration = 1440 - startMin + endMin;
      } else {
        duration = endMin - startMin;
      }

      if (duration <= 0) {
        setSelectedDay(d.dayIndex);
        setModalError(`El turno del día ${d.dayIndex + 1} tiene duración inválida (<= 0 min). Si cruza medianoche, activa 'Turno nocturno'.`);
        return;
      }

      // Validar pausas
      for (const b of d.breaks) {
        if (!b.breakType.trim()) {
          setSelectedDay(d.dayIndex);
          setModalError(`Indica el tipo de pausa del día ${d.dayIndex + 1}.`);
          return;
        }
        if (b.startOffsetMinutes < 0) {
          setSelectedDay(d.dayIndex);
          setModalError(`La pausa '${b.breakType}' del día ${d.dayIndex + 1} no puede iniciar antes del inicio del turno.`);
          return;
        }
        if (!Number.isInteger(b.durationMinutes) || b.durationMinutes <= 0) {
          setSelectedDay(d.dayIndex);
          setModalError(`La pausa '${b.breakType}' del día ${d.dayIndex + 1} debe durar al menos 1 minuto.`);
          return;
        }
        if (b.startOffsetMinutes + b.durationMinutes > duration) {
          setSelectedDay(d.dayIndex);
          setModalError(`La pausa '${b.breakType}' del día ${d.dayIndex + 1} excede el final del turno (${duration} min).`);
          return;
        }
      }

      // Comprobar solapamiento entre pausas del mismo día
      for (let i = 0; i < d.breaks.length; i++) {
        for (let j = i + 1; j < d.breaks.length; j++) {
          const b1 = d.breaks[i];
          const b2 = d.breaks[j];
          const start1 = b1.startOffsetMinutes;
          const end1 = start1 + b1.durationMinutes;
          const start2 = b2.startOffsetMinutes;
          const end2 = start2 + b2.durationMinutes;
          if (start1 < end2 && start2 < end1) {
            setSelectedDay(d.dayIndex);
            setModalError(`Las pausas en el día ${d.dayIndex + 1} se solapan en el tiempo.`);
            return;
          }
        }
      }

      processedDays.push({
        ...d,
        durationMinutes: duration
      });
    }

    setIsSubmitting(true);
    setModalError(null);

    try {
      if (editingPattern) {
        const updateReq: UpdateRotationPatternRequest = {
          siteId: formSiteId.trim().length > 0 ? formSiteId : null,
          name: formName.trim(),
          description: formDesc.trim().length > 0 ? formDesc.trim() : null,
          isActive: true,
          days: processedDays
        };
        await rotationApi.updateRotationPattern(editingPattern.id, updateReq);
        setSuccessMessage(`Patrón '${formName}' actualizado exitosamente.`);
      } else {
        const createReq: CreateRotationPatternRequest = {
          siteId: formSiteId.trim().length > 0 ? formSiteId : null,
          name: formName.trim(),
          description: formDesc.trim().length > 0 ? formDesc.trim() : null,
          cycleLengthDays: formCycleLength,
          days: processedDays
        };
        await rotationApi.createRotationPattern(createReq);
        setSuccessMessage(`Patrón '${formName}' creado exitosamente.`);
      }

      setIsModalOpen(false);
      await loadData();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setModalError(err.detail || err.title);
      } else {
        setModalError('Ocurrió un error al guardar el patrón rotativo.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // ── Eliminar Patrón ──────────────────────────────────────────────────────
  const handleDeletePattern = async (pat: RotationPatternResponse) => {
    if (!window.confirm(`¿Estás seguro de eliminar el patrón rotativo '${pat.name}'?`)) {
      return;
    }
    setGeneralError(null);
    setSuccessMessage(null);
    try {
      await rotationApi.deleteRotationPattern(pat.id);
      setSuccessMessage(`Patrón '${pat.name}' eliminado.`);
      await loadData();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No fue posible eliminar el patrón.');
      }
    }
  };

  return (
    <section className="rotation-patterns-section rotation-patterns-section--lilac" aria-labelledby="rotation-patterns-title">
      <div className="rotation-patterns-section__header rotation-patterns-section__header--compact">
        <div className="rotation-patterns-section__title-group rotation-patterns-section__title-group--inline">
          <div className="rotation-patterns-section__icon-box" aria-hidden="true">
            <IconRefresh size={20} />
          </div>
          <h2 id="rotation-patterns-title" className="rotation-patterns-section__title">
            Ciclos rotativos
          </h2>
        </div>
      </div>

      {generalError && (
        <div className="rotation-patterns-banner rotation-patterns-banner--error" role="alert">
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
            <IconAlertTriangle size={18} />
            {generalError}
          </span>
          <button
            type="button"
            className="break-types-btn-action"
            onClick={() => setGeneralError(null)}
            aria-label="Cerrar mensaje de error"
          >
            <IconClose size={14} />
          </button>
        </div>
      )}

      {successMessage && (
        <div className="rotation-patterns-banner rotation-patterns-banner--success" role="status">
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
            <IconCheck size={18} />
            {successMessage}
          </span>
          <button
            type="button"
            className="break-types-btn-action"
            onClick={() => setSuccessMessage(null)}
            aria-label="Cerrar mensaje de éxito"
          >
            <IconClose size={14} />
          </button>
        </div>
      )}

      {isLoading ? (
        <p className="rotation-patterns-empty-text">Cargando ciclos...</p>
      ) : patterns.length === 0 ? (
        <div className="rotation-patterns-empty-state">
          <p className="rotation-patterns-empty-text">Aún no hay ciclos</p>
          {isAdmin && (
            <button
              type="button"
              className="config-btn-save rotation-patterns-new-btn"
              onClick={handleOpenCreate}
            >
              <IconPlus size={16} />
              <span>Nuevo ciclo</span>
            </button>
          )}
        </div>
      ) : (
        <div className="rotation-patterns-compact-wrap">
          <ul className="rotation-patterns-compact-list">
            {patterns.map((pat) => (
              <li key={pat.id} className="rotation-patterns-compact-item">
                <span className="rotation-patterns-compact-item__label">
                  <strong>{pat.name}</strong> · {pat.cycleLengthDays} días
                </span>
                {isAdmin && (
                  <button
                    type="button"
                    className="break-types-btn-action rotation-patterns-compact-item__edit"
                    onClick={() => handleOpenEdit(pat)}
                    aria-label={`Editar ciclo ${pat.name}`}
                  >
                    <IconEdit size={14} />
                    <span>Editar</span>
                  </button>
                )}
              </li>
            ))}
          </ul>
          {isAdmin && (
            <div className="rotation-patterns-compact-footer">
              <button
                type="button"
                className="config-btn-save rotation-patterns-new-btn"
                onClick={handleOpenCreate}
              >
                <IconPlus size={16} />
                <span>Nuevo ciclo</span>
              </button>
            </div>
          )}
        </div>
      )}

      {/* Modal Editor Visual de Ciclos */}
      {isModalOpen && (
        <ModalBackdrop className="rotation-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="modal-pattern-title">
          <div className="rotation-modal">
            <div className="rotation-modal__header">
              <div className="rotation-modal__heading">
                <span className="rotation-modal__icon" aria-hidden="true"><IconRefresh size={20} /></span>
                <div>
                  <h3 id="modal-pattern-title">
                    {editingPattern ? `Editar ciclo rotativo: ${editingPattern.name}` : 'Nuevo ciclo rotativo'}
                  </h3>
                  <p>Define la secuencia de trabajo y descanso del equipo.</p>
                </div>
              </div>
              <button
                type="button"
                className="break-types-btn-action"
                onClick={() => setIsModalOpen(false)}
                disabled={isSubmitting}
                aria-label="Cerrar modal"
              >
                <IconClose size={18} />
              </button>
            </div>

            <form onSubmit={handleSavePattern} style={{ display: 'flex', flexDirection: 'column', flex: 1, overflow: 'hidden' }}>
              <div className="rotation-modal__body">
                {modalError && (
                  <div className="rotation-patterns-banner rotation-patterns-banner--error" role="alert">
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
                      <IconAlertTriangle size={18} />
                      {modalError}
                    </span>
                  </div>
                )}

                <div className="rotation-modal__fields">
                  <div>
                    <label className="config-field__label" htmlFor="pat-name">
                      Nombre del ciclo *
                    </label>
                    <input
                      id="pat-name"
                      className="config-field__input"
                      value={formName}
                      onChange={(e) => setFormName(e.target.value)}
                      placeholder="Ej. Ciclo 5x2 Turno Mañana / Tarde"
                      required
                      maxLength={150}
                    />
                  </div>

                  <div>
                    <label className="config-field__label" htmlFor="pat-site">
                      Ámbito de aplicación
                    </label>
                    <select
                      id="pat-site"
                      className="config-field__input"
                      value={formSiteId}
                      onChange={(e) => setFormSiteId(e.target.value)}
                    >
                      <option value="">Toda la organización (Corporativo)</option>
                      {sites.map((s) => (
                        <option key={s.id} value={s.id}>
                          Sede: {s.name} ({s.code})
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <div className="rotation-modal__fields rotation-modal__fields--description">
                  <div>
                    <label className="config-field__label" htmlFor="pat-desc">
                      Descripción (opcional)
                    </label>
                    <input
                      id="pat-desc"
                      className="config-field__input"
                      value={formDesc}
                      onChange={(e) => setFormDesc(e.target.value)}
                      placeholder="Breve descripción o propósito operativo del ciclo"
                      maxLength={300}
                    />
                  </div>

                  <div>
                    <label className="config-field__label" htmlFor="pat-len">
                      Longitud del ciclo (días) *
                    </label>
                    <input
                      id="pat-len"
                      type="number"
                      className="config-field__input"
                      min={1}
                      max={365}
                      value={formCycleLength}
                      onChange={(e) => handleCycleLengthChange(parseInt(e.target.value, 10) || 1)}
                      required
                    />
                  </div>
                </div>

                <div className="rotation-days-heading">
                  <h4>Días del ciclo</h4>
                  <span>{formDays.length} {formDays.length === 1 ? 'día' : 'días'}</span>
                </div>

                <div className="rotation-day-selector" role="group" aria-label="Seleccionar día del ciclo">
                  {formDays.map((day) => (
                    <button
                      key={day.dayIndex}
                      type="button"
                      className={`rotation-day-selector__item ${day.isWorkDay ? 'rotation-day-selector__item--work' : 'rotation-day-selector__item--rest'} ${selectedDay === day.dayIndex ? 'rotation-day-selector__item--active' : ''}`}
                      aria-pressed={selectedDay === day.dayIndex}
                      onClick={() => setSelectedDay(day.dayIndex)}
                    >
                      <strong>Día {day.dayIndex + 1}</strong>
                      <span>{day.isWorkDay ? 'Trabajo' : 'Descanso'}</span>
                    </button>
                  ))}
                </div>

                <div className="rotation-days-grid">
                  {formDays.filter((day) => day.dayIndex === selectedDay).map((day) => (
                    <div
                      key={day.dayIndex}
                      className={`rotation-day-card ${day.isWorkDay ? 'rotation-day-card--work' : 'rotation-day-card--rest'}`}
                    >
                      <div className="rotation-day-card__header">
                        <div className="rotation-day-card__identity">
                          <span className="rotation-day-card__title">Día {day.dayIndex + 1}</span>
                        </div>
                        <label className="rotation-day-card__toggle">
                          <input
                            type="checkbox"
                            checked={day.isWorkDay}
                            onChange={(e) => {
                              const isWork = e.target.checked;
                              updateDay(day.dayIndex, (d) => ({
                                ...d,
                                isWorkDay: isWork,
                                startTime: isWork ? (d.startTime || '08:00') : null,
                                endTime: isWork ? (d.endTime || '16:00') : null,
                                positionId: isWork ? (d.positionId || positions[0]?.id || null) : null
                              }));
                            }}
                          />
                          <span>Día de trabajo</span>
                        </label>
                      </div>

                      {!day.isWorkDay ? (
                        <p className="rotation-day-rest-note">
                          Día de descanso · No se asignará turno en esta jornada.
                        </p>
                      ) : (
                        <div className="rotation-day-card__body">
                          <div className="rotation-day-fields">
                            <div className="rotation-day-schedule">
                              <div className="rotation-day-schedule__col">
                                <label className="rotation-day-field-label">Inicio</label>
                                <RotationTimePicker
                                  label={`inicio del turno del día ${day.dayIndex + 1}`}
                                  value={day.startTime || '08:00'}
                                  onChange={(value) => updateDay(day.dayIndex, (d) => ({ ...d, startTime: value }))}
                                />
                              </div>

                              <div className="rotation-day-schedule__col">
                                <label className="rotation-day-field-label">Fin</label>
                                <RotationTimePicker
                                  label={`fin del turno del día ${day.dayIndex + 1}`}
                                  value={day.endTime || '16:00'}
                                  onChange={(value) => updateDay(day.dayIndex, (d) => ({ ...d, endTime: value }))}
                                />
                                <label
                                  className="rotation-day-card__overnight"
                                  title="Activa si el turno finaliza al día siguiente (cruza medianoche)"
                                >
                                  <input
                                    type="checkbox"
                                    checked={day.endDayOffset === 1}
                                    onChange={(e) =>
                                      updateDay(day.dayIndex, (d) => ({
                                        ...d,
                                        endDayOffset: e.target.checked ? 1 : 0
                                      }))
                                    }
                                  />
                                  <span className={day.endDayOffset === 1 ? 'rotation-badge rotation-badge--night' : ''}>
                                    Finaliza al día siguiente
                                  </span>
                                </label>
                              </div>
                            </div>

                            <div className="rotation-day-position">
                              <label className="rotation-day-field-label" htmlFor={`rot-pos-${day.dayIndex}`}>
                                Puesto
                              </label>
                              <select
                                id={`rot-pos-${day.dayIndex}`}
                                className="config-field__input"
                                value={day.positionId || ''}
                                onChange={(e) => updateDay(day.dayIndex, (d) => ({ ...d, positionId: e.target.value }))}
                                required
                              >
                                {positions.map((p) => (
                                  <option key={p.id} value={p.id}>
                                    {p.name}
                                  </option>
                                ))}
                              </select>
                            </div>
                          </div>

                          {/* Pausas intrajornada relativas */}
                          <div className="rotation-breaks-box">
                            <div className="rotation-breaks-box__header">
                              <span className="rotation-breaks-box__title">
                                Pausas previstas ({day.breaks.length})
                              </span>
                              <button
                                type="button"
                                className="rotation-breaks-box__add"
                                onClick={() => addBreakToDay(day.dayIndex)}
                              >
                                <IconPlus size={12} />
                                Añadir pausa
                              </button>
                            </div>

                            {day.breaks.length > 0 && (
                              <div className="rotation-breaks-list">
                                {day.breaks.map((brk, bIdx) => (
                                  <div key={bIdx} className="rotation-break-row">
                                    <input
                                      type="text"
                                      className="config-field__input rotation-break-row__type"
                                      value={brk.breakType}
                                      onChange={(e) =>
                                        updateBreakInDay(day.dayIndex, bIdx, (b) => ({
                                          ...b,
                                          breakType: e.target.value
                                        }))
                                      }
                                      placeholder="Tipo (ej. ALMUERZO)"
                                      aria-label={`Tipo de pausa ${bIdx + 1} del día ${day.dayIndex + 1}`}
                                      required
                                    />

                                    <div className="rotation-break-time">
                                      <span>Inicio</span>
                                      <RotationTimePicker
                                        label={`inicio de pausa ${bIdx + 1} del día ${day.dayIndex + 1}`}
                                        value={breakStartTime(day.startTime || '08:00', brk.startOffsetMinutes)}
                                        onChange={(value) => {
                                          const start = timeToMinutes(day.startTime || '08:00');
                                          const offset = (timeToMinutes(value) - start + 1440) % 1440;
                                          updateBreakInDay(day.dayIndex, bIdx, (b) => ({
                                            ...b,
                                            startOffsetMinutes: offset
                                          }));
                                        }}
                                      />
                                      {timeToMinutes(day.startTime || '08:00') + brk.startOffsetMinutes >= 1440 && (
                                        <span className="rotation-break-time__next-day">Día siguiente</span>
                                      )}
                                    </div>

                                    <div className="rotation-break-duration">
                                      <input
                                        type="number"
                                        aria-label={`Duración de pausa ${bIdx + 1} del día ${day.dayIndex + 1} en minutos`}
                                        min={1}
                                        step={1}
                                        className="config-field__input rotation-break-duration__input"
                                        value={Number.isNaN(brk.durationMinutes) ? '' : brk.durationMinutes}
                                        onChange={(e) => {
                                          const duration = e.target.valueAsNumber;
                                          updateBreakInDay(day.dayIndex, bIdx, (b) => ({
                                            ...b,
                                            durationMinutes: duration
                                          }));
                                        }}
                                      />
                                      <span className="rotation-break-duration__unit">min</span>
                                    </div>

                                    <button
                                      type="button"
                                      className="break-types-btn-action rotation-break-row__remove"
                                      onClick={() => removeBreakFromDay(day.dayIndex, bIdx)}
                                      aria-label={`Quitar pausa ${bIdx + 1} del día ${day.dayIndex + 1}`}
                                    >
                                      <IconClose size={13} />
                                    </button>
                                  </div>
                                ))}
                              </div>
                            )}
                          </div>
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              </div>

              <div className="rotation-modal__footer">
                {editingPattern && (
                  <button
                    type="button"
                    className="break-types-btn-action"
                    style={{ color: 'var(--danger-text, #991b1b)', marginRight: 'auto' }}
                    onClick={() => {
                      setIsModalOpen(false);
                      void handleDeletePattern(editingPattern);
                    }}
                    disabled={isSubmitting}
                  >
                    <IconClose size={14} />
                    Eliminar
                  </button>
                )}
                <button
                  type="button"
                  className="config-btn-cancel rotation-modal__footer-btn"
                  onClick={() => setIsModalOpen(false)}
                  disabled={isSubmitting}
                >
                  Cancelar
                </button>
                <button
                  type="submit"
                  className="config-btn-save rotation-modal__footer-btn"
                  disabled={isSubmitting}
                >
                  {isSubmitting ? (
                    <>
                      <span className="config-btn-spinner" aria-hidden="true" />
                      <span>Guardando...</span>
                    </>
                  ) : (
                    <span>{editingPattern ? 'Guardar cambios' : 'Crear ciclo'}</span>
                  )}
                </button>
              </div>
            </form>
          </div>
        </ModalBackdrop>
      )}
    </section>
  );
}
