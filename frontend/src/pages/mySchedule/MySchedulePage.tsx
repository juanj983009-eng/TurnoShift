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
import type { SwapDetailResponse } from '../../types/swap';
import type { ShiftDropResponse } from '../../types/shiftDrop';
import { MySwapsSection, type SwapFilterTab, type SwapDirectionFilter } from './MySwapsSection';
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
  IconAward,
  IconDownload,
  IconBuilding,
  IconHistory
} from '../../components/common/Icons';
import {
  calculateShiftBreakSummary,
  calculateWeeklyHoursSummary,
  resolveShiftPositionDisplay,
  capitalizeFirst
} from '../../utils/myScheduleUtils';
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
  const orgTimeZone = session?.organization?.timeZone || 'UTC';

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
  const timeZone = scheduleData?.timezoneId || orgTimeZone;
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

  // Intercambios personales (paginación y filtros en servidor)
  const SWAP_PAGE_SIZE = 6;
  const [mySwaps, setMySwaps] = useState<SwapDetailResponse[]>([]);
  const [isLoadingSwaps, setIsLoadingSwaps] = useState<boolean>(false);
  const [swapsError, setSwapsError] = useState<string | null>(null);
  const [swapFilterTab, setSwapFilterTab] = useState<SwapFilterTab>('ALL');
  const [swapDirectionFilter, setSwapDirectionFilter] = useState<SwapDirectionFilter>('ALL');
  const [swapSearchQuery, setSwapSearchQuery] = useState<string>('');
  const [swapPage, setSwapPage] = useState<number>(0);
  const [swapTotalItems, setSwapTotalItems] = useState<number>(0);
  const [swapTotalPages, setSwapTotalPages] = useState<number>(0);
  const [swapCounts, setSwapCounts] = useState<Record<string, number>>({ ALL: 0, PENDING: 0, COMPLETED: 0 });
  const [activeSwapAssignmentIds, setActiveSwapAssignmentIds] = useState<string[]>([]);
  const [selectedShiftForSwap, setSelectedShiftForSwap] = useState<MyPublishedShiftItemResponse | null>(null);

  // Cesiones de turno (Bloque 5 / V41)
  const [myDrops, setMyDrops] = useState<ShiftDropResponse[]>([]);
  const [isLoadingDrops, setIsLoadingDrops] = useState<boolean>(false);
  const [dropsError, setDropsError] = useState<string | null>(null);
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

  const swapRequestIdRef = useRef<number>(0);

  const fetchMySwaps = useCallback(async () => {
    const reqId = ++swapRequestIdRef.current;
    setIsLoadingSwaps(true);
    setSwapsError(null);
    try {
      const res = await swapApi.getMySwapsPage({
        filter: swapFilterTab,
        direction: swapDirectionFilter,
        q: swapSearchQuery,
        page: swapPage,
        size: SWAP_PAGE_SIZE
      });
      if (reqId !== swapRequestIdRef.current) return;
      setMySwaps(res.items ?? []);
      setSwapTotalItems(res.totalItems ?? 0);
      setSwapTotalPages(res.totalPages ?? 0);
      setSwapCounts(res.counts ?? { ALL: 0, PENDING: 0, COMPLETED: 0 });
      setActiveSwapAssignmentIds(res.activeSourceAssignmentIds ?? []);
    } catch {
      if (reqId !== swapRequestIdRef.current) return;
      setMySwaps([]);
      setSwapTotalItems(0);
      setSwapTotalPages(0);
      setSwapsError('No fue posible consultar tus solicitudes de intercambio.');
    } finally {
      if (reqId === swapRequestIdRef.current) {
        setIsLoadingSwaps(false);
      }
    }
  }, [swapFilterTab, swapDirectionFilter, swapSearchQuery, swapPage]);

  const fetchMyDrops = useCallback(async () => {
    setIsLoadingDrops(true);
    setDropsError(null);
    try {
      const data = await shiftDropApi.getMyDrops();
      setMyDrops(data);
    } catch {
      setMyDrops([]);
      setDropsError('No fue posible consultar tus cesiones en bolsa de cobertura.');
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
        <div className="my-schedule__loading" aria-busy="true" aria-live="polite">
          <div className="my-schedule__state-card my-schedule__state-card--loading">
            <span className="app-loading-spinner" aria-hidden="true" />
            <div>
              <h2 className="my-schedule__state-title">Cargando horario...</h2>
              <p className="my-schedule__state-desc">Consultando turnos vigentes en {timeZone}.</p>
            </div>
          </div>
          <div className="my-schedule__skeleton-grid" aria-hidden="true">
            <div className="my-schedule__skeleton-card" />
            <div className="my-schedule__skeleton-card" />
            <div className="my-schedule__skeleton-card" />
          </div>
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
            <IconCalendar size={24} />
          </div>
          <div className="my-schedule__state-body">
            <span className="my-schedule__badge my-schedule__badge--unpublished">Sin publicación</span>
            <h2 className="my-schedule__state-title">Horario no publicado</h2>
            <p className="my-schedule__state-desc">
              Tus turnos de esta semana aparecerán aquí cuando supervisión publique el cuadrante oficial.
            </p>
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
            <IconCheck size={24} />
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
    const hoursSummary = calculateWeeklyHoursSummary(sortedShifts, scheduleData.totalPlannedMinutes);
    const uniqueSites = new Set(sortedShifts.map((s) => s.siteName).filter(Boolean));
    const todayStr = getLocalDateString(new Date(), timeZone);
    const now = Date.now();

    return (
      <div className="my-schedule__published-stack">
        {/* Resumen compacto de horas planificadas y publicación vigente */}
        <div className="my-schedule__summary-grid" role="region" aria-label="Resumen semanal">
          <div className="my-schedule__summary-card">
            <div className="my-schedule__summary-icon my-schedule__summary-icon--hours" aria-hidden="true">
              <IconClock size={18} />
            </div>
            <div className="my-schedule__summary-body">
              <span className="my-schedule__summary-label">Total Planificado</span>
              <div className="my-schedule__summary-value-row">
                <span className="my-schedule__summary-value">
                  {formatDurationMinutes(hoursSummary.netMinutes)}
                </span>
                {hoursSummary.nonComputableBreakMinutes > 0 && (
                  <span className="my-schedule__summary-chip" title="Horas netas descontando pausas no computables">
                    Netas
                  </span>
                )}
              </div>
              <span className="my-schedule__summary-meta">
                {sortedShifts.length} {sortedShifts.length === 1 ? 'turno' : 'turnos'} en la semana
                {uniqueSites.size > 1 ? ` · ${uniqueSites.size} sedes` : ''}
                {hoursSummary.nonComputableBreakMinutes > 0
                  ? ` · ${formatDurationMinutes(hoursSummary.grossMinutes)} brutos (−${formatDurationMinutes(hoursSummary.nonComputableBreakMinutes)} pausas no comp.)`
                  : hoursSummary.computableBreakMinutes > 0
                  ? ` · incl. ${formatDurationMinutes(hoursSummary.computableBreakMinutes)} pausas comp.`
                  : ''}
              </span>
            </div>
          </div>

          <div className="my-schedule__summary-card">
            <div className="my-schedule__summary-icon my-schedule__summary-icon--pub" aria-hidden="true">
              <IconCheck size={18} />
            </div>
            <div className="my-schedule__summary-body">
              <span className="my-schedule__summary-label">Publicación Vigente</span>
              <div className="my-schedule__summary-value-row">
                <span className="my-schedule__summary-value">
                  {scheduleData.publicationNumber != null ? `Versión ${scheduleData.publicationNumber}` : 'Publicado'}
                </span>
                <span className="my-schedule__badge my-schedule__badge--published">Vigente</span>
              </div>
              <span className="my-schedule__summary-meta">
                {scheduleData.publishedAt
                  ? `Publicado el ${formatDateReadable(scheduleData.publishedAt, timeZone)}`
                  : 'Aprobado oficialmente'}
              </span>
            </div>
          </div>
        </div>

        {/* Listado de turnos */}
        <section className="my-schedule__shifts-section" aria-label="Turnos programados de la semana">
          <div className="my-schedule__shifts-toolbar">
            <div className="my-schedule__shifts-heading">
              <h2 className="my-schedule__section-title">Turnos Asignados</h2>
              <span className="my-schedule__count-pill">{sortedShifts.length}</span>
              {hoursSummary.hasPositionRenames && (
                <span
                  className="my-schedule__rename-note"
                  title="Los puestos renombrados en el catálogo muestran su nombre actual junto al nombre histórico guardado en la publicación"
                >
                  <IconHistory size={13} aria-hidden="true" />
                  Nombre actual del catálogo con historial de publicación
                </span>
              )}
            </div>
            <button
              type="button"
              className="my-schedule__ics-btn"
              onClick={handleDownloadIcs}
              disabled={isDownloadingIcs}
              aria-busy={isDownloadingIcs}
              title="Descargar tus turnos publicados en formato iCalendar (.ics)"
            >
              <IconDownload size={15} aria-hidden="true" />
              <span>{isDownloadingIcs ? 'Descargando .ics...' : 'Descargar calendario (.ics)'}</span>
            </button>
          </div>

          {icsDownloadError && (
            <div className="my-schedule__inline-alert my-schedule__inline-alert--error" role="alert">
              <IconAlertTriangle size={16} aria-hidden="true" />
              <span className="my-schedule__inline-alert-text">{icsDownloadError}</span>
              <button
                type="button"
                className="my-schedule__inline-alert-close"
                onClick={() => setIcsDownloadError(null)}
                aria-label="Cerrar mensaje de error"
              >
                ✕
              </button>
            </div>
          )}

          <div className="my-schedule__shifts-grid">
            {sortedShifts.map((shift) => {
              const startsMs = Date.parse(shift.startsAt);
              const endsMs = Date.parse(shift.endsAt);
              const isFuture = startsMs > now;
              const isOngoing = startsMs <= now && endsMs > now;
              const isPast = endsMs <= now;
              const isTodayShift = getLocalDateString(new Date(shift.startsAt), timeZone) === todayStr;

              const activeDrop = myDrops.find(
                (d) => d.assignmentId === shift.assignmentId && d.status === 'DISPONIBLE_EN_BOLSA'
              );
              const hasActiveSwap =
                activeSwapAssignmentIds.includes(shift.assignmentId) ||
                mySwaps.some(
                  (s) =>
                    (s.sourceShift?.assignmentId === shift.assignmentId || (s as any).sourceAssignmentId === shift.assignmentId) &&
                    (s.status === 'PENDIENTE_COMPANERO' || s.status === 'PENDIENTE_SUPERVISOR')
                );

              const breakSummary = calculateShiftBreakSummary(shift);
              const positionDisplay = resolveShiftPositionDisplay(shift);

              const cardStateClass = activeDrop
                ? 'my-schedule__shift-card--drop-active'
                : hasActiveSwap
                ? 'my-schedule__shift-card--swap-active'
                : isPast
                ? 'my-schedule__shift-card--past'
                : isOngoing
                ? 'my-schedule__shift-card--ongoing'
                : '';

              return (
                <article
                  key={shift.assignmentId}
                  className={`my-schedule__shift-card ${cardStateClass}`}
                >
                  <div className="my-schedule__shift-header">
                    <div className="my-schedule__shift-date-wrap">
                      <span className="my-schedule__shift-day-name">
                        {capitalizeFirst(formatDateReadable(shift.startsAt, timeZone))}
                      </span>
                      {isTodayShift && (
                        <span className="my-schedule__today-pill">Hoy</span>
                      )}
                    </div>
                    <div className="my-schedule__shift-badges">
                      {activeDrop ? (
                        <span className="shift-drop-badge shift-drop-badge--active">
                          Cesión solicitada · {activeDrop.claimsCount} {activeDrop.claimsCount === 1 ? 'postulante' : 'postulantes'}
                        </span>
                      ) : hasActiveSwap ? (
                        <span className="my-schedule__status-pill my-schedule__status-pill--swap">
                          Intercambio en curso
                        </span>
                      ) : isOngoing ? (
                        <span className="my-schedule__status-pill my-schedule__status-pill--ongoing">
                          En curso
                        </span>
                      ) : isPast ? (
                        <span className="my-schedule__status-pill my-schedule__status-pill--past">
                          Finalizado
                        </span>
                      ) : (
                        <span className="my-schedule__status-pill my-schedule__status-pill--confirmed">
                          Confirmado
                        </span>
                      )}
                      <span
                        className="my-schedule__shift-duration"
                        title={
                          breakSummary.nonComputableBreakMinutes > 0
                            ? `${formatDurationMinutes(breakSummary.grossMinutes)} brutos − ${formatDurationMinutes(breakSummary.nonComputableBreakMinutes)} pausa no computable`
                            : undefined
                        }
                      >
                        {formatDurationMinutes(breakSummary.netMinutes)}
                      </span>
                    </div>
                  </div>

                  <div className="my-schedule__shift-time-row">
                    <div className="my-schedule__shift-hours">
                      <IconClock size={16} aria-hidden="true" />
                      <span>{formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}</span>
                    </div>
                    {breakSummary.nonComputableBreakMinutes > 0 && (
                      <span className="my-schedule__shift-gross-note">
                        ({formatDurationMinutes(breakSummary.grossMinutes)} brutos)
                      </span>
                    )}
                  </div>

                  <div className="my-schedule__shift-meta">
                    <span className="my-schedule__shift-meta-item">
                      <IconBriefcase size={14} aria-hidden="true" />
                      <strong className="my-schedule__shift-position-name">{positionDisplay.displayName}</strong>
                    </span>
                    {shift.siteName && (
                      <span className="my-schedule__shift-meta-item my-schedule__shift-meta-item--site">
                        <IconBuilding size={14} aria-hidden="true" />
                        <span>{shift.siteName}</span>
                      </span>
                    )}
                  </div>

                  {positionDisplay.isRenamed && positionDisplay.historicalSnapshotName && (
                    <div
                      className="my-schedule__position-history"
                      title="El nombre del puesto cambió en el catálogo después de publicarse este horario; se conserva el registro original de la publicación."
                    >
                      <IconHistory size={12} aria-hidden="true" />
                      <span>Publicado como: {positionDisplay.historicalSnapshotName}</span>
                    </div>
                  )}

                  {activeDrop && (
                    <div className="shift-drop-responsibility-notice" role="note">
                      <IconAlertTriangle size={14} className="shift-drop-responsibility-icon" aria-hidden="true" />
                      <span>
                        <strong>Responsabilidad activa:</strong> Sigues siendo responsable de este turno hasta que un compañero se postule y la supervisión apruebe la cobertura.
                      </span>
                    </div>
                  )}

                  {shift.plannedBreaks && shift.plannedBreaks.length > 0 && (
                    <details
                      className="my-schedule__planned-breaks"
                      aria-label={`Pausas previstas del turno (${shift.plannedBreaks.length})`}
                    >
                      <summary className="my-schedule__planned-breaks-summary">
                        <span className="my-schedule__planned-breaks-summary-title">
                          <span>
                            Pausas previstas ({shift.plannedBreaks.length})
                            {breakSummary.nonComputableBreakMinutes > 0
                              ? ` · ${formatDurationMinutes(breakSummary.nonComputableBreakMinutes)} no comp.`
                              : breakSummary.computableBreakMinutes > 0
                              ? ` · ${formatDurationMinutes(breakSummary.computableBreakMinutes)} comp.`
                              : ''}
                          </span>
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
                    <div className="my-schedule__shift-actions">
                      {activeDrop ? (
                        <button
                          type="button"
                          className="my-schedule__action-btn my-schedule__action-btn--withdraw"
                          onClick={() => handleWithdrawDrop(activeDrop.id)}
                          disabled={withdrawingDropId === activeDrop.id}
                        >
                          {withdrawingDropId === activeDrop.id ? 'Retirando...' : 'Retirar solicitud de cesión'}
                        </button>
                      ) : hasActiveSwap ? (
                        <div className="my-schedule__action-status">
                          Solicitud de intercambio en curso
                        </div>
                      ) : (
                        <div className="my-schedule__action-pair">
                          <button
                            type="button"
                            className="my-schedule__action-btn"
                            onClick={() => setSelectedShiftForSwap(shift)}
                            title="Proponer un intercambio con un compañero"
                          >
                            Intercambio
                          </button>
                          <button
                            type="button"
                            className="my-schedule__action-btn my-schedule__action-btn--primary"
                            onClick={() => setSelectedShiftForDrop(shift)}
                            title="Poner este turno en la bolsa de cobertura"
                          >
                            Ceder turno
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
        <MySwapsSection
          swaps={mySwaps}
          isLoading={isLoadingSwaps}
          error={swapsError}
          currentUserId={session?.user?.id}
          timeZone={timeZone}
          filterTab={swapFilterTab}
          directionFilter={swapDirectionFilter}
          searchQuery={swapSearchQuery}
          page={swapPage}
          size={SWAP_PAGE_SIZE}
          totalItems={swapTotalItems}
          totalPages={swapTotalPages}
          counts={swapCounts}
          onFilterTabChange={(tab) => {
            setSwapFilterTab(tab);
            setSwapPage(0);
          }}
          onDirectionChange={(dir) => {
            setSwapDirectionFilter(dir);
            setSwapPage(0);
          }}
          onSearchChange={(q) => {
            setSwapSearchQuery(q);
            setSwapPage(0);
          }}
          onPageChange={(nextPage) => setSwapPage(nextPage)}
          onRefresh={fetchMySwaps}
          onAccept={handleAcceptSwap}
          onReject={handleRejectSwap}
          onCancel={handleCancelSwap}
        />

        {/* Sección de Mis Solicitudes de Cesión (Bolsa de Cobertura) */}
        <section className="my-schedule__requests-section" aria-label="Mis Cesiones en Bolsa de Cobertura">
          <div className="my-schedule__requests-header">
            <h2 className="my-schedule__section-title">Mis Cesiones en Bolsa de Cobertura</h2>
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
          ) : dropsError ? (
            <div className="my-schedule__inline-alert my-schedule__inline-alert--error" role="alert">
              <IconAlertTriangle size={16} aria-hidden="true" />
              <span className="my-schedule__inline-alert-text">{dropsError}</span>
              <button type="button" className="swap-btn swap-btn--outline" onClick={fetchMyDrops}>
                Reintentar
              </button>
            </div>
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
                      <span className="swap-card__id">Cesión #{d.id.substring(0, 8)}</span>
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

                    <div className="my-schedule__drop-summary">
                      <div className="my-schedule__drop-date">{capitalizeFirst(formatDateReadable(d.startsAt, timeZone))}</div>
                      <div className="my-schedule__drop-meta">
                        <IconClock size={13} aria-hidden="true" />
                        <span>{formatTimeRange(d.startsAt, d.endsAt, timeZone)}</span>
                      </div>
                      <div className="my-schedule__drop-meta">
                        <IconBriefcase size={13} aria-hidden="true" />
                        <span>{d.positionName || 'Puesto asignado'}</span>
                      </div>
                      {d.reasonNote && (
                        <div className="my-schedule__drop-note">
                          «{d.reasonNote}»
                        </div>
                      )}
                    </div>

                    <div className="my-schedule__drop-footer">
                      <span className="my-schedule__drop-claims">
                        {d.claimsCount} {d.claimsCount === 1 ? 'postulación' : 'postulaciones'}
                      </span>
                      {isActive && (
                        <button
                          type="button"
                          className="my-schedule__action-btn my-schedule__action-btn--withdraw"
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
