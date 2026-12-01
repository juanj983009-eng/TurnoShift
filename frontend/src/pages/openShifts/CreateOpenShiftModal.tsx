import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, useRef, useCallback, useMemo } from 'react';
import { scheduleApi } from '../../api/scheduleApi';
import { positionApi } from '../../api/positionApi';
import { openShiftApi } from '../../api/openShiftApi';
import { organizationApi } from '../../api/organizationApi';
import { ApiProblemError } from '../../types/api';
import type { PositionResponse } from '../../types/position';
import type { OpenShiftResponse } from '../../types/openShift';
import type { WeeklyScheduleStateResponse } from '../../types/schedule';
import type { AccessibleSiteDto } from '../../types/organization';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/openShiftUtils';
import {
  getMonday,
  addDays,
  getLocalDateString,
  formatWeekRangeReadable,
  convertShiftToUtcInterval
} from '../../utils/dateUtils';
import { IconClose, IconAlertTriangle, IconCheck, IconClock, IconBuilding, IconRefresh } from '../../components/common/Icons';
import openShiftsArt from '../../assets/illustrations/headers-3d/open-shifts.png';
import '../../styles/catalog-dialog.css';
import './OpenShifts.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface CreateOpenShiftModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly timeZone: string;
  readonly onOpenShiftCreated: (created: OpenShiftResponse) => void;
}

function OpenShiftTimePicker({
  id,
  label,
  value,
  disabled,
  onChange
}: {
  id: string;
  label: string;
  value: string;
  disabled: boolean;
  onChange: (value: string) => void;
}) {
  const [hour = '08', minute = '00'] = value.split(':');
  return (
    <div className="open-shift-time-picker" role="group" aria-label={label}>
      <select
        id={id}
        aria-label={`Hora de ${label}`}
        value={hour}
        disabled={disabled}
        onChange={(e) => onChange(`${e.target.value}:${minute}`)}
      >
        {Array.from({ length: 24 }, (_, n) => {
          const opt = String(n).padStart(2, '0');
          return (
            <option key={opt} value={opt}>
              {opt}
            </option>
          );
        })}
      </select>
      <span aria-hidden="true">:</span>
      <select
        aria-label={`Minutos de ${label}`}
        value={minute}
        disabled={disabled}
        onChange={(e) => onChange(`${hour}:${e.target.value}`)}
      >
        {Array.from({ length: 60 }, (_, n) => {
          const opt = String(n).padStart(2, '0');
          return (
            <option key={opt} value={opt}>
              {opt}
            </option>
          );
        })}
      </select>
    </div>
  );
}

export function CreateOpenShiftModal({
  isOpen,
  onClose,
  timeZone,
  onOpenShiftCreated
}: CreateOpenShiftModalProps) {
  const [positions, setPositions] = useState<PositionResponse[]>([]);
  const [selectedPositionId, setSelectedPositionId] = useState<string>('');

  // ── Sedes accesibles y selección explícita ─────────────────────────────────
  const [accessibleSites, setAccessibleSites] = useState<AccessibleSiteDto[]>([]);
  const [selectedSiteId, setSelectedSiteId] = useState<string>('');
  const [isLoadingSites, setIsLoadingSites] = useState<boolean>(true);
  const [sitesError, setSitesError] = useState<string | null>(null);

  const [weekStart, setWeekStart] = useState<string>(() => getMonday(undefined, timeZone));
  const [scheduleState, setScheduleState] = useState<WeeklyScheduleStateResponse | null>(null);
  const [isLoadingSchedule, setIsLoadingSchedule] = useState<boolean>(false);
  const [scheduleError, setScheduleError] = useState<string | null>(null);

  const [shiftDate, setShiftDate] = useState<string>(() => getLocalDateString(new Date(), timeZone));
  const [startTime, setStartTime] = useState<string>('08:00');
  const [endTime, setEndTime] = useState<string>('16:00');
  const [note, setNote] = useState<string>('');

  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const pendingRef = useRef<IdempotentRequestState | null>(null);
  const scheduleRequestIdRef = useRef<number>(0);

  // Cargar sedes accesibles al abrir el modal
  useEffect(() => {
    if (!isOpen) return;

    let isCancelled = false;
    setIsLoadingSites(true);
    setSitesError(null);

    organizationApi
      .listAccessibleSites()
      .then((sites) => {
        if (isCancelled) return;
        setAccessibleSites(sites);
        setIsLoadingSites(false);
        if (sites.length === 1) {
          setSelectedSiteId(sites[0].id);
        } else if (sites.length > 1) {
          const primary = sites.find((s) => s.isPrimary);
          if (primary) {
            setSelectedSiteId(primary.id);
          } else {
            setSelectedSiteId(sites[0].id);
          }
        } else {
          setSelectedSiteId('');
        }
      })
      .catch((err: unknown) => {
        if (isCancelled) return;
        setIsLoadingSites(false);
        setSitesError(
          err instanceof ApiProblemError
            ? err.detail || err.title
            : 'No se pudieron consultar las sedes accesibles para tu cuenta.'
        );
      });

    return () => {
      isCancelled = true;
    };
  }, [isOpen]);

  const selectedSite = useMemo(
    () => accessibleSites.find((s) => s.id === selectedSiteId) ?? null,
    [accessibleSites, selectedSiteId]
  );

  const isWeekPublished = Boolean(scheduleState?.currentPublication);
  const canEnterShift = isWeekPublished && !selectedSite?.isPlanningLocked;

  // Cargar puestos activos al abrir
  useEffect(() => {
    if (isOpen) {
      positionApi.getPositions(true)
        .then((data) => {
          setPositions(data);
          if (data.length > 0 && !selectedPositionId) {
            setSelectedPositionId(data[0].id);
          }
        })
        .catch(() => {
          setPositions([]);
        });
    }
  }, [isOpen, selectedPositionId]);

  // Cargar estado de la semana seleccionada para la sede indicada (descartando respuestas desfasadas)
  const fetchWeekSchedule = useCallback(async (monday: string, siteId: string) => {
    if (!siteId) {
      setScheduleState(null);
      setIsLoadingSchedule(false);
      return;
    }

    const reqId = ++scheduleRequestIdRef.current;
    setIsLoadingSchedule(true);
    setScheduleError(null);
    setScheduleState(null);

    try {
      const data = await scheduleApi.getWeeklySchedule(monday, siteId);
      if (reqId !== scheduleRequestIdRef.current) {
        return;
      }
      setScheduleState(data);
    } catch (err: unknown) {
      if (reqId !== scheduleRequestIdRef.current) {
        return;
      }
      setScheduleState(null);
      if (err instanceof ApiProblemError) {
        if (err.code === 'SECONDARY_SITE_PLANNING_LOCKED') {
          setScheduleError('La planificación en esta sede secundaria está bloqueada hasta la Entrega 1.4.');
        } else {
          setScheduleError(err.detail || 'No se pudo cargar la planificación de la semana.');
        }
      } else {
        setScheduleError('Error al consultar el estado de la semana.');
      }
    } finally {
      if (reqId === scheduleRequestIdRef.current) {
        setIsLoadingSchedule(false);
      }
    }
  }, []);

  useEffect(() => {
    if (isOpen && selectedSiteId) {
      fetchWeekSchedule(weekStart, selectedSiteId);
      setSubmitError(null);
      pendingRef.current = null;
    }
  }, [isOpen, weekStart, selectedSiteId, fetchWeekSchedule]);

  const handleSiteChange = (newSiteId: string) => {
    if (newSiteId === selectedSiteId) return;
    scheduleRequestIdRef.current++;
    setSelectedSiteId(newSiteId);
    setScheduleState(null);
    setScheduleError(null);
    setSubmitError(null);
    pendingRef.current = null;
  };

  const handleWeekChange = (newWeekStart: string) => {
    const monday = getMonday(newWeekStart, timeZone);
    if (monday !== weekStart) {
      scheduleRequestIdRef.current++;
      setScheduleState(null);
      setScheduleError(null);
      setIsLoadingSchedule(true);
    }
    setWeekStart(monday);
    setShiftDate(monday);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (
      !isWeekPublished ||
      !scheduleState?.schedule ||
      !selectedPositionId ||
      !selectedSiteId ||
      selectedSite?.isPlanningLocked ||
      isSubmitting
    ) {
      return;
    }

    setSubmitError(null);

    let utcInterval;
    try {
      utcInterval = convertShiftToUtcInterval(shiftDate, startTime, endTime, timeZone);
    } catch (conversionErr) {
      setSubmitError(conversionErr instanceof Error ? conversionErr.message : 'Horario inválido.');
      return;
    }

    const payload = {
      scheduleId: scheduleState.schedule.id,
      siteId: selectedSiteId,
      positionId: selectedPositionId,
      startsAt: utcInterval.startsAt,
      endsAt: utcInterval.endsAt,
      note: note.trim() || undefined
    };

    const signature = JSON.stringify(payload);
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const created = await openShiftApi.createOpenShift(payload, key);
      pendingRef.current = null;
      onOpenShiftCreated(created);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setSubmitError(err.detail || `Error (${err.code}): no se pudo crear la oferta.`);
      } else {
        setSubmitError('Error de conexión al crear la oferta.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  if (!isOpen) return null;

  return (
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
        className="modal-card catalog-dialog catalog-dialog--create"
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-open-shift-title"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="modal-header">
          <img className="catalog-dialog__art" src={openShiftsArt} alt="" aria-hidden="true" />
          <div className="open-shift-create__heading">
            <h2 id="create-open-shift-title" className="modal-title">
              Ofrecer turno abierto
            </h2>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form className="modal-form" onSubmit={handleSubmit} noValidate>
          <div className="modal-body">
            {submitError && (
              <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                <IconAlertTriangle size={18} />
                <span>{submitError}</span>
              </div>
            )}

            <div className="open-shift-create__context">
              {isLoadingSites ? (
                <div
                  className="open-shift-week-banner"
                  style={{
                    background: 'var(--surface-subtle)',
                    borderColor: 'var(--border-subtle)',
                    borderLeftColor: 'var(--muted)'
                  }}
                >
                  <span style={{ fontSize: 12, color: 'var(--muted)' }}>Cargando sedes autorizadas...</span>
                </div>
              ) : sitesError ? (
                <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                  <IconAlertTriangle size={18} />
                  <span>{sitesError}</span>
                </div>
              ) : accessibleSites.length > 1 ? (
                <div className="config-field">
                  <label htmlFor="os-site-select" className="config-field__label">
                    Sede de la oferta
                  </label>
                  <select
                    id="os-site-select"
                    className="config-field__input"
                    value={selectedSiteId}
                    onChange={(e) => handleSiteChange(e.target.value)}
                    disabled={isSubmitting || isLoadingSites}
                    required
                  >
                    <option value="">-- Selecciona una sede autorizada --</option>
                    {accessibleSites.map((site) => (
                      <option key={site.id} value={site.id}>
                        {site.name} {site.isPrimary ? '(Principal)' : ''}
                      </option>
                    ))}
                  </select>
                </div>
              ) : accessibleSites.length === 1 ? (
                <div className="config-field">
                  <span className="config-field__label">Sede de la oferta</span>
                  <div className="open-shift-create__site">
                    <IconBuilding size={15} />
                    <span>{accessibleSites[0].name}</span>
                    {accessibleSites[0].isPrimary && <small>Principal</small>}
                  </div>
                </div>
              ) : (
                <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                  <IconAlertTriangle size={18} />
                  <span>No tienes sedes asignadas o activas para publicar ofertas de turnos.</span>
                </div>
              )}

              <div className="config-field">
                <label htmlFor="os-week-start" className="config-field__label">
                  Semana de planificación
                </label>
                <DatePicker timeZone={timeZone}
                  id="os-week-start"
                  className="config-field__input"
                  value={weekStart}
                  onSelectDate={(value) => handleWeekChange(value)}
                  disabled={isSubmitting || !selectedSiteId || isLoadingSites}
                  required
                />
              </div>
            </div>

            {selectedSiteId && !isLoadingSites && !sitesError && (
              <div
                className={`open-shift-week-banner ${
                  scheduleError ? 'open-shift-week-banner--error'
                    : isLoadingSchedule ? ''
                    : isWeekPublished ? 'open-shift-week-banner--success'
                    : 'open-shift-week-banner--notice'
                }`}
                role={scheduleError ? 'alert' : 'status'}
              >
                <span className="open-shift-week-banner__icon" aria-hidden="true">
                  {isLoadingSchedule ? <IconClock size={16} /> : isWeekPublished ? <IconCheck size={16} /> : <IconAlertTriangle size={16} />}
                </span>
                <div className="open-shift-week-banner__body">
                  <strong className="open-shift-week-banner__title">
                    {scheduleError ? 'No se pudo consultar la semana'
                      : isLoadingSchedule ? 'Comprobando publicación…'
                      : isWeekPublished ? `Publicación vigente · v${scheduleState?.currentPublication?.publicationNumber}`
                      : 'Semana sin publicación'}
                  </strong>
                  <p className="open-shift-week-banner__desc">
                    {scheduleError || formatWeekRangeReadable(weekStart, addDays(weekStart, 6))}
                  </p>
                  {!scheduleError && !isLoadingSchedule && !isWeekPublished && (
                    <p className="open-shift-week-banner__desc">Elige una semana publicada para ofrecer el turno.</p>
                  )}
                </div>
                {scheduleError && (
                  <button type="button" className="modal-btn-cancel open-shift-create__retry"
                    onClick={() => void fetchWeekSchedule(weekStart, selectedSiteId)}>
                    <IconRefresh size={14} /> Reintentar
                  </button>
                )}
              </div>
            )}

            {isWeekPublished && selectedSite?.isPlanningLocked && (
              <p className="open-shift-create__message" role="status">Esta sede tiene la planificación bloqueada.</p>
            )}

            {canEnterShift && (
              <fieldset className="open-shift-create__details">
                <legend>Datos del turno <span>· {timeZone}</span></legend>
                <div className="open-shift-modal-row--2col">
                  <div className="config-field">
                    <label htmlFor="os-position" className="config-field__label">
                      Puesto requerido
                    </label>
                    <select
                      id="os-position"
                      className="config-field__input config-field__select"
                      value={selectedPositionId}
                      onChange={(e) => setSelectedPositionId(e.target.value)}
                      disabled={isSubmitting}
                      required
                    >
                      {positions.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name} ({p.code})
                        </option>
                      ))}
                    </select>
                  </div>

                  <div className="config-field">
                    <label htmlFor="os-shift-date" className="config-field__label">
                      Fecha del turno
                    </label>
                    <DatePicker timeZone={timeZone}
                      id="os-shift-date"
                      className="config-field__input"
                      value={shiftDate}
                      min={weekStart}
                      max={addDays(weekStart, 6)}
                      onSelectDate={(value) => setShiftDate(value)}
                      disabled={isSubmitting}
                      required
                    />
                  </div>
                </div>

                <div className="open-shift-modal-row--2col">
                  <div className="config-field">
                    <label htmlFor="os-start-time" className="config-field__label">
                      Inicio
                    </label>
                    <OpenShiftTimePicker
                      id="os-start-time"
                      label="inicio del turno"
                      value={startTime}
                      onChange={setStartTime}
                      disabled={isSubmitting}
                    />
                  </div>

                  <div className="config-field">
                    <label htmlFor="os-end-time" className="config-field__label">
                      Fin
                    </label>
                    <OpenShiftTimePicker
                      id="os-end-time"
                      label="fin del turno"
                      value={endTime}
                      onChange={setEndTime}
                      disabled={isSubmitting}
                    />
                  </div>
                </div>

                <div className="config-field">
                  <label htmlFor="os-note" className="config-field__label">
                    Observaciones (opcional)
                  </label>
                  <textarea
                    id="os-note"
                    className="config-field__input config-field__textarea"
                    rows={2}
                    maxLength={500}
                    placeholder="Ej. Refuerzo por evento o cobertura de turno"
                    value={note}
                    onChange={(e) => setNote(e.target.value)}
                    disabled={isSubmitting}
                  />
                </div>
              </fieldset>
            )}
          </div>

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
              className="open-shift-btn open-shift-btn--primary"
              disabled={
                isSubmitting ||
                !canEnterShift ||
                !scheduleState?.schedule ||
                !selectedPositionId ||
                !selectedSiteId
              }
            >
              {isSubmitting ? 'Publicando oferta...' : 'Publicar turno abierto'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
