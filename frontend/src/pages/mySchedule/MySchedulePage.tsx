import { DatePicker } from '../../components/common/DatePicker';
import scheduleArt from '../../assets/illustrations/headers-3d/planning.png';
import { useState, useEffect, useCallback, useRef } from 'react';
import { useAuth } from '../../context/AuthContext';
import { Link, useRouter } from '../../components/routing/Router';
import { scheduleApi } from '../../api/scheduleApi';
import { attendanceApi } from '../../api/attendanceApi';
import type { AttendanceRecord, AttendanceStatusResponse } from '../../types/attendance';
import { swapApi } from '../../api/swapApi';
import { shiftDropApi } from '../../api/shiftDropApi';
import { ApiProblemError } from '../../types/api';
import type { MyWeeklyScheduleResponse, MyPublishedShiftItemResponse } from '../../types/schedule';
import type { SwapDetailResponse, SwapStatus } from '../../types/swap';
import type { ShiftDropResponse } from '../../types/shiftDrop';
import { generateIdempotencyKey } from '../../utils/idempotency';
import {
  getMonday,
  addDays,
  formatDateReadable,
  formatWeekRangeReadable,
  formatTimeRange,
  formatDurationMinutes,
  getLocalDateString
} from '../../utils/dateUtils';
import { RequestSwapModal } from '../swaps/RequestSwapModal';
import { RequestShiftDropModal } from './RequestShiftDropModal';
import { WeeklyAvailabilityModal } from './WeeklyAvailabilityModal';
import { availabilityApi } from '../../api/availabilityApi';
import { certificationApi } from '../../api/certificationApi';
import { getAccreditationStatus } from '../../utils/certificationStatus';
import type { EmployeeCertificationResponse } from '../../types/certification';
import type { WeeklyAvailabilitySlot } from '../../types/availability';
import { fetchMyScheduleWeekData } from '../../utils/weekDataLoader';
import { VacationBalanceWidget } from '../../components/vacation/VacationBalanceWidget';
import {
  IconCalendar,
  IconClock,
  IconBriefcase,
  IconRefresh,
  IconAlertTriangle,
  IconShieldAlert,
  IconCheck,
  IconAward
} from '../../components/common/Icons';
import './MySchedulePage.css';
import '../swaps/Swaps.css';

const AVAILABILITY_DAYS = [
  { day: 1, name: 'Lunes' },
  { day: 2, name: 'Martes' },
  { day: 3, name: 'Miércoles' },
  { day: 4, name: 'Jueves' },
  { day: 5, name: 'Viernes' },
  { day: 6, name: 'Sábado' },
  { day: 7, name: 'Domingo' }
];

export default function MySchedulePage() {
  const { session } = useAuth();
  const { currentPath, navigate } = useRouter();
  const timeZone = session?.organization?.timeZone || 'UTC';

  // Helper para extraer weekStart de la URL
  const getWeekFromUrl = useCallback((): string | null => {
    try {
      const search = currentPath.includes('?') ? currentPath.split('?')[1] : window.location.search;
      const params = new URLSearchParams(search);
      const week = params.get('weekStart');
      if (week && /^\d{4}-\d{2}-\d{2}$/.test(week)) {
        return week;
      }
    } catch {
      // Ignorar errores de parseo
    }
    return null;
  }, [currentPath]);

  const [currentWeekStart, setCurrentWeekStart] = useState<string>(() => {
    const search = currentPath.includes('?') ? currentPath.split('?')[1] : window.location.search;
    const urlWeek = new URLSearchParams(search).get('weekStart');
    if (urlWeek && /^\d{4}-\d{2}-\d{2}$/.test(urlWeek)) {
      return urlWeek;
    }
    return getMonday(undefined, session?.organization?.timeZone || 'UTC');
  });

  // Rastreo de la última ruta procesada para sincronizar únicamente ante navegación real (notificaciones, atrás/adelante)
  const lastProcessedPathRef = useRef<string>(currentPath);

  useEffect(() => {
    if (lastProcessedPathRef.current !== currentPath) {
      lastProcessedPathRef.current = currentPath;
      const urlWeek = getWeekFromUrl();
      if (urlWeek) {
        setCurrentWeekStart(urlWeek);
      } else {
        // Si se navegó a /app/mi-horario sin parámetro de semana, restablecemos a la semana actual de la organización
        setCurrentWeekStart(getMonday(undefined, session?.organization?.timeZone || 'UTC'));
      }
    }
  }, [currentPath, getWeekFromUrl, session?.organization?.timeZone]);

  // Sincronizar semana inicial cuando la zona horaria de la organización esté disponible y no haya weekStart en la URL
  const initialTzAppliedRef = useRef<boolean>(false);
  useEffect(() => {
    if (session?.organization?.timeZone && !initialTzAppliedRef.current) {
      initialTzAppliedRef.current = true;
      const urlWeek = getWeekFromUrl();
      if (!urlWeek) {
        setCurrentWeekStart(getMonday(undefined, session.organization.timeZone));
      }
    }
  }, [session?.organization?.timeZone, getWeekFromUrl]);

  const [scheduleData, setScheduleData] = useState<MyWeeklyScheduleResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);
  const [attendanceRecords, setAttendanceRecords] = useState<AttendanceRecord[] | null>(null);
  const [attendanceStatus, setAttendanceStatus] = useState<AttendanceStatusResponse | null>(null);
  const [attendanceLoading, setAttendanceLoading] = useState(true);

  useEffect(() => {
    let active = true;
    setAttendanceRecords(null);
    setAttendanceStatus(null);
    setAttendanceLoading(true);
    Promise.allSettled([
      attendanceApi.getMyAttendanceRecords(currentWeekStart, addDays(currentWeekStart, 6)),
      attendanceApi.getMyAttendanceStatus()
    ]).then(([records, status]) => {
      if (!active) return;
      setAttendanceRecords(records.status === 'fulfilled' ? records.value : null);
      setAttendanceStatus(status.status === 'fulfilled' ? status.value : null);
      setAttendanceLoading(false);
    });
    return () => { active = false; };
  }, [currentWeekStart, session?.user.id]);

  // Intercambios personales
  const [mySwaps, setMySwaps] = useState<SwapDetailResponse[]>([]);
  const [isLoadingSwaps, setIsLoadingSwaps] = useState<boolean>(false);
  const [selectedShiftForSwap, setSelectedShiftForSwap] = useState<MyPublishedShiftItemResponse | null>(null);

  // Cesiones de turno (Bloque 5 / V41)
  const [myDrops, setMyDrops] = useState<ShiftDropResponse[]>([]);
  const [isLoadingDrops, setIsLoadingDrops] = useState<boolean>(false);
  const [selectedShiftForDrop, setSelectedShiftForDrop] = useState<MyPublishedShiftItemResponse | null>(null);
  const [withdrawingDropId, setWithdrawingDropId] = useState<string | null>(null);
  const withdrawPendingRef = useRef<{ dropId: string; key: string } | null>(null);

  // Disponibilidad habitual recurrente
  const [weeklyAvailability, setWeeklyAvailability] = useState<WeeklyAvailabilitySlot[]>([]);
  const [isAvailabilityModalOpen, setIsAvailabilityModalOpen] = useState<boolean>(false);
  const [isSavingAvailability, setIsSavingAvailability] = useState<boolean>(false);

  // Acreditaciones personales del colaborador (Bloque 2)
  const [myCertifications, setMyCertifications] = useState<EmployeeCertificationResponse[]>([]);
  const [isLoadingMyCerts, setIsLoadingMyCerts] = useState<boolean>(true);
  const [myCertsError, setMyCertsError] = useState<string | null>(null);

  const fetchMyCertifications = useCallback(async () => {
    setIsLoadingMyCerts(true);
    setMyCertsError(null);
    try {
      const data = await certificationApi.getMyCertifications();
      setMyCertifications(data);
    } catch {
      setMyCertsError('No fue posible cargar tus acreditaciones.');
    } finally {
      setIsLoadingMyCerts(false);
    }
  }, []);

  // Descarga de calendario iCalendar (.ics)
  const [isDownloadingIcs, setIsDownloadingIcs] = useState<boolean>(false);
  const [icsDownloadError, setIcsDownloadError] = useState<string | null>(null);

  const handleDownloadIcs = async () => {
    setIsDownloadingIcs(true);
    setIcsDownloadError(null);
    try {
      await scheduleApi.downloadMyScheduleIcs(currentWeekStart);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setIcsDownloadError(err.detail || err.title || 'No se pudo descargar el calendario.');
      } else {
        setIcsDownloadError('Error de conexión al descargar el calendario iCalendar.');
      }
    } finally {
      setIsDownloadingIcs(false);
    }
  };

  const fetchWeeklyAvailability = useCallback(async () => {
    try {
      const res = await availabilityApi.getMyWeeklyAvailability();
      setWeeklyAvailability(res.slots || []);
    } catch {
      setWeeklyAvailability([]);
    }
  }, []);

  const handleSaveWeeklyAvailability = async (slots: WeeklyAvailabilitySlot[]) => {
    setIsSavingAvailability(true);
    try {
      const res = await availabilityApi.updateMyWeeklyAvailability(slots);
      setWeeklyAvailability(res.slots || []);
      setIsAvailabilityModalOpen(false);
    } finally {
      setIsSavingAvailability(false);
    }
  };

  // Identificador secuencial único por solicitud para descartar respuestas desfasadas (incluso A -> B -> A)
  const requestIdRef = useRef<number>(0);

  const fetchSchedule = useCallback(async (weekStart: string) => {
    const requestId = ++requestIdRef.current;
    setIsLoading(true);
    setErrorProblem(null);
    setIcsDownloadError(null);
    setScheduleData(null); // Evitar mostrar horario de otra semana mientras carga

    try {
      const data = await fetchMyScheduleWeekData(
        weekStart,
        requestId,
        (id) => id === requestIdRef.current,
        {
          getMyWeeklySchedule: (ws) => scheduleApi.getMyWeeklySchedule(ws)
        }
      );
      if (requestId !== requestIdRef.current || !data) {
        return; // Descartar respuesta de solicitud desfasada
      }
      setScheduleData(data);
    } catch (err) {
      if (requestId !== requestIdRef.current) {
        return; // Descartar error de solicitud desfasada
      }
      if (err instanceof ApiProblemError) {
        setErrorProblem(err);
      } else {
        setErrorProblem(ApiProblemError.createNetworkError());
      }
      setScheduleData(null);
    } finally {
      if (requestId === requestIdRef.current) {
        setIsLoading(false);
      }
    }
  }, []);

  const fetchMySwaps = useCallback(async () => {
    setIsLoadingSwaps(true);
    try {
      const data = await swapApi.getMySwaps();
      setMySwaps(data);
    } catch {
      // Si falla la consulta de intercambios, no bloquea el horario
      setMySwaps([]);
    } finally {
      setIsLoadingSwaps(false);
    }
  }, []);

  const fetchMyDrops = useCallback(async () => {
    setIsLoadingDrops(true);
    try {
      const data = await shiftDropApi.getMyDrops();
      setMyDrops(data);
    } catch {
      setMyDrops([]);
    } finally {
      setIsLoadingDrops(false);
    }
  }, []);

  const handleWithdrawDrop = async (dropId: string) => {
    if (!window.confirm('¿Deseas retirar la solicitud de cesión y conservar tu turno?')) {
      return;
    }
    const pending = withdrawPendingRef.current;
    const key = pending && pending.dropId === dropId ? pending.key : generateIdempotencyKey();
    withdrawPendingRef.current = { dropId, key };

    setWithdrawingDropId(dropId);
    try {
      await shiftDropApi.withdrawShiftDrop(dropId, { reason: 'Retirado por titular desde Mi Horario' }, key);
      withdrawPendingRef.current = null;
      await fetchMyDrops();
      await fetchSchedule(currentWeekStart);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        alert(err.detail || err.title || 'No se pudo retirar la solicitud de cesión.');
      } else {
        alert('Error al retirar la solicitud de cesión.');
      }
    } finally {
      setWithdrawingDropId(null);
    }
  };

  useEffect(() => {
    fetchSchedule(currentWeekStart);
    fetchMySwaps();
    fetchMyDrops();
    fetchWeeklyAvailability();
    fetchMyCertifications();
  }, [currentWeekStart, fetchSchedule, fetchMySwaps, fetchMyDrops, fetchWeeklyAvailability, fetchMyCertifications]);

  const isCurrentWeek = currentWeekStart === getMonday(undefined, timeZone);

  const changeWeek = useCallback((newWeek: string) => {
    setCurrentWeekStart(newWeek);
    const newPath = `/app/mi-horario?weekStart=${newWeek}`;
    lastProcessedPathRef.current = newPath;
    navigate(newPath, { replace: true });
  }, [navigate]);

  const handlePrevWeek = () => {
    changeWeek(addDays(currentWeekStart, -7));
  };

  const handleNextWeek = () => {
    changeWeek(addDays(currentWeekStart, 7));
  };

  const handleCurrentWeek = () => {
    changeWeek(getMonday(undefined, timeZone));
  };

  const handleDateChange = (val: string) => {
    if (!val || !/^\d{4}-\d{2}-\d{2}$/.test(val)) return;
    const targetMonday = getMonday(val, timeZone);
    if (targetMonday !== currentWeekStart) {
      changeWeek(targetMonday);
    }
  };

  const weekEndStr = addDays(currentWeekStart, 6);
  const weekRangeTitle = formatWeekRangeReadable(currentWeekStart, weekEndStr);
  const dailyRecordedMinutes = AVAILABILITY_DAYS.map((_, index) => {
    const date = addDays(currentWeekStart, index);
    return (attendanceRecords ?? []).reduce((total, record) => {
      if (!record.clockOutAt || getLocalDateString(new Date(record.clockInAt), timeZone) !== date) return total;
      const minutes = (Date.parse(record.clockOutAt) - Date.parse(record.clockInAt)) / 60000;
      return total + (Number.isFinite(minutes) ? Math.max(0, minutes) : 0);
    }, 0);
  });
  const totalRecordedMinutes = Math.floor(dailyRecordedMinutes.reduce((total, minutes) => total + minutes, 0));
  const highestDayMinutes = Math.max(...dailyRecordedMinutes, 1);
  const nextShift = !isLoading && !errorProblem && scheduleData?.scheduleStatus !== 'UNPUBLISHED'
    ? scheduleData?.shifts.filter((shift) => Date.parse(shift.startsAt) >= Date.now())
      .sort((a, b) => Date.parse(a.startsAt) - Date.parse(b.startsAt))[0]
    : undefined;

  const handleAcceptSwap = async (swap: SwapDetailResponse) => {
    try {
      await swapApi.acceptSwap(swap.id, { expectedVersion: swap.version }, generateIdempotencyKey());
      fetchMySwaps();
      fetchSchedule(currentWeekStart);
    } catch (err) {
      alert(err instanceof ApiProblemError ? err.detail : 'Error al aceptar intercambio');
    }
  };

  const handleRejectSwap = async (swap: SwapDetailResponse) => {
    const reason = window.prompt('Motivo de rechazo (opcional):') ?? undefined;
    try {
      await swapApi.rejectSwap(swap.id, { expectedVersion: swap.version, reason }, generateIdempotencyKey());
      fetchMySwaps();
    } catch (err) {
      alert(err instanceof ApiProblemError ? err.detail : 'Error al rechazar intercambio');
    }
  };

  const handleCancelSwap = async (swap: SwapDetailResponse) => {
    if (!window.confirm('¿Seguro que deseas cancelar esta solicitud de intercambio?')) return;
    try {
      await swapApi.cancelSwap(swap.id, { expectedVersion: swap.version }, generateIdempotencyKey());
      fetchMySwaps();
    } catch (err) {
      alert(err instanceof ApiProblemError ? err.detail : 'Error al cancelar solicitud');
    }
  };

  const getStatusBadge = (status: SwapStatus) => {
    switch (status) {
      case 'PENDIENTE_COMPANERO':
        return <span className="swap-badge swap-badge--pending-peer">Pendiente Compañero</span>;
      case 'PENDIENTE_SUPERVISOR':
        return <span className="swap-badge swap-badge--pending-supervisor">Pendiente Supervisor</span>;
      case 'APROBADA':
        return <span className="swap-badge swap-badge--approved">Aprobada</span>;
      case 'RECHAZADA':
        return <span className="swap-badge swap-badge--rejected">Rechazada</span>;
      case 'CANCELADA':
        return <span className="swap-badge swap-badge--cancelled">Cancelada</span>;
      case 'VENCIDA':
        return <span className="swap-badge swap-badge--expired">Vencida</span>;
      case 'INVALIDADA':
        return <span className="swap-badge swap-badge--invalidated">Invalidada</span>;
      default:
        return <span className="swap-badge">{status}</span>;
    }
  };

  // ── Renderizado de Estado de Error o Sin Vínculo ─────────────────────────

  const renderErrorContent = () => {
    if (!errorProblem) return null;

    if (errorProblem.code === 'EMPLOYEE_LINK_REQUIRED') {
      return (
        <div className="my-schedule__state-card" role="alert">
          <div className="my-schedule__state-icon my-schedule__state-icon--warning">
            <IconShieldAlert size={28} />
          </div>
          <h2 className="my-schedule__state-title">Colaborador no vinculado</h2>
          <p className="my-schedule__state-desc">
            Tu cuenta de usuario no está vinculada a un registro de colaborador en la organización.
            La consulta personal de turnos requiere que un Administrador asocie tu cuenta con tu perfil de colaborador.
          </p>
        </div>
      );
    }

    return (
      <div className="my-schedule__state-card" role="alert">
        <div className="my-schedule__state-icon my-schedule__state-icon--error">
          <IconAlertTriangle size={28} />
        </div>
        <h2 className="my-schedule__state-title">{errorProblem.title}</h2>
        <p className="my-schedule__state-desc">
          {errorProblem.detail || 'Ocurrió un error al consultar tu horario. Revisa tu conexión o inténtalo nuevamente.'}
        </p>
        <button
          type="button"
          className="my-schedule__week-btn my-schedule__week-btn--today"
          onClick={() => fetchSchedule(currentWeekStart)}
        >
          <IconRefresh size={16} />
          Reintentar consulta
        </button>
      </div>
    );
  };

  // ── Renderizado Principal ────────────────────────────────────────────────

  const renderScheduleContent = () => {
    if (isLoading) {
      return (
        <div className="my-schedule__state-card" aria-busy="true">
          <span className="app-loading-spinner" aria-hidden="true" />
          <h2 className="my-schedule__state-title">Cargando horario...</h2>
          <p className="my-schedule__state-desc">Consultando turnos vigentes en {timeZone}...</p>
        </div>
      );
    }

    if (errorProblem) {
      return renderErrorContent();
    }

    if (!scheduleData) {
      return null;
    }

    // 1. Semana no publicada
    if (scheduleData.scheduleStatus === 'UNPUBLISHED') {
      return (
        <div className="my-schedule__state-card my-schedule__state-card--unpublished">
          <div className="my-schedule__state-icon my-schedule__state-icon--warning">
            <IconCalendar size={28} />
          </div>
          <div>
            <h2 className="my-schedule__state-title">Horario no publicado</h2>
            <p className="my-schedule__state-desc">Tus turnos aparecerán aquí cuando se publique el horario de la semana.</p>
          </div>
        </div>
      );
    }

    // 2. Semana publicada sin turnos personales
    if (
      scheduleData.scheduleStatus === 'PUBLISHED_EMPTY' ||
      scheduleData.shifts.length === 0
    ) {
      return (
        <div className="my-schedule__state-card">
          <div className="my-schedule__state-icon">
            <IconCheck size={28} />
          </div>
          <span className="my-schedule__badge my-schedule__badge--published">
            {scheduleData.publicationNumber != null ? `Publicación v${scheduleData.publicationNumber}` : 'Publicado'}
          </span>
          <h2 className="my-schedule__state-title">Sin turnos asignados</h2>
          <p className="my-schedule__state-desc">
            La planificación semanal se encuentra publicada oficialmente en tus sedes autorizadas, pero no tienes turnos
            programados para estos 7 días.
          </p>
        </div>
      );
    }

    // 3. Semana publicada con turnos asignados
    const sortedShifts = [...scheduleData.shifts].sort(
      (a, b) => new Date(a.startsAt).getTime() - new Date(b.startsAt).getTime()
    );

    const now = Date.now();

    return (
      <div className="my-schedule-page">
        {/* Resumen de horas y versión */}
        <div className="my-schedule__summary-grid">
          <div className="my-schedule__summary-card">
            <span className="my-schedule__summary-label">Total Planificado</span>
            <span className="my-schedule__summary-value">
              {formatDurationMinutes(scheduleData.totalPlannedMinutes)}
            </span>
            <span className="my-schedule__summary-meta">
              {scheduleData.shifts.length} {scheduleData.shifts.length === 1 ? 'turno' : 'turnos'} en la semana
            </span>
          </div>

          <div className="my-schedule__summary-card">
            <span className="my-schedule__summary-label">Publicación Vigente</span>
            <span className="my-schedule__summary-value">
              {scheduleData.publicationNumber != null ? `Versión ${scheduleData.publicationNumber}` : 'Publicado'}
            </span>
            <span className="my-schedule__summary-meta">
              {scheduleData.publishedAt
                ? `Publicado el ${formatDateReadable(scheduleData.publishedAt, timeZone)}`
                : 'Aprobado oficialmente'}
            </span>
          </div>
        </div>

        {/* Listado de turnos */}
        <section className="my-schedule__shifts-section" aria-label="Turnos programados de la semana">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 'var(--space-3)', marginBottom: 'var(--space-4)' }}>
            <h2 className="my-schedule__section-title" style={{ margin: 0 }}>Turnos Asignados</h2>
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              onClick={handleDownloadIcs}
              disabled={isDownloadingIcs}
              style={{ display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: 'var(--text-xs)' }}
              title="Descargar tus turnos publicados en formato iCalendar (.ics)"
            >
              <IconCalendar size={14} aria-hidden="true" />
              {isDownloadingIcs ? 'Descargando...' : 'Descargar calendario (.ics)'}
            </button>
          </div>

          {icsDownloadError && (
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 'var(--space-2)',
                padding: 'var(--space-3)',
                background: '#fef2f2',
                border: '1px solid #fecaca',
                borderRadius: 'var(--radius-md)',
                color: '#991b1b',
                fontSize: 'var(--text-xs)',
                marginBottom: 'var(--space-3)'
              }}
              role="alert"
            >
              <IconAlertTriangle size={16} aria-hidden="true" />
              <span style={{ flex: 1 }}>{icsDownloadError}</span>
              <button
                type="button"
                onClick={() => setIcsDownloadError(null)}
                style={{
                  background: 'transparent',
                  border: 'none',
                  cursor: 'pointer',
                  color: '#991b1b',
                  fontWeight: 'bold',
                  padding: '0 4px'
                }}
                aria-label="Cerrar mensaje"
              >
                ✕
              </button>
            </div>
          )}

          <div className="my-schedule__shifts-grid">
            {sortedShifts.map((shift) => {
              const isFuture = new Date(shift.startsAt).getTime() > now;
              const activeDrop = myDrops.find(
                (d) => d.assignmentId === shift.assignmentId && d.status === 'DISPONIBLE_EN_BOLSA'
              );
              const hasActiveSwap = mySwaps.some(
                (s) =>
                  (s.sourceShift?.assignmentId === shift.assignmentId || (s as any).sourceAssignmentId === shift.assignmentId) &&
                  (s.status === 'PENDIENTE_COMPANERO' || s.status === 'PENDIENTE_SUPERVISOR')
              );

              return (
                <article
                  key={shift.assignmentId}
                  className={`my-schedule__shift-card ${activeDrop ? 'my-schedule__shift-card--drop-active' : ''}`}
                >
                  <div className="my-schedule__shift-day">
                    <span className="my-schedule__shift-day-name">
                      {formatDateReadable(shift.startsAt, timeZone)}
                    </span>
                    <span className="my-schedule__shift-duration">
                      {formatDurationMinutes(shift.durationMinutes)}
                    </span>
                  </div>

                  {activeDrop && (
                    <div style={{ marginTop: '2px', marginBottom: '4px' }}>
                      <span className="shift-drop-badge shift-drop-badge--active">
                        🤝 Cesión Solicitada ({activeDrop.claimsCount} {activeDrop.claimsCount === 1 ? 'postulante' : 'postulantes'})
                      </span>
                    </div>
                  )}

                  <div className="my-schedule__shift-hours">
                    <IconClock size={18} aria-hidden="true" />
                    <span>{formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}</span>
                  </div>

                  <div className="my-schedule__shift-position">
                    <IconBriefcase size={14} aria-hidden="true" />
                    <span>{shift.positionName}</span>
                  </div>

                  {shift.siteName && (
                    <div className="my-schedule__shift-position" style={{ marginTop: 'var(--space-1)', fontSize: 'var(--text-xs)', color: 'var(--text-muted)' }}>
                      <span>📍 Sede: {shift.siteName}</span>
                    </div>
                  )}

                  {activeDrop && (
                    <div className="shift-drop-responsibility-notice">
                      ⚠️ <strong>Responsabilidad activa:</strong> Has solicitado ceder este turno. Permanece bajo tu responsabilidad física hasta que un compañero se postule y la supervisión apruebe la cobertura.
                    </div>
                  )}

                  {shift.plannedBreaks && shift.plannedBreaks.length > 0 && (
                    <details
                      className="my-schedule__planned-breaks"
                      aria-label={`Pausas previstas del turno (${shift.plannedBreaks.length})`}
                    >
                      <summary className="my-schedule__planned-breaks-summary">
                        <span className="my-schedule__planned-breaks-summary-title">
                          <span aria-hidden="true">☕</span>
                          <span>Pausas previstas ({shift.plannedBreaks.length})</span>
                        </span>
                        <span className="my-schedule__planned-breaks-toggle-hint">Ver detalle</span>
                      </summary>
                      <div className="my-schedule__planned-breaks-content">
                        <p className="my-schedule__planned-breaks-notice">
                          Pausas previstas según la planificación oficial. No constituyen marcaciones reales de asistencia.
                        </p>
                        <ul className="my-schedule__breaks-list">
                          {shift.plannedBreaks.map((b) => (
                            <li key={b.id || `${b.breakType}-${b.breakStart}`} className="my-schedule__break-item">
                              <span className="my-schedule__break-type" title={b.breakType}>
                                {b.breakType}
                              </span>
                              <div className="my-schedule__break-meta">
                                <span className="my-schedule__break-time">
                                  {formatTimeRange(b.breakStart, b.breakEnd, timeZone)}
                                </span>
                                <span
                                  className={`my-schedule__break-badge ${
                                    b.isComputable
                                      ? 'my-schedule__break-badge--computable'
                                      : 'my-schedule__break-badge--non-computable'
                                  }`}
                                  title={
                                    b.isComputable
                                      ? 'Computable según configuración'
                                      : 'No computable según configuración'
                                  }
                                >
                                  {b.isComputable ? 'Computable' : 'No computable'}
                                </span>
                              </div>
                            </li>
                          ))}
                        </ul>
                      </div>
                    </details>
                  )}

                  {isFuture && (
                    <div style={{ marginTop: 'var(--space-2)', paddingTop: 'var(--space-2)', borderTop: '1px solid var(--border)' }}>
                      {activeDrop ? (
                        <button
                          type="button"
                          className="swap-btn swap-btn--outline"
                          style={{ width: '100%', justifyContent: 'center', color: '#92400e', borderColor: '#fde68a' }}
                          onClick={() => handleWithdrawDrop(activeDrop.id)}
                          disabled={withdrawingDropId === activeDrop.id}
                        >
                          {withdrawingDropId === activeDrop.id ? 'Retirando...' : 'Retirar Solicitud de Cesión'}
                        </button>
                      ) : hasActiveSwap ? (
                        <span style={{ fontSize: 'var(--text-xs)', color: 'var(--text-muted)', display: 'block', textAlign: 'center' }}>
                          ⇄ Solicitud de intercambio en curso
                        </span>
                      ) : (
                        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-2)' }}>
                          <button
                            type="button"
                            className="swap-btn swap-btn--outline"
                            style={{ justifyContent: 'center' }}
                            onClick={() => setSelectedShiftForSwap(shift)}
                            title="Proponer un intercambio con un compañero"
                          >
                            ⇄ Intercambio
                          </button>
                          <button
                            type="button"
                            className="swap-btn swap-btn--outline"
                            style={{ justifyContent: 'center', color: 'var(--color-primary, #0284c7)' }}
                            onClick={() => setSelectedShiftForDrop(shift)}
                            title="Poner este turno en la bolsa de cobertura"
                          >
                            🤝 Ceder Turno
                          </button>
                        </div>
                      )}
                    </div>
                  )}
                </article>
              );
            })}
          </div>
        </section>

        {/* Sección de Mis Solicitudes de Intercambio */}
        <section style={{ marginTop: 'var(--space-6)' }} aria-label="Mis Solicitudes de Intercambio">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 'var(--space-3)' }}>
            <h2 className="my-schedule__section-title" style={{ margin: 0 }}>Mis Intercambios de Turnos</h2>
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              onClick={fetchMySwaps}
              disabled={isLoadingSwaps}
            >
              <IconRefresh size={14} />
              Actualizar
            </button>
          </div>

          {isLoadingSwaps ? (
            <p className="my-schedule__state-desc">Cargando tus solicitudes de intercambio...</p>
          ) : mySwaps.length === 0 ? (
            <p className="my-schedule__state-desc">
              No tienes solicitudes de intercambio activas ni recientes. Puedes solicitar un intercambio desde cualquiera de tus turnos futuros arriba.
            </p>
          ) : (
            <div className="swaps__grid">
              {mySwaps.map((s) => {
                const isRequester = s.requesterUserId === session?.user?.id;
                const canAccept = s.availableActions.includes('ACCEPT');
                const canReject = s.availableActions.includes('REJECT');
                const canCancel = s.availableActions.includes('CANCEL');

                return (
                  <article key={s.id} className="swap-card">
                    <div className="swap-card__header">
                      <span className="swap-card__id">{isRequester ? '📤 Enviada por ti' : '📥 Recibida'}</span>
                      {getStatusBadge(s.status)}
                    </div>

                    <div className="swap-comparison">
                      <div className="swap-comparison__side">
                        <span className="swap-comparison__label">
                          {isRequester ? 'Tu Turno a Ceder:' : `Turno de ${s.requesterName}:`}
                        </span>
                        {s.sourceShift && (
                          <span className="swap-comparison__shift">
                            📅 {formatDateReadable(s.sourceShift.startsAt, timeZone)} (
                            {formatTimeRange(s.sourceShift.startsAt, s.sourceShift.endsAt, timeZone)})
                          </span>
                        )}
                      </div>

                      <div className="swap-comparison__arrow">⇄</div>

                      <div className="swap-comparison__side">
                        <span className="swap-comparison__label">
                          {isRequester ? `Turno de ${s.recipientName}:` : 'Tu Turno a Ceder:'}
                        </span>
                        {s.targetShift && (
                          <span className="swap-comparison__shift">
                            📅 {formatDateReadable(s.targetShift.startsAt, timeZone)} (
                            {formatTimeRange(s.targetShift.startsAt, s.targetShift.endsAt, timeZone)})
                          </span>
                        )}
                      </div>
                    </div>

                    {s.resolutionNote && (
                      <div style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', fontStyle: 'italic' }}>
                        Nota: "{s.resolutionNote}"
                      </div>
                    )}

                    <div className="swap-card__actions">
                      {canAccept && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--success"
                          onClick={() => handleAcceptSwap(s)}
                        >
                          Aceptar
                        </button>
                      )}
                      {canReject && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--danger"
                          onClick={() => handleRejectSwap(s)}
                        >
                          Rechazar
                        </button>
                      )}
                      {canCancel && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--outline"
                          onClick={() => handleCancelSwap(s)}
                        >
                          Cancelar solicitud
                        </button>
                      )}
                    </div>
                  </article>
                );
              })}
            </div>
          )}
        </section>

        {/* Sección de Mis Solicitudes de Cesión (Bolsa de Cobertura) */}
        <section style={{ marginTop: 'var(--space-6)' }} aria-label="Mis Cesiones en Bolsa de Cobertura">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 'var(--space-3)' }}>
            <h2 className="my-schedule__section-title" style={{ margin: 0 }}>Mis Cesiones en Bolsa de Cobertura</h2>
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              onClick={fetchMyDrops}
              disabled={isLoadingDrops}
            >
              <IconRefresh size={14} />
              Actualizar
            </button>
          </div>

          {isLoadingDrops ? (
            <p className="my-schedule__state-desc">Cargando tus solicitudes de cesión...</p>
          ) : myDrops.length === 0 ? (
            <p className="my-schedule__state-desc">
              No tienes solicitudes de cesión activas ni recientes. Puedes ceder un turno futuro desde tu calendario semanal arriba para que un compañero lo cubra.
            </p>
          ) : (
            <div className="swaps__grid">
              {myDrops.map((d) => {
                const isActive = d.status === 'DISPONIBLE_EN_BOLSA';
                return (
                  <article key={d.id} className={`swap-card ${isActive ? 'my-schedule__shift-card--drop-active' : ''}`}>
                    <div className="swap-card__header">
                      <span className="swap-card__id">🤝 Cesión #{d.id.substring(0, 8)}</span>
                      <span className={`shift-drop-badge ${
                        isActive
                          ? 'shift-drop-badge--active'
                          : d.status === 'APROBADA'
                          ? 'shift-drop-badge--approved'
                          : 'shift-drop-badge--withdrawn'
                      }`}>
                        {d.status === 'DISPONIBLE_EN_BOLSA'
                          ? 'Disponible en Bolsa'
                          : d.status === 'APROBADA'
                          ? 'Cubierto / Aprobado'
                          : d.status === 'RETIRADA'
                          ? 'Retirada'
                          : d.status === 'RECHAZADA'
                          ? 'Rechazada'
                          : 'Vencida'}
                      </span>
                    </div>

                    <div style={{ fontSize: 'var(--text-sm)', display: 'flex', flexDirection: 'column', gap: '4px', margin: 'var(--space-2) 0' }}>
                      <div style={{ fontWeight: 600 }}>{formatDateReadable(d.startsAt, timeZone)}</div>
                      <div style={{ color: 'var(--text-muted)' }}>
                        🕒 {formatTimeRange(d.startsAt, d.endsAt, timeZone)}
                      </div>
                      <div style={{ color: 'var(--text-muted)' }}>
                        💼 {d.positionName || 'Puesto asignado'}
                      </div>
                      {d.reasonNote && (
                        <div style={{ fontStyle: 'italic', fontSize: 'var(--text-xs)', marginTop: '4px' }}>
                          «{d.reasonNote}»
                        </div>
                      )}
                    </div>

                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: 'var(--space-2)', paddingTop: 'var(--space-2)', borderTop: '1px solid var(--border)' }}>
                      <span style={{ fontSize: 'var(--text-xs)', color: 'var(--text-muted)' }}>
                        {d.claimsCount} {d.claimsCount === 1 ? 'postulación' : 'postulaciones'}
                      </span>
                      {isActive && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--outline"
                          style={{ fontSize: 'var(--text-xs)', color: '#92400e', borderColor: '#fde68a' }}
                          onClick={() => handleWithdrawDrop(d.id)}
                          disabled={withdrawingDropId === d.id}
                        >
                          {withdrawingDropId === d.id ? 'Retirando...' : 'Retirar Cesión'}
                        </button>
                      )}
                    </div>
                  </article>
                );
              })}
            </div>
          )}
        </section>
      </div>
    );
  };

  return (
    <div className="my-schedule-page">
      {/* Cabecera */}
      <header className="my-schedule__header">
        <div className="my-schedule__header-row">
          <img src={scheduleArt} alt="" aria-hidden="true" className="page-header-art my-schedule__header-art" />
          <div className="my-schedule__header-copy">
            <span className="my-schedule__eyebrow">Portal del Colaborador</span>
            <h1 className="my-schedule__title">Mi Horario Personal</h1>
            <p className="my-schedule__subtitle">
              Consulta tus turnos de trabajo publicados y sincronizados con la zona horaria oficial ({timeZone}).
            </p>
          </div>
          <div className="my-schedule__header-actions">
            {scheduleData && scheduleData.shifts && scheduleData.shifts.length > 0 && (
              <button
                type="button"
                className="swap-btn swap-btn--outline"
                onClick={handleDownloadIcs}
                disabled={isDownloadingIcs}
                style={{ padding: 'var(--space-2) var(--space-4)', fontWeight: 600, display: 'inline-flex', alignItems: 'center', gap: '6px' }}
                title="Descargar calendario (.ics) de la semana seleccionada"
              >
                <IconCalendar size={16} aria-hidden="true" />
                {isDownloadingIcs ? 'Descargando .ics...' : 'Descargar .ics'}
              </button>
            )}
            <Link
              to="/app/turnos-abiertos"
              className="swap-btn swap-btn--outline"
              style={{ textDecoration: 'none', padding: 'var(--space-2) var(--space-4)', fontWeight: 600 }}
            >
              Ver turnos abiertos
            </Link>
          </div>
        </div>
      </header>

      {/* Selector de semana */}
      <nav className="my-schedule__week-nav" aria-label="Selector de semana">
        <div className="my-schedule__week-label">
          <span className="my-schedule__week-title">{weekRangeTitle}</span>
          <span className="my-schedule__week-tz">Zona horaria: {timeZone}</span>
        </div>

        <div className="my-schedule__week-controls">
          <button
            type="button"
            className="my-schedule__week-btn"
            onClick={handlePrevWeek}
            disabled={isLoading}
            aria-label="Semana anterior"
          >
            ← Anterior
          </button>
          <button
            type="button"
            className={`my-schedule__week-btn ${isCurrentWeek ? 'my-schedule__week-btn--today' : ''}`}
            onClick={handleCurrentWeek}
            disabled={isLoading}
            aria-label="Ir a la semana actual (hoy)"
          >
            Hoy
          </button>
          <button
            type="button"
            className="my-schedule__week-btn"
            onClick={handleNextWeek}
            disabled={isLoading}
            aria-label="Semana siguiente"
          >
            Siguiente →
          </button>
          <div className="my-schedule__date-picker-wrapper">
            <label htmlFor="my-schedule-week-date-picker" className="sr-only">
              Elegir fecha para ver su semana
            </label>
            <div>
              <DatePicker timeZone={timeZone}
                id="my-schedule-week-date-picker"
                className="my-schedule__date-picker"
                value={currentWeekStart}
                mode="week" onSelectDate={handleDateChange}
                disabled={isLoading}
                aria-label="Elegir cualquier fecha para ver su semana"
                title="Elegir cualquier fecha para navegar a su semana (lunes a domingo)"
              />
            </div>
          </div>
        </div>
      </nav>

      <section className="personal-dashboard" aria-label="Resumen personal de la semana seleccionada">
        <div className="personal-dashboard__chart">
          <div className="personal-dashboard__chart-header">
            <div>
              <h2>Tiempo registrado</h2>
              <p>{weekRangeTitle} · jornadas cerradas</p>
            </div>
            <strong>{attendanceLoading ? '…' : attendanceRecords ? formatDurationMinutes(totalRecordedMinutes) : '—'}</strong>
          </div>
          {attendanceLoading ? <p className="personal-dashboard__message">Cargando asistencia…</p> : !attendanceRecords ? (
            <p className="personal-dashboard__message">No se pudo consultar la asistencia.</p>
          ) : (
            <div className="personal-dashboard__bars" aria-label="Tiempo bruto registrado por día de inicio">
              {AVAILABILITY_DAYS.map(({ name }, index) => (
                <div className="personal-dashboard__bar-item" key={name}>
                  <span className="personal-dashboard__bar-value">{formatDurationMinutes(Math.floor(dailyRecordedMinutes[index]))}</span>
                  <div className="personal-dashboard__bar-track" aria-hidden="true">
                    <span style={{ height: `${(dailyRecordedMinutes[index] / highestDayMinutes) * 100}%` }} />
                  </div>
                  <span>{name.slice(0, 3)}</span>
                </div>
              ))}
            </div>
          )}
          <p className="personal-dashboard__note">Tiempo bruto de jornadas iniciadas en la semana, incluye pausas y el tiempo posterior al domingo. Las jornadas abiertas se cuentan al cerrarse.</p>
        </div>
        <div className="personal-dashboard__cards">
          <article className="personal-dashboard__card">
            <span className="personal-dashboard__card-icon"><IconClock size={19} /></span>
            <div><h3>Asistencia actual</h3>
              <strong>{attendanceLoading ? 'Consultando…' : attendanceStatus ? (attendanceStatus.activeBreak ? 'En pausa' : attendanceStatus.status === 'ABIERTA' ? 'Jornada abierta' : 'Sin jornada abierta') : 'No disponible'}</strong>
              <Link to="/app/asistencia">Ver mi asistencia →</Link>
            </div>
          </article>
          <article className="personal-dashboard__card">
            <span className="personal-dashboard__card-icon"><IconCalendar size={19} /></span>
            <div><h3>Próximo turno de esta semana</h3>
              <strong>{isLoading ? 'Consultando…' : errorProblem ? 'No disponible' : scheduleData?.scheduleStatus === 'UNPUBLISHED' ? 'Horario no publicado' : nextShift ? formatDateReadable(nextShift.startsAt, timeZone) : 'Sin turnos próximos'}</strong>
              {nextShift && <p>{formatTimeRange(nextShift.startsAt, nextShift.endsAt, timeZone)} · {nextShift.positionName}</p>}
            </div>
          </article>
        </div>
      </section>

      {/* Sección de Disponibilidad Habitual Recurrente */}
      <section
        className="my-schedule__panel"
        aria-label="Mi Disponibilidad Habitual Semanal"
      >
        <div className="my-schedule__panel-header">
          <div>
            <h2 style={{ fontSize: 'var(--text-base)', fontWeight: 600, margin: 0, color: 'var(--ink)' }}>
              Mi Disponibilidad Habitual Semanal
            </h2>
            <p style={{ margin: '2px 0 0 0', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
              Franjas horarias preferentes para orientar al equipo supervisor al planificar turnos.
            </p>
          </div>
          <button
            type="button"
            className="swap-btn swap-btn--outline"
            style={{ fontSize: 'var(--text-xs)' }}
            onClick={() => setIsAvailabilityModalOpen(true)}
          >
            Configurar disponibilidad
          </button>
        </div>

        {weeklyAvailability.length > 0 && (
          <p className="my-schedule__availability-legend">Las barras muestran tus franjas habituales entre las 00:00 y las 24:00.</p>
        )}
        <div className="my-schedule__availability-grid">
          {AVAILABILITY_DAYS.map(({ day, name }) => {
            const daySlots = weeklyAvailability
              .filter((s) => s.dayOfWeek === day)
              .sort((a, b) => a.startTime.localeCompare(b.startTime));
            return (
              <div
                key={day}
                className={`my-schedule__availability-day ${daySlots.length ? 'my-schedule__availability-day--set' : ''}`}
              >
                <div className="my-schedule__availability-name">
                  {name}
                </div>
                {daySlots.length === 0 ? (
                  <div className="my-schedule__availability-empty">
                    Sin franjas registradas
                  </div>
                ) : (
                  daySlots.map((s, idx) => (
                    <div
                      key={idx}
                      className="my-schedule__availability-slot"
                    >
                      {s.startTime} - {s.endTime}
                    </div>
                  ))
                )}
                {daySlots.length > 0 && (
                  <div className="my-schedule__availability-timeline" aria-hidden="true">
                    {daySlots.map((slot, index) => {
                      const [startHour, startMinute] = slot.startTime.split(':').map(Number);
                      const [endHour, endMinute] = slot.endTime.split(':').map(Number);
                      const start = startHour * 60 + startMinute;
                      const end = endHour * 60 + endMinute;
                      return (
                        <span
                          key={index}
                          style={{ left: `${(start / 1440) * 100}%`, width: `${(Math.max(0, end - start) / 1440) * 100}%` }}
                        />
                      );
                    })}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </section>

      {/* Contenido según estado */}
      {renderScheduleContent()}

      <div className="my-schedule__personal-details">
      {/* Sección de Acreditaciones y Habilitaciones Personales (Bloque 2) */}
      <section
        className="my-schedule__panel"
        aria-label="Mis Acreditaciones y Habilitaciones"
      >
        <div className="my-schedule__panel-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconAward size={20} />
            <div>
              <h2 style={{ fontSize: 'var(--text-base)', fontWeight: 600, margin: 0, color: 'var(--ink)' }}>
                Mis Acreditaciones y Habilitaciones
              </h2>
              <p style={{ margin: '2px 0 0 0', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
                Certificaciones corporativas registradas a tu nombre y periodos de vigencia temporal.
              </p>
            </div>
          </div>
          <button
            type="button"
            className="swap-btn swap-btn--outline"
            style={{ fontSize: 'var(--text-xs)' }}
            onClick={fetchMyCertifications}
            disabled={isLoadingMyCerts}
            title="Actualizar listado de acreditaciones"
          >
            <IconRefresh size={12} />
            <span>Actualizar</span>
          </button>
        </div>

        {/* Alerta de Próximo Vencimiento (<= 30 días) */}
        {(() => {
          const expiring = myCertifications.filter((c) => {
            const status = getAccreditationStatus(c.status, c.validFrom, c.validUntil);
            return status.kind === 'EXPIRING_SOON';
          });
          if (expiring.length === 0) return null;
          return (
            <div
              style={{
                marginBottom: 'var(--space-4)',
                padding: 'var(--space-3) var(--space-4)',
                backgroundColor: '#fffbeb',
                border: '1px solid #fef3c7',
                borderRadius: 'var(--radius-md)',
                color: '#92400e',
                fontSize: 'var(--text-xs)',
                display: 'flex',
                alignItems: 'center',
                gap: '8px'
              }}
              role="alert"
            >
              <IconAlertTriangle size={18} />
              <div>
                <strong>Aviso de próximo vencimiento:</strong> Tienes {expiring.length} certificación(es) que vence(n) en los próximos 30 días ({expiring.map(e => e.certificationCode).join(', ')}). Contacta con la administración para gestionar su renovación.
              </div>
            </div>
          );
        })()}

        {isLoadingMyCerts ? (
          <div style={{ padding: 'var(--space-4)', textAlign: 'center', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
            Cargando acreditaciones...
          </div>
        ) : myCertsError ? (
          <div style={{ padding: 'var(--space-3)', color: 'var(--danger)', fontSize: 'var(--text-xs)' }}>
            {myCertsError}
          </div>
        ) : myCertifications.length === 0 ? (
          <div style={{ padding: 'var(--space-4)', textAlign: 'center', background: '#fafafa', borderRadius: 'var(--radius-md)', fontSize: 'var(--text-xs)', color: 'var(--muted)' }}>
            No tienes acreditaciones personales registradas en tu perfil.
          </div>
        ) : (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 220px), 1fr))', gap: 'var(--space-3)' }}>
            {myCertifications.map((cert) => {
              const statusInfo = getAccreditationStatus(cert.status, cert.validFrom, cert.validUntil);
              const isRevoked = cert.status === 'REVOKED';

              let bg = '#e9f7f1';
              let text = '#065f46';
              let border = '#a7f3d0';
              if (statusInfo.kind === 'EXPIRING_SOON') {
                bg = '#fef3c7'; text = '#92400e'; border = '#fcd34d';
              } else if (statusInfo.kind === 'FUTURE') {
                bg = '#eff6ff'; text = '#1e40af'; border = '#bfdbfe';
              } else if (statusInfo.kind === 'EXPIRED') {
                bg = '#fee2e2'; text = '#991b1b'; border = '#fca5a5';
              } else if (statusInfo.kind === 'REVOKED') {
                bg = '#f1f5f9'; text = '#475569'; border = '#cbd5e1';
              }

              return (
                <div
                  key={cert.id}
                  style={{
                    border: '1px solid var(--border)',
                    borderRadius: 'var(--radius-md)',
                    padding: 'var(--space-3) var(--space-4)',
                    background: isRevoked ? '#fafafa' : 'var(--surface-raised, #ffffff)',
                    opacity: isRevoked ? 0.75 : 1
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: '8px', marginBottom: '4px' }}>
                    <span style={{ fontWeight: 700, fontSize: 'var(--text-sm)', color: 'var(--ink)' }}>
                      {cert.certificationCode}
                    </span>
                    <span
                      style={{
                        fontSize: '11px',
                        fontWeight: 600,
                        padding: '2px 8px',
                        borderRadius: 'var(--radius-pill)',
                        backgroundColor: bg,
                        color: text,
                        border: `1px solid ${border}`
                      }}
                      title={statusInfo.description}
                    >
                      {statusInfo.label}
                    </span>
                  </div>
                  <div style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', marginBottom: '8px' }}>
                    {cert.certificationName}
                  </div>
                  <div style={{ fontSize: '11px', color: 'var(--muted)', display: 'flex', flexDirection: 'column', gap: '2px' }}>
                    <span>Vigencia: <strong>{formatDisplayDate(cert.validFrom)}</strong> al <strong>{cert.validUntil ? formatDisplayDate(cert.validUntil) : 'Indefinido'}</strong></span>
                    {isRevoked && (
                      <span style={{ color: '#c53030' }}>
                        Revocada: {cert.revocationReason ? `"${cert.revocationReason}"` : 'Sí'}
                      </span>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        )}

        {/* Cláusula de neutralidad obligatoria */}
        <div
          style={{
            marginTop: 'var(--space-4)',
            padding: 'var(--space-3)',
            backgroundColor: '#f8fafc',
            border: '1px solid #e2e8f0',
            borderRadius: 'var(--radius-md)',
            fontSize: '11px',
            color: 'var(--ink-secondary)',
            lineHeight: 1.5
          }}
        >
          <strong>Aviso de cobertura horaria y elegibilidad:</strong> La vigencia registrada refleja la habilitación técnica de la acreditación. La aptitud para realizar cada turno programado depende de que dicha vigencia cubra completamente el intervalo de inicio a fin del turno en la zona horaria organizacional ({timeZone}), considerando renovaciones consecutivas sin huecos y turnos nocturnos.
        </div>
      </section>

      {session?.user.role === 'COLABORADOR' ? (
      <section className="my-schedule__panel my-schedule__absence-link" aria-labelledby="absence-link-title">
        <span className="my-schedule__absence-icon" aria-hidden="true"><IconCalendar size={20} /></span>
        <div>
          <h2 id="absence-link-title">Vacaciones y permisos</h2>
          <p>Consulta tu saldo y gestiona tus solicitudes.</p>
          <Link to="/app/ausencias">Ir a mis ausencias <span aria-hidden="true">→</span></Link>
        </div>
      </section>
      ) : <VacationBalanceWidget />}
      </div>

      {/* Modal para solicitar intercambio */}
      <RequestSwapModal
        isOpen={selectedShiftForSwap !== null}
        onClose={() => setSelectedShiftForSwap(null)}
        sourceShift={selectedShiftForSwap}
        timeZone={timeZone}
        onSwapCreated={() => {
          fetchMySwaps();
          fetchSchedule(currentWeekStart);
        }}
      />

      {/* Modal para solicitar cesión de turno (Bolsa de Cobertura) */}
      <RequestShiftDropModal
        isOpen={selectedShiftForDrop !== null}
        onClose={() => setSelectedShiftForDrop(null)}
        shift={selectedShiftForDrop}
        timeZone={timeZone}
        onDropCreated={() => {
          fetchMyDrops();
          fetchSchedule(currentWeekStart);
        }}
      />

      {/* Modal para configurar disponibilidad habitual */}
      <WeeklyAvailabilityModal
        isOpen={isAvailabilityModalOpen}
        initialSlots={weeklyAvailability}
        onClose={() => setIsAvailabilityModalOpen(false)}
        onSave={handleSaveWeeklyAvailability}
        isSaving={isSavingAvailability}
      />
    </div>
  );
}

function formatDisplayDate(dateStr: string): string {
  if (!dateStr || dateStr.length < 10) return dateStr;
  const parts = dateStr.substring(0, 10).split('-');
  if (parts.length !== 3) return dateStr;
  return `${parts[2]}/${parts[1]}/${parts[0]}`;
}
