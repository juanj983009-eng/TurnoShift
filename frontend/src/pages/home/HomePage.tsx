import { type CSSProperties, useEffect, useRef, useState } from 'react';
import { useAuth } from '../../context/AuthContext';
import { Link, useRouter } from '../../components/routing/Router';
import {
  IconAlertTriangle, IconArrowRight, IconBriefcase,
  IconCalendar, IconCheck, IconClock, IconRefresh, IconSettings, IconUsers
} from '../../components/common/Icons';
import { coverageApi } from '../../api/coverageApi';
import { employeeApi } from '../../api/employeeApi';
import { organizationApi } from '../../api/organizationApi';
import { positionApi } from '../../api/positionApi';
import { scheduleApi } from '../../api/scheduleApi';
import { swapApi } from '../../api/swapApi';
import { unavailabilityApi } from '../../api/unavailabilityApi';
import type { OperationalCoverageReportResponse } from '../../types/coverage';
import type { AccessibleSiteDto } from '../../types/organization';
import type { WeeklyScheduleStateResponse } from '../../types/schedule';
import { addDays, formatWeekRangeReadable, getLocalDateString, getMonday, getWeekDays, localDateTimeToUtcIso } from '../../utils/dateUtils';
import planningArt from '../../assets/illustrations/home-calendar-3d.png';
import { ShiftActivityChart } from './ShiftActivityChart';
import { ShiftsByPositionChart } from './ShiftsByPositionChart';
import './HomePage.css';

const modules = [
  { to: '/app/planificacion', title: 'Planificación', detail: 'Programar y publicar turnos', Icon: IconCalendar, primary: true, tone: 'planning' },
  { to: '/app/intercambios', title: 'Intercambios', detail: 'Solicitudes de cambio', Icon: IconRefresh, tone: 'swaps' },
  { to: '/app/indisponibilidades', title: 'Indisponibilidades', detail: 'Periodos de ausencia', Icon: IconAlertTriangle, tone: 'unavailability' },
  { to: '/app/puestos', title: 'Puestos', detail: 'Catálogo operativo', Icon: IconBriefcase, tone: 'positions' },
  { to: '/app/equipo', title: 'Equipo', detail: 'Directorio de personal', Icon: IconUsers, tone: 'team' },
  { to: '/app/configuracion', title: 'Configuración', detail: 'Empresa y políticas', Icon: IconSettings, adminOnly: true, tone: 'settings' }
];

type Indicators = { people: number | null; swaps: number | null; unavailable: number | null };
type WeekData = {
  positions: { id: string; name: string }[] | null;
  schedule: {
    activeDraft: WeeklyScheduleStateResponse['activeDraft'];
    currentPublication: Pick<NonNullable<WeeklyScheduleStateResponse['currentPublication']>, 'timezoneId'> | null;
    publishedShifts: Pick<
      WeeklyScheduleStateResponse['publishedShifts'][number],
      'employeeId' | 'startsAt' | 'positionId' | 'positionNameSnapshot'
    >[];
  } | null;
  coverage: {
    status: OperationalCoverageReportResponse['status'];
    summary: Pick<OperationalCoverageReportResponse['summary'], 'requirementsCount' | 'fullyCoveredCount' | 'deficitCount' | 'coveragePercentage'>;
    items?: OperationalCoverageReportResponse['items'];
  } | null;
};

type DeficitPreviewItem = {
  id: string;
  positionName: string;
  dayLabel: string;
  timeRange: string;
  assignedLabel: string | null;
};

/**
 * Selecciona hasta `limit` requisitos con déficit de la cobertura actual, ordenando primero el más próximo.
 */
function getTopCoverageDeficits(
  items: OperationalCoverageReportResponse['items'] | undefined,
  weekDays: ReturnType<typeof getWeekDays>,
  timeZone: string,
  nowMs: number,
  limit = 2
): DeficitPreviewItem[] {
  if (!items || items.length === 0) return [];
  const dayByDate = new Map(weekDays.map((day) => [day.date, day]));

  const candidates = items
    .filter((item) => item.status === 'DEFICIT' || (!item.fullyCovered && item.deficitSeconds > 0))
    .map((item) => {
      const { requirement, segments } = item;
      const startShort = requirement.startTime.slice(0, 5);
      const endShort = requirement.endTime.slice(0, 5);
      const endDate = endShort <= startShort ? addDays(requirement.requirementDate, 1) : requirement.requirementDate;
      const startMs = Date.parse(localDateTimeToUtcIso(requirement.requirementDate, startShort, timeZone));
      const endMs = Date.parse(localDateTimeToUtcIso(endDate, endShort, timeZone));
      const isUpcoming = Number.isFinite(endMs) ? endMs > nowMs : true;

      const deficitSegments = segments.filter((seg) => seg.status === 'DEFICIT' || seg.deficit > 0);
      const sourceSegments = deficitSegments.length > 0 ? deficitSegments : segments;
      const assigned =
        sourceSegments.length > 0 ? Math.min(...sourceSegments.map((seg) => seg.plannedCount)) : null;
      const required = requirement.minEmployees;
      const dayInfo = dayByDate.get(requirement.requirementDate);
      const dayLabel = dayInfo ? `${dayInfo.dayShort} ${Number(dayInfo.dayNumber)}` : requirement.requirementDate;

      return {
        id: requirement.id,
        positionName: requirement.positionName,
        dayLabel,
        timeRange: `${startShort}–${endShort}`,
        assignedLabel: assigned !== null && Number.isFinite(required) ? `${assigned} / ${required}` : null,
        isUpcoming,
        startMs: Number.isFinite(startMs) ? startMs : Number.MAX_SAFE_INTEGER
      };
    });

  candidates.sort((a, b) => {
    if (a.isUpcoming !== b.isUpcoming) return a.isUpcoming ? -1 : 1;
    if (a.startMs !== b.startMs) return a.startMs - b.startMs;
    return a.positionName.localeCompare(b.positionName, 'es');
  });

  return candidates.slice(0, limit).map(({ id, positionName, dayLabel, timeRange, assignedLabel }) => ({
    id,
    positionName,
    dayLabel,
    timeRange,
    assignedLabel
  }));
}

const percentFormat = new Intl.NumberFormat('es-PE', { maximumFractionDigits: 1 });

function AnimatedMetricNumber({ value }: { value: number }) {
  const [displayValue, setDisplayValue] = useState(() => {
    if (
      value <= 0 ||
      (typeof window !== 'undefined' &&
        typeof window.matchMedia === 'function' &&
        window.matchMedia('(prefers-reduced-motion: reduce)').matches)
    ) {
      return value;
    }
    return 0;
  });
  const animatedRef = useRef<number | null>(null);

  useEffect(() => {
    const reducedMotion =
      typeof window !== 'undefined' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    if (reducedMotion || value <= 0) {
      setDisplayValue(value);
      animatedRef.current = value;
      return;
    }

    if (animatedRef.current === value) {
      setDisplayValue(value);
      return;
    }

    const start = performance.now();
    const duration = 460;
    let rafId = 0;

    const step = (now: number) => {
      const progress = Math.min(1, (now - start) / duration);
      const eased = 1 - Math.pow(1 - progress, 3);
      setDisplayValue(Math.round(value * eased));
      if (progress < 1) {
        rafId = requestAnimationFrame(step);
      } else {
        animatedRef.current = value;
      }
    };

    rafId = requestAnimationFrame(step);
    return () => cancelAnimationFrame(rafId);
  }, [value]);

  return <>{displayValue}</>;
}

export default function HomePage() {
  const { session } = useAuth();
  const { currentPath } = useRouter();
  const preview = import.meta.env.DEV && new URLSearchParams(currentPath.split('?')[1]).get('vista') === 'ejemplo';
  if (!session || (session.user.role !== 'ADMINISTRADOR' && session.user.role !== 'SUPERVISOR')) return null;

  return <OperationsHome key={session.organization.id + ':' + session.user.id + ':' + session.user.role + ':' + preview}
    preview={preview} timeZone={session.organization.timeZone} name={session.user.displayName}
    isAdmin={session.user.role === 'ADMINISTRADOR'} hasPersonalSchedule={Boolean(session.user.employeeId)} />;
}

function OperationsHome({ timeZone, name, isAdmin, hasPersonalSchedule, preview }: {
  timeZone: string; name: string; isAdmin: boolean; hasPersonalSchedule: boolean; preview: boolean;
}) {
  const now = new Date();
  const today = getLocalDateString(now, timeZone);
  const weekStart = getMonday(today, timeZone);
  const weekRange = formatWeekRangeReadable(weekStart, addDays(weekStart, 6));
  const hour = Number(new Intl.DateTimeFormat('es-PE', { timeZone, hour: 'numeric', hourCycle: 'h23' }).format(now));
  const greeting = hour < 12 ? 'Buenos días' : hour < 19 ? 'Buenas tardes' : 'Buenas noches';

  const [indicators, setIndicators] = useState<Indicators | null>(preview ? { people: 40, swaps: 5, unavailable: 2 } : null);
  const [sites, setSites] = useState<AccessibleSiteDto[] | null>(null);
  const [sitesError, setSitesError] = useState(false);
  const [selectedSiteId, setSelectedSiteId] = useState('');
  const [week, setWeek] = useState<{ key: string; data: WeekData } | null>(null);
  const siteId = selectedSiteId || sites?.find((site) => site.isPrimary)?.id || sites?.[0]?.id || '';
  const weekKey = siteId + ':' + weekStart;
  const weekData: WeekData | null = preview ? {
    positions: null,
    schedule: {
      activeDraft: null,
      currentPublication: { timezoneId: timeZone },
      publishedShifts: getWeekDays(weekStart).flatMap((day, index) => {
        const examplePositions = [
          { id: 'pos-caf', name: 'Barista' },
          { id: 'pos-mant', name: 'Cocina' },
          { id: 'pos-asist', name: 'Atención' },
          { id: 'pos-sup', name: 'Supervisor' }
        ];
        return Array.from({ length: [5, 7, 6, 8, 7, 4, 3][index] }, (_, shift) => {
          const pos = examplePositions[(index + shift) % examplePositions.length];
          return {
            employeeId: 'example-' + ((index + shift) % 12),
            startsAt: localDateTimeToUtcIso(day.date, '09:00', timeZone),
            positionId: pos.id,
            positionNameSnapshot: pos.name
          };
        });
      })
    },
    coverage: {
      status: 'CONFIGURADA',
      summary: { requirementsCount: 12, fullyCoveredCount: 10, deficitCount: 2, coveragePercentage: 92 }
    }
  } : week?.key === weekKey ? week.data : null;

  useEffect(() => {
    if (preview) return;
    let current = true;
    organizationApi.listAccessibleSites().then(
      (result) => { if (current) setSites(result); },
      () => { if (current) setSitesError(true); }
    );
    return () => { current = false; };
  }, [preview]);

  useEffect(() => {
    if (preview) return;
    let current = true;
    const from = new Date();
    const to = new Date(from.getTime() + 7 * 24 * 60 * 60 * 1000);
    void Promise.allSettled([
      employeeApi.getEmployees(true),
      swapApi.getAdminSwaps('PENDIENTE_SUPERVISOR'),
      unavailabilityApi.getOrganizationUnavailabilities(from.toISOString(), to.toISOString(), false)
    ]).then(([people, swaps, unavailable]) => {
      if (current) setIndicators({
        people: people.status === 'fulfilled' ? people.value.length : null,
        swaps: swaps.status === 'fulfilled' ? swaps.value.length : null,
        unavailable: unavailable.status === 'fulfilled' ? unavailable.value.items.length : null
      });
    });
    return () => { current = false; };
  }, [preview, today]);

  useEffect(() => {
    if (preview || !siteId) return;
    let current = true;
    void Promise.allSettled([
      scheduleApi.getWeeklySchedule(weekStart, siteId),
      coverageApi.getCoverage({ weekStart, siteId, source: 'PUBLISHED' }),
      positionApi.getPositions()
    ]).then(([schedule, coverage, positions]) => {
      if (current) setWeek({
        key: siteId + ':' + weekStart,
        data: {
          positions: positions.status === 'fulfilled' ? positions.value : null,
          schedule: schedule.status === 'fulfilled' ? schedule.value : null,
          coverage: coverage.status === 'fulfilled' ? coverage.value : null
        }
      });
    });
    return () => { current = false; };
  }, [preview, siteId, weekStart]);

  const schedule = weekData?.schedule;
  const published = Boolean(schedule?.currentPublication);
  const coverage = published ? weekData?.coverage : null;
  const percentage = coverage?.summary.coveragePercentage ?? null;
  const missingRequirements = coverage?.status === 'NO_CONFIGURADA';
  const deficitCount = coverage?.summary.deficitCount ?? 0;
  const loadingWeek = !preview && ((!sites && !sitesError) || Boolean(siteId && !weekData));
  const weekUnavailable = sitesError || Boolean(weekData && !schedule);
  const shifts = published ? schedule?.publishedShifts ?? [] : [];
  const currentPositionNames = new Map((weekData?.positions ?? []).map(position => [position.id.toLowerCase(), position.name]));
  const chartShifts = shifts.map(shift => ({
    ...shift,
    positionNameSnapshot: currentPositionNames.get(shift.positionId?.toLowerCase() ?? '') || shift.positionNameSnapshot
  }));
  const usingSnapshotNames = !preview && shifts.some(shift => !currentPositionNames.has(shift.positionId?.toLowerCase() ?? ''));
  const shiftCounts = new Map<string, number>();
  const publicationZone = schedule?.currentPublication?.timezoneId ?? timeZone;
  const siteToday = getLocalDateString(now, publicationZone);
  for (const shift of shifts) {
    const shiftDate = getLocalDateString(new Date(shift.startsAt), publicationZone);
    shiftCounts.set(shiftDate, (shiftCounts.get(shiftDate) ?? 0) + 1);
  }
  const weekDays = getWeekDays(weekStart);
  const days = weekDays.map(day => ({ ...day, count: shiftCounts.get(day.date) ?? 0 }));
  const topDeficits =
    published && coverage && !missingRequirements && percentage !== null && deficitCount > 0
      ? getTopCoverageDeficits(coverage.items, weekDays, publicationZone, now.getTime(), 2)
      : [];
  const remainingDeficits = topDeficits.length > 0 ? Math.max(0, deficitCount - topDeficits.length) : 0;
  const clampedPercentage = percentage !== null ? Math.max(0, Math.min(100, percentage)) : 0;
  const ringRadius = 40;
  const ringCircumference = 2 * Math.PI * ringRadius;
  const ringOffset = ringCircumference * (1 - clampedPercentage / 100);
  const planningLink = '/app/planificacion' + (siteId ? '?' + new URLSearchParams({ siteId, weekStart }) : '');
  const weekMessage = loadingWeek ? 'Cargando planificación…' : weekUnavailable
    ? 'No se pudo consultar la planificación.' : !siteId ? 'No tienes sedes disponibles para planificar.'
    : schedule?.activeDraft ? 'El borrador aún no está publicado.' : 'El horario de esta semana aún no se ha publicado.';

  const coverageState: 'loading' | 'error' | 'no_site' | 'unpublished' | 'no_requirements' | 'ready' =
    loadingWeek ? 'loading'
    : weekUnavailable ? 'error'
    : !siteId && !preview ? 'no_site'
    : !published ? 'unpublished'
    : !coverage ? 'error'
    : missingRequirements || percentage === null ? 'no_requirements'
    : 'ready';

  const todayDetail = published ? sites?.find(site => site.id === siteId)?.name :
    weekUnavailable ? 'Consulta no disponible' : !siteId ? 'Sin sede disponible' : 'Semana sin publicar';
  const metrics = [
    { label: 'Personal activo', value: indicators?.people, loading: !indicators, Icon: IconUsers, tone: 'team', detail: 'Colaboradores habilitados' },
    { label: 'Turnos de hoy', value: published ? shiftCounts.get(siteToday) ?? 0 : null, loading: loadingWeek, Icon: IconCalendar, tone: 'schedule', detail: preview ? 'Sede de ejemplo' : sites?.find(site => site.id === siteId)?.name, unavailableDetail: todayDetail },
    { label: 'Intercambios pendientes', value: indicators?.swaps, loading: !indicators, Icon: IconRefresh, tone: 'pending', detail: 'Ir a solicitudes', to: '/app/intercambios' },
    { label: 'Indisponibilidades', value: indicators?.unavailable, loading: !indicators, Icon: IconAlertTriangle, tone: 'availability', detail: 'Próximos 7 días' }
  ];

  return (
    <div className="ops-home">
      <header className="ops-home__hero">
        <div className="ops-home__hero-copy">
          <span className="ops-home__hero-role">{preview ? "Datos de ejemplo" : isAdmin ? "Administrador" : "Supervisor"}</span>
          <h1>{greeting},<br /> {name}</h1>
          <p>Así va tu operación esta semana.</p>
        </div>
        <div className="ops-home__hero-scene" aria-hidden="true">
          <svg viewBox="0 0 760 150" preserveAspectRatio="none" focusable="false">
            <path fill="#c7b7f4" fillOpacity=".46" d="M0 150C85 113 135 128 220 76S362 47 437 102 578 137 656 112 725 123 760 150Z" />
            <path fill="#ac91ee" fillOpacity=".65" d="M150 150C257 150 298 87 374 65S485 99 562 122 679 105 760 150Z" />
            <path fill="#d0b9f8" fillOpacity=".58" d="M280 150C367 150 420 123 478 119S560 139 629 133 721 135 760 150Z" />
            <path fill="none" stroke="#fff" strokeOpacity=".66" strokeWidth="1.5" vectorEffect="non-scaling-stroke" d="M218 51C290 35 333 19 362 0M350 137C443 144 515 143 585 131" />
            <circle cx="218" cy="51" r="4.5" fill="#9276e3" />
          </svg>
          <img className="ops-home__hero-art" src={planningArt} width="1296" height="1200" alt="" />
        </div>
        <div className="ops-home__date">
          <span className="ops-home__icon"><IconCalendar size={22} /></span>
          <div>
            <time dateTime={today}>{new Intl.DateTimeFormat('es-PE', { weekday: 'short', day: 'numeric', month: 'short', year: 'numeric', timeZone }).format(now)}</time>
            <p>{preview ? <Link to="/app/inicio" className="ops-home__preview-exit">Volver a datos reales</Link> : weekRange.split(' · ')[0]}</p>
          </div>
        </div>
      </header>

      <dl className="ops-home__metrics" aria-label="Indicadores operativos">
        {metrics.map(({ label, value, loading, Icon, detail, tone, unavailableDetail, to }, index) => {
          const content = (
            <>
              <dt>
                <span className="ops-home__icon"><Icon size={18} /></span>
                <span>{label}</span>
                {to && <IconArrowRight size={14} className="ops-home__metric-arrow" aria-hidden="true" />}
              </dt>
              <dd>
                {loading ? (
                  <span className="ops-home__metric-skeleton" aria-label="Cargando" />
                ) : value == null ? (
                  <strong className="ops-home__metric-value is-unavailable">
                    <abbr title="Sin datos">—</abbr>
                  </strong>
                ) : (
                  <strong className="ops-home__metric-value">
                    <AnimatedMetricNumber value={value} />
                  </strong>
                )}
                <small>{loading ? 'Consultando…' : value == null ? unavailableDetail ?? 'Consulta no disponible' : detail}</small>
              </dd>
            </>
          );

          return to ? (
            <div
              className={loading ? 'ops-home__metric ops-home__metric--interactive is-loading' : 'ops-home__metric ops-home__metric--interactive is-ready'}
              data-tone={tone}
              style={{ '--metric-index': index } as CSSProperties}
              key={label}
            >
              <Link className="ops-home__metric-link" to={to} aria-label={`${label}: ${value == null ? 'consulta no disponible' : value}. ${detail}`}>
                {content}
              </Link>
            </div>
          ) : (
            <div
              className={loading ? 'ops-home__metric is-loading' : 'ops-home__metric is-ready'}
              data-tone={tone}
              style={{ '--metric-index': index } as CSSProperties}
              key={label}
            >
              {content}
            </div>
          );
        })}
      </dl>

      <div className="ops-home__middle">
        <section className="ops-home__panel ops-home__module-panel" aria-labelledby="home-modules-title">
          <h2 id="home-modules-title">Módulos del sistema</h2>
          <p className="ops-home__module-intro">Gestiona la operación de turnos y tu equipo.</p>
          <nav className="ops-home__modules" aria-label="Módulos del sistema">
            {modules.filter(module => !module.adminOnly || isAdmin).map(({ to, title, detail, Icon, primary, tone }, index) => (
              <Link
                className={primary ? 'ops-home__module ops-home__module--primary' : 'ops-home__module'}
                data-tone={tone}
                style={{ '--mod-index': index } as CSSProperties}
                key={to}
                to={primary ? planningLink : to}
              >
                <span className="ops-home__module-icon" aria-hidden="true">
                  <Icon size={primary ? 20 : 18} />
                </span>
                <span className="ops-home__module-copy">
                  <strong>{title}</strong>
                  <small>{detail}</small>
                </span>
                <span className="ops-home__module-arrow" aria-hidden="true">
                  <IconArrowRight size={15} />
                </span>
              </Link>
            ))}
          </nav>
          {hasPersonalSchedule && <Link className="ops-home__text-link" to="/app/mi-horario">Mi horario <IconArrowRight size={14} /></Link>}
        </section>

        <section className="ops-home__panel ops-home__coverage-panel" aria-labelledby="home-coverage-title" aria-live="polite">
          <div className="ops-home__panel-heading">
            <h2 id="home-coverage-title">Cobertura de turnos</h2>
            {sites && sites.length > 1 ? (
              <select aria-label="Sede de planificación" value={siteId} onChange={event => setSelectedSiteId(event.target.value)}>
                {sites.map(site => <option key={site.id} value={site.id}>{site.name}</option>)}
              </select>
            ) : (preview || sites?.[0]) && <span className="ops-home__site">{preview ? "Sede de ejemplo" : sites?.[0].name}</span>}
          </div>
          {coverageState === 'ready' && coverage && percentage !== null ? (
            <>
              <div className="ops-home__coverage">
                <div className="ops-home__ring">
                  <svg className="ops-home__ring-svg" viewBox="0 0 98 98" aria-hidden="true">
                    <circle
                      className="ops-home__ring-track"
                      cx="49"
                      cy="49"
                      r={ringRadius}
                      fill="none"
                      strokeWidth="8.5"
                    />
                    {clampedPercentage > 0 && (
                      <circle
                        className="ops-home__ring-arc"
                        cx="49"
                        cy="49"
                        r={ringRadius}
                        fill="none"
                        strokeWidth="8.5"
                        strokeLinecap="round"
                        strokeDasharray={ringCircumference}
                        strokeDashoffset={ringOffset}
                        transform="rotate(-90 49 49)"
                        style={
                          {
                            '--ring-circumference': `${ringCircumference}`,
                            '--ring-offset': `${ringOffset}`
                          } as CSSProperties
                        }
                      />
                    )}
                  </svg>
                  <div className="ops-home__ring-center">
                    <strong>{percentFormat.format(percentage)} %</strong>
                    <span>Cobertura</span>
                  </div>
                </div>
                <div className="ops-home__coverage-summary">
                  <p className="ops-home__coverage-line">
                    <strong>{coverage.summary.fullyCoveredCount}</strong> de{' '}
                    <strong>{coverage.summary.requirementsCount}</strong> requisitos cubiertos
                  </p>
                  <p className={deficitCount > 0 ? 'ops-home__coverage-deficit is-warning' : 'ops-home__coverage-deficit is-ok'}>
                    {deficitCount > 0 ? <IconAlertTriangle size={14} aria-hidden="true" /> : <IconCheck size={14} aria-hidden="true" />}
                    <span>{deficitCount > 0 ? `${deficitCount} con déficit` : 'Sin déficit pendiente'}</span>
                  </p>
                </div>
              </div>
              <p className="ops-home__coverage-note">
                Cobertura de personal por tramo
              </p>
              {topDeficits.length > 0 && (
                <ul className="ops-home__coverage-deficits" aria-label="Próximos requisitos con déficit">
                  {topDeficits.map((item) => (
                    <li key={item.id} className="ops-home__coverage-deficit-row">
                      <div className="ops-home__coverage-deficit-main">
                        <strong className="ops-home__coverage-deficit-pos">{item.positionName}</strong>
                        <span className="ops-home__coverage-deficit-meta">
                          {item.dayLabel} · {item.timeRange}
                        </span>
                      </div>
                      {item.assignedLabel && (
                        <span
                          className="ops-home__coverage-deficit-ratio"
                          aria-label={`Asignados ${item.assignedLabel.replace(' / ', ' de ')}`}
                        >
                          {item.assignedLabel}
                        </span>
                      )}
                    </li>
                  ))}
                </ul>
              )}
              <div className="ops-home__coverage-footer">
                {deficitCount > 0 ? (
                  <>
                    <Link className="ops-home__coverage-action" to={planningLink}>
                      <IconAlertTriangle size={14} aria-hidden="true" />
                      <span>Revisar dotación</span>
                      <IconArrowRight size={13} aria-hidden="true" />
                    </Link>
                    {remainingDeficits > 0 && (
                      <span className="ops-home__coverage-more">
                        +{remainingDeficits} más
                      </span>
                    )}
                  </>
                ) : (
                  <Link className="ops-home__text-link ops-home__coverage-link" to={planningLink}>
                    <span>Ver cobertura</span>
                    <IconArrowRight size={13} aria-hidden="true" />
                  </Link>
                )}
              </div>
            </>
          ) : coverageState === 'loading' ? (
            <div className="ops-home__state-box is-loading" role="status">
              <span className="ops-home__state-skeleton" aria-hidden="true" />
              <p>Consultando cobertura semanal…</p>
            </div>
          ) : (
            <div className={coverageState === 'error' ? 'ops-home__state-box is-error' : 'ops-home__state-box'} role="status">
              <span className="ops-home__state-icon" aria-hidden="true">
                {coverageState === 'error' ? <IconAlertTriangle size={16} /> : <IconCalendar size={16} />}
              </span>
              <div className="ops-home__state-copy">
                <strong>
                  {coverageState === 'error'
                    ? 'Consulta no disponible'
                    : coverageState === 'no_site'
                      ? 'Sin sede disponible'
                      : coverageState === 'unpublished'
                        ? (schedule?.activeDraft ? 'Borrador sin publicar' : 'Semana sin publicación')
                        : 'Sin requisitos configurados'}
                </strong>
                <p>
                  {coverageState === 'error'
                    ? (weekUnavailable ? 'No se pudo consultar la planificación.' : 'No se pudo consultar la cobertura de esta semana.')
                    : coverageState === 'no_site'
                      ? 'No tienes sedes habilitadas para consultar dotación.'
                      : coverageState === 'unpublished'
                        ? 'Publica el horario para calcular la cobertura.'
                        : 'Configura requisitos de dotación en planificación.'}
                </p>
                {(siteId || preview) && coverageState !== 'error' && (
                  <Link className="ops-home__text-link ops-home__coverage-link" to={planningLink}>
                    <span>{coverageState === 'no_requirements' ? 'Configurar dotación' : 'Ir a planificación'}</span>
                    <IconArrowRight size={13} aria-hidden="true" />
                  </Link>
                )}
              </div>
            </div>
          )}
        </section>

        <section className="ops-home__panel ops-home__positions-panel" aria-labelledby="home-positions-title" aria-live="polite">
          <div className="ops-home__panel-heading">
            <div>
              <h2 id="home-positions-title">Turnos por puesto</h2>
              <p>{preview ? 'Datos de ejemplo · distribución por puesto' : usingSnapshotNames ? 'Turnos publicados · incluye nombres registrados al publicar' : 'Turnos publicados · nombres actuales de puestos'}</p>
            </div>
            {(siteId || preview) && (
              <Link className="ops-home__text-link" to={planningLink}>Ver planificación <IconArrowRight size={14} /></Link>
            )}
          </div>
          {loadingWeek ? (
            <div className="ops-home__state-box is-loading" role="status">
              <span className="ops-home__state-skeleton" aria-hidden="true" />
              <p>Consultando turnos por puesto…</p>
            </div>
          ) : weekUnavailable ? (
            <div className="ops-home__state-box is-error" role="status">
              <span className="ops-home__state-icon" aria-hidden="true"><IconAlertTriangle size={16} /></span>
              <div className="ops-home__state-copy">
                <strong>Consulta no disponible</strong>
                <p>No se pudieron consultar los turnos publicados.</p>
              </div>
            </div>
          ) : !siteId && !preview ? (
            <div className="ops-home__state-box" role="status">
              <span className="ops-home__state-icon" aria-hidden="true"><IconBriefcase size={16} /></span>
              <div className="ops-home__state-copy">
                <strong>Sin sede disponible</strong>
                <p>No tienes sedes habilitadas para consultar turnos.</p>
              </div>
            </div>
          ) : !published ? (
            <div className="ops-home__state-box" role="status">
              <span className="ops-home__state-icon" aria-hidden="true"><IconCalendar size={16} /></span>
              <div className="ops-home__state-copy">
                <strong>{schedule?.activeDraft ? 'Borrador sin publicar' : 'Semana sin publicación'}</strong>
                <p>Publica el horario para ver la distribución por puesto.</p>
              </div>
            </div>
          ) : shifts.length === 0 ? (
            <div className="ops-home__state-box" role="status">
              <span className="ops-home__state-icon" aria-hidden="true"><IconBriefcase size={16} /></span>
              <div className="ops-home__state-copy">
                <strong>Sin turnos publicados</strong>
                <p>La publicación vigente no tiene turnos asignados esta semana.</p>
              </div>
            </div>
          ) : (
            <ShiftsByPositionChart
              shifts={chartShifts}
              chartKey={weekKey + ':' + (preview ? 'preview' : 'live') + ':' + shifts.length}
            />
          )}
        </section>
      </div>

      <div className="ops-home__bottom">
        <section className="ops-home__panel ops-home__activity" aria-labelledby="home-activity-title" aria-live="polite">
          <div className="ops-home__panel-heading">
            <div><h2 id="home-activity-title">Actividad de turnos</h2><p>Inicios de turnos publicados por día</p></div>
            <Link className="ops-home__text-link" to={planningLink}>Ver horario <IconArrowRight size={14} /></Link>
          </div>
          {published ? (
            <ShiftActivityChart days={days} todayDate={siteToday} chartKey={weekKey + ':' + (preview ? 'preview' : 'live')} />
          ) : <p className="ops-home__empty">{weekMessage}</p>}
        </section>

        <section
          key={'weekly:' + weekKey + ':' + (published ? 'pub' : 'unpub')}
          className="ops-home__panel ops-home__weekly"
          aria-labelledby="home-weekly-title"
          aria-live="polite"
        >
          <div className="ops-home__panel-heading">
            <div className="ops-home__weekly-heading">
              <span className="ops-home__weekly-icon"><IconCalendar size={20} /></span>
              <div><h2 id="home-weekly-title">Resumen semanal</h2><p>{weekRange}</p></div>
            </div>
            {(siteId || preview) && (
              <Link className="ops-home__weekly-link" to={planningLink}>Ver planificación <IconArrowRight size={14} /></Link>
            )}
          </div>
          {(() => {
            const totalShifts = published ? shifts.length : null;
            const activeDaysCount = published ? days.filter(day => day.count > 0).length : null;
            const assignedPeople = published ? new Set(shifts.map(shift => shift.employeeId)).size : null;
            const coverageValue = !missingRequirements && percentage !== null ? percentFormat.format(percentage) + '%' : null;

            return (
              <div className="ops-home__weekly-body">
                <div className="ops-home__weekly-hero-band">
                  <div className="ops-home__weekly-primary">
                    <span className="ops-home__weekly-kicker">Turnos publicados</span>
                    <div className="ops-home__weekly-figure" aria-label={totalShifts === null ? 'Sin datos' : `${totalShifts} ${totalShifts === 1 ? 'turno' : 'turnos'}`}>
                      {totalShifts === null ? (
                        <>
                          <strong className="is-empty">—</strong>
                          <span className="ops-home__weekly-unit">Sin datos</span>
                        </>
                      ) : (
                        <>
                          <strong>{totalShifts}</strong>
                          <span className="ops-home__weekly-unit">{totalShifts === 1 ? 'turno' : 'turnos'}</span>
                        </>
                      )}
                    </div>
                  </div>

                  <div className="ops-home__weekly-days">
                    <div className="ops-home__weekly-days-head">
                      <span><IconClock size={12} />Días con turnos</span>
                      <strong>{activeDaysCount !== null ? `${activeDaysCount} de 7` : 'Sin datos'}</strong>
                    </div>
                    <ol className="ops-home__weekly-strip" aria-label="Días de la semana con turnos publicados">
                      {days.map((day, index) => {
                        const isActive = published && day.count > 0;
                        const dayLabel = `${day.dayName} ${day.dayNumber}: ${published ? (day.count === 1 ? '1 turno' : `${day.count} turnos`) : 'sin publicación'}`;
                        return (
                          <li
                            key={day.date}
                            className={isActive ? 'ops-home__weekly-seg is-active' : 'ops-home__weekly-seg'}
                            style={{ '--seg-index': index } as CSSProperties}
                            title={dayLabel}
                            aria-label={dayLabel}
                          >
                            <span>{day.dayShort.slice(0, 2)}</span>
                          </li>
                        );
                      })}
                    </ol>
                  </div>
                </div>

                <dl className="ops-home__weekly-secondary">
                  <div className="ops-home__weekly-sec-item">
                    <dt><IconUsers size={13} />Personas asignadas</dt>
                    <dd className={assignedPeople === null ? 'is-empty' : undefined}>
                      {assignedPeople !== null ? assignedPeople : 'Sin datos'}
                    </dd>
                  </div>
                  <div className="ops-home__weekly-sec-item">
                    <dt><IconCheck size={13} />Cobertura</dt>
                    <dd className={coverageValue === null ? 'is-empty' : undefined}>
                      {coverageValue !== null ? coverageValue : 'Sin datos'}
                    </dd>
                  </div>
                </dl>
              </div>
            );
          })()}
          {!published && <p className="ops-home__weekly-status">{weekMessage}</p>}
        </section>
      </div>
    </div>
  );
}
