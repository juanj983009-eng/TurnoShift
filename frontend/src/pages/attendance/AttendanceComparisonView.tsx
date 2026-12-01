import { useState, useEffect, useCallback, useRef, useMemo } from 'react';
import type { EmployeeResponse } from '../../types/employee';
import type { PublishedShiftItemResponse } from '../../types/schedule';
import type { AccessibleSiteDto } from '../../types/organization';
import { attendanceApi } from '../../api/attendanceApi';
import { scheduleApi } from '../../api/scheduleApi';
import { organizationApi } from '../../api/organizationApi';
import { positionApi } from '../../api/positionApi';
import type { PositionResponse } from '../../types/position';
import { buildPositionToneMap, getPositionTone } from '../planning/positionColors';
import { ApiProblemError } from '../../types/api';
import {
  getCoveringMondays,
  groupComparisonByDay,
  isShiftOvernight,
  type AttendanceComparisonDataResult
} from '../../utils/attendanceComparisonUtils';
import {
  getLocalDateString,
  formatMonthReadable,
  addDays,
  formatTimeRange
} from '../../utils/dateUtils';
import {
  formatAttendanceTime,
  calculateAttendanceDuration,
  isAttendanceOvernight
} from '../../utils/attendanceUtils';
import {
  IconCalendar,
  IconClock,
  IconAlertTriangle,
  IconSearch,
  IconClose,
  IconInfo
} from '../../components/common/Icons';
import './AttendanceComparison.css';

interface Props {
  readonly timeZone: string;
  readonly employees: EmployeeResponse[];
}

type DayFilter = 'ALL' | 'WITH_ATTENDANCE' | 'WITHOUT_ATTENDANCE' | 'OPEN_ATTENDANCE';

// Iconos chevron SVG compactos para la navegación de días
function IconChevronLeft({ size = 16 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <polyline points="15 18 9 12 15 6" />
    </svg>
  );
}

function IconChevronRight({ size = 16 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <polyline points="9 18 15 12 9 6" />
    </svg>
  );
}

export function AttendanceComparisonView({ timeZone, employees }: Props) {
  const today = getLocalDateString(new Date(), timeZone);
  const [selectedDate, setSelectedDate] = useState(today);
  const currentYearMonth = selectedDate.slice(0, 7);
  const [calendarYear, calendarMonth] = currentYearMonth.split('-').map(Number);
  const firstDayOfMonth = currentYearMonth + '-01';
  const firstDayUtc = new Date(Date.UTC(calendarYear, calendarMonth - 1, 1));
  const daysInMonth = new Date(Date.UTC(calendarYear, calendarMonth, 0)).getUTCDate();
  const lastDayOfMonth = addDays(firstDayOfMonth, daysInMonth - 1);
  const monthLabel = formatMonthReadable(currentYearMonth);
  const [filterEmployeeId, setFilterEmployeeId] = useState<string>('');
  const [employeeDropdownSearch, setEmployeeDropdownSearch] = useState<string>('');

  // ── Sedes accesibles y selección explícita para turnos planificados ────────
  const [accessibleSites, setAccessibleSites] = useState<AccessibleSiteDto[]>([]);
  const [selectedSiteId, setSelectedSiteId] = useState<string>('');
  const [isLoadingSites, setIsLoadingSites] = useState<boolean>(true);
  const [sitesError, setSitesError] = useState<string | null>(null);

  const [isLoading, setIsLoading] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);
  const [comparisonResult, setComparisonResult] = useState<AttendanceComparisonDataResult | null>(null);
  const [positions, setPositions] = useState<PositionResponse[]>([]);
  const [isHelpOpen, setIsHelpOpen] = useState<boolean>(false);

  // ── Filtros locales para el día seleccionado ──────────────────────────────
  const [dayFilter, setDayFilter] = useState<DayFilter>('ALL');
  const [localSearchQuery, setLocalSearchQuery] = useState<string>('');

  // ── Paginación dentro del día (25 colaboradores por página en escritorio) ──
  const PAGE_SIZE = 25;
  const [currentPage, setCurrentPage] = useState<number>(1);

  // ── Plegado / Desplegado de turnos y marcaciones múltiples ─────────────────
  const [expandedPlanned, setExpandedPlanned] = useState<Record<string, boolean>>({});
  const [expandedAttendance, setExpandedAttendance] = useState<Record<string, boolean>>({});

  const requestIdRef = useRef<number>(0);

  // Cargar catálogo de puestos para colores consistentes
  useEffect(() => {
    let cancelled = false;
    positionApi
      .getPositions()
      .then((list) => {
        if (!cancelled) setPositions(list);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  const positionTonesMap = useMemo(() => buildPositionToneMap(positions), [positions]);

  // Cargar sedes accesibles al montar el componente
  useEffect(() => {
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
            : 'No se pudieron consultar las sedes accesibles para la comparativa.'
        );
      });

    return () => {
      isCancelled = true;
    };
  }, []);

  // Ejecuta la consulta combinada reutilizando las APIs existentes con descarte de respuestas tardías
  const executeQuery = useCallback(
    async (from: string, to: string, empId: string, siteId: string) => {
      const reqId = ++requestIdRef.current;
      setIsLoading(true);
      setError(null);

      try {
        // 1. Obtener los lunes de planificación que cubren el rango
        const coveringMondays = getCoveringMondays(from, to, timeZone);

        // 2. Ejecutar consultas en paralelo: registros de asistencia (organizacionales) y semanas de horario publicado (para la sede indicada)
        const [attendanceRecords, ...weeklyStates] = await Promise.all([
          attendanceApi.getOrganizationAttendanceRecords({
            employeeId: empId || undefined,
            from,
            to
          }),
          ...coveringMondays.map((ws) => scheduleApi.getWeeklySchedule(ws, siteId))
        ]);

        if (reqId !== requestIdRef.current) {
          return;
        }

        // 3. Consolidar todos los turnos publicados y las semanas con publicación oficial vigente
        const allPublishedShifts: PublishedShiftItemResponse[] = [];
        const publishedWeekStarts = new Set<string>();

        weeklyStates.forEach((wState, index) => {
          const monday = coveringMondays[index];
          if (wState) {
            if (wState.currentPublication) {
              publishedWeekStarts.add(monday);
            }
            if (Array.isArray(wState.publishedShifts)) {
              allPublishedShifts.push(...wState.publishedShifts);
            }
          }
        });

        // 4. Agrupar de forma neutral por día y colaborador sin forzar coincidencias heurísticas
        const result = groupComparisonByDay({
          publishedShifts: allPublishedShifts,
          attendanceRecords,
          fromDate: from,
          toDate: to,
          timeZone,
          selectedEmployeeId: empId || undefined,
          employees,
          publishedWeekStarts
        });

        if (reqId !== requestIdRef.current) {
          return;
        }
        setComparisonResult(result);
      } catch (err: unknown) {
        if (reqId !== requestIdRef.current) {
          return;
        }
        setComparisonResult(null);
        if (err instanceof ApiProblemError) {
          if (err.code === 'SECONDARY_SITE_PLANNING_LOCKED') {
            setError('La planificación en esta sede secundaria está bloqueada para tu organización.');
          } else {
            setError(err.detail || `Error (${err.code}): No se pudo cargar la información comparativa.`);
          }
        } else {
          setError('Ocurrió un error de red al consultar los turnos y registros de asistencia.');
        }
      } finally {
        if (reqId === requestIdRef.current) {
          setIsLoading(false);
        }
      }
    },
    [timeZone, employees]
  );

  useEffect(() => {
    if (!selectedSiteId) return;
    void executeQuery(firstDayOfMonth, lastDayOfMonth, filterEmployeeId, selectedSiteId);
    return () => { requestIdRef.current += 1; };
  }, [firstDayOfMonth, lastDayOfMonth, filterEmployeeId, selectedSiteId, executeQuery]);

  const clearResultsForNewQuery = () => {
    requestIdRef.current += 1;
    setIsLoading(true);
    setComparisonResult(null);
    setError(null);
  };

  const handleSelectDate = (newDate: string) => {
    if (newDate === selectedDate) return;
    if (newDate.slice(0, 7) !== currentYearMonth && selectedSiteId) {
      clearResultsForNewQuery();
    }
    setSelectedDate(newDate);
    setCurrentPage(1);
    setDayFilter('ALL');
    setLocalSearchQuery('');
    setExpandedPlanned({});
    setExpandedAttendance({});
  };

  const moveMonth = (offset: number) => {
    const firstOfTarget = new Date(Date.UTC(calendarYear, calendarMonth - 1 + offset, 1))
      .toISOString().slice(0, 10);
    handleSelectDate(today.startsWith(firstOfTarget.slice(0, 7)) ? today : firstOfTarget);
  };
  const handleFilterChange = (newFilter: DayFilter) => {
    setDayFilter(newFilter);
    setCurrentPage(1);
  };

  const handleSearchChange = (query: string) => {
    setLocalSearchQuery(query);
    setCurrentPage(1);
  };

  const handleSiteChange = (newSiteId: string) => {
    if (newSiteId === selectedSiteId) return;
    clearResultsForNewQuery();
    setSelectedSiteId(newSiteId);
    setCurrentPage(1);
  };

  const handleEmployeeChange = (newEmployeeId: string) => {
    if (newEmployeeId === filterEmployeeId) return;
    if (selectedSiteId) clearResultsForNewQuery();
    setFilterEmployeeId(newEmployeeId);
    setCurrentPage(1);
  };
  // Filtrado de opciones en el dropdown de colaboradores de la barra de filtros
  const filteredEmployeesForDropdown = useMemo(() => {
    if (!employeeDropdownSearch.trim()) return employees;
    const q = employeeDropdownSearch.trim().toLowerCase();
    return employees.filter(
      (emp) =>
        emp.displayName.toLowerCase().includes(q) ||
        (emp.code && emp.code.toLowerCase().includes(q))
    );
  }, [employees, employeeDropdownSearch]);

  // Mapa de actividad por fecha (YYYY-MM-DD): turnos planificados y jornadas registradas
  const dayActivityMap = useMemo(() => {
    const map = new Map<
      string,
      { plannedShifts: number; attendanceRecords: number; openCount: number }
    >();
    if (!comparisonResult) return map;
    for (const day of comparisonResult.days) {
      let shifts = 0;
      let records = 0;
      let open = 0;
      for (const item of day.items) {
        shifts += item.plannedShifts.length;
        records += item.attendanceRecords.length;
        for (const rec of item.attendanceRecords) {
          if (rec.status === 'ABIERTA') open++;
        }
      }
      map.set(day.date, {
        plannedShifts: shifts,
        attendanceRecords: records,
        openCount: open
      });
    }
    return map;
  }, [comparisonResult]);

  // Cálculo de celdas para el mes visible en el calendario compacto
  const calendarCells = (() => {
    const startOffset = (firstDayUtc.getUTCDay() + 6) % 7;

    const paddingCells = Array.from({ length: startOffset }, (_, idx) => ({
      key: `pad-${idx}`,
      isPadding: true,
      dayNum: 0,
      dateStr: ''
    }));

    const monthCells = Array.from({ length: daysInMonth }, (_, idx) => {
      const dayNum = idx + 1;
      const dateStr = `${calendarYear}-${String(calendarMonth).padStart(2, '0')}-${String(dayNum).padStart(2, '0')}`;
      return {
        key: dateStr,
        isPadding: false,
        dayNum,
        dateStr
      };
    });

    return [...paddingCells, ...monthCells];
  })();

  // Datos del día seleccionado actualmente
  const currentDayGroup = useMemo(() => {
    if (!comparisonResult || !selectedDate) return null;
    return comparisonResult.days.find((d) => d.date === selectedDate) || null;
  }, [comparisonResult, selectedDate]);

  // Conteos específicos del día actual
  const dayStats = useMemo(() => {
    if (!currentDayGroup) return { totalShifts: 0, totalRecords: 0, openCount: 0 };
    return {
      totalShifts: currentDayGroup.items.reduce((acc, i) => acc + i.plannedShifts.length, 0),
      totalRecords: currentDayGroup.items.reduce((acc, i) => acc + i.attendanceRecords.length, 0),
      openCount: currentDayGroup.items.reduce(
        (acc, i) => acc + i.attendanceRecords.filter((r) => r.status === 'ABIERTA').length,
        0
      )
    };
  }, [currentDayGroup]);

  // Conteos para los botones de filtros locales del día
  const allDayItems = currentDayGroup ? currentDayGroup.items : [];
  const withAttendanceCount = useMemo(
    () => allDayItems.filter((i) => i.attendanceRecords.length > 0).length,
    [allDayItems]
  );
  const withoutAttendanceCount = useMemo(
    () => allDayItems.filter((i) => i.attendanceRecords.length === 0).length,
    [allDayItems]
  );
  const openAttendanceCount = useMemo(
    () => allDayItems.filter((i) => i.attendanceRecords.some((r) => r.status === 'ABIERTA')).length,
    [allDayItems]
  );

  // Filtrado local según la pestaña activa y la búsqueda en el día
  const filteredDayItems = useMemo(() => {
    let list = allDayItems;
    if (dayFilter === 'WITH_ATTENDANCE') {
      list = list.filter((i) => i.attendanceRecords.length > 0);
    } else if (dayFilter === 'WITHOUT_ATTENDANCE') {
      list = list.filter((i) => i.attendanceRecords.length === 0);
    } else if (dayFilter === 'OPEN_ATTENDANCE') {
      list = list.filter((i) => i.attendanceRecords.some((r) => r.status === 'ABIERTA'));
    }

    if (localSearchQuery.trim()) {
      const q = localSearchQuery.trim().toLowerCase();
      list = list.filter(
        (i) =>
          i.employeeName.toLowerCase().includes(q) ||
          (i.employeeCode && i.employeeCode.toLowerCase().includes(q))
      );
    }
    return list;
  }, [allDayItems, dayFilter, localSearchQuery]);

  // Paginación (25 colaboradores por página dentro del día)
  const totalPages = Math.max(1, Math.ceil(filteredDayItems.length / PAGE_SIZE));
  const effectiveCurrentPage = Math.min(currentPage, totalPages);
  const paginatedItems = useMemo(() => {
    const start = (effectiveCurrentPage - 1) * PAGE_SIZE;
    return filteredDayItems.slice(start, start + PAGE_SIZE);
  }, [filteredDayItems, effectiveCurrentPage, PAGE_SIZE]);

  return (
    <div className="attendance-comparison">
      {/* ── Barra de Filtros ── */}
      <section className="comparison-toolbar" aria-label="Filtros de comparación">
        <div className="comparison-toolbar__row">
          <div className="comparison-toolbar__field comparison-toolbar__field--emp">
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <label className="comparison-toolbar__label" htmlFor="comp-filter-emp">
                Colaborador
              </label>
              {employees.length > 8 && employeeDropdownSearch && (
                <span style={{ fontSize: '11px', color: '#64748b' }}>
                  {filteredEmployeesForDropdown.length} de {employees.length}
                </span>
              )}
            </div>

            <div className="comparison-emp-select-wrap">
              {employees.length > 8 && (
                <div className="comparison-emp-filter-input-wrap">
                  <IconSearch size={13} className="comparison-emp-search-icon" />
                  <input
                    type="text"
                    className="comparison-emp-quick-search"
                    placeholder="Buscar en lista..."
                    value={employeeDropdownSearch}
                    onChange={(e) => setEmployeeDropdownSearch(e.target.value)}
                    aria-label="Filtrar opciones de colaborador"
                  />
                  {employeeDropdownSearch && (
                    <button
                      type="button"
                      className="comparison-search-clear-btn"
                      onClick={() => setEmployeeDropdownSearch('')}
                      aria-label="Borrar filtro de colaborador"
                    >
                      <IconClose size={12} />
                    </button>
                  )}
                </div>
              )}
              <select
                id="comp-filter-emp"
                className="comparison-toolbar__select"
                value={filterEmployeeId}
                onChange={(e) => handleEmployeeChange(e.target.value)}
              >
                <option value="">Todos los colaboradores</option>
                {filteredEmployeesForDropdown.map((emp) => (
                  <option key={emp.id} value={emp.id}>
                    {emp.displayName} ({emp.code})
                  </option>
                ))}
              </select>
            </div>
          </div>

          <div className="comparison-toolbar__field">
            <label className="comparison-toolbar__label" htmlFor="comp-filter-site">
              Sede de turnos
            </label>
            {isLoadingSites ? (
              <div
                style={{
                  height: 38,
                  display: 'inline-flex',
                  alignItems: 'center',
                  padding: '0 12px',
                  background: '#f8fafc',
                  borderRadius: '6px',
                  border: '1px solid #cbd5e1',
                  fontSize: '12px',
                  color: '#64748b'
                }}
              >
                Cargando sedes...
              </div>
            ) : sitesError ? (
              <div
                style={{
                  height: 38,
                  display: 'inline-flex',
                  alignItems: 'center',
                  padding: '0 12px',
                  background: '#fef2f2',
                  borderRadius: '6px',
                  border: '1px solid #fca5a5',
                  fontSize: '12px',
                  color: '#dc2626'
                }}
              >
                Error al cargar sedes
              </div>
            ) : accessibleSites.length > 1 ? (
              <select
                id="comp-filter-site"
                className="comparison-toolbar__select"
                value={selectedSiteId}
                onChange={(e) => handleSiteChange(e.target.value)}
              >
                {accessibleSites.map((site) => (
                  <option key={site.id} value={site.id}>
                    {site.name} {site.isPrimary ? '(Principal)' : ''}
                  </option>
                ))}
              </select>
            ) : accessibleSites.length === 1 ? (
              <div className="comparison-site-context" title="Sede de solo lectura para consultar turnos publicados">
                <IconCalendar size={14} aria-hidden="true" />
                <span>{accessibleSites[0].name}</span>
                {accessibleSites[0].isPrimary && <span className="comparison-site-badge">Principal</span>}
              </div>
            ) : (
              <div
                style={{
                  height: 38,
                  display: 'inline-flex',
                  alignItems: 'center',
                  padding: '0 12px',
                  background: '#fef2f2',
                  borderRadius: '6px',
                  border: '1px solid #fca5a5',
                  fontSize: '12px',
                  color: '#dc2626'
                }}
              >
                Sin sedes autorizadas
              </div>
            )}
          </div>
        </div>
      </section>

      {/* ── Agenda: Calendario Compacto a la izquierda y Tabla única a la derecha ── */}
      <div className="comparison-agenda-layout">
        {/* ── 1. Calendario Compacto (Lateral en escritorio, superior en móvil) ── */}
        <aside className="comparison-cal-sidebar" aria-label="Calendario de navegación del período">
          <div className="comparison-cal-header">
            <div className="comparison-cal-nav-group">
              <button
                type="button"
                className="comparison-cal-nav-btn"
                onClick={() => moveMonth(-1)}
                aria-label="Mes anterior"
                title="Mes anterior"
              >
                <IconChevronLeft size={14} />
              </button>
              <span className="comparison-cal-header__title" aria-live="polite">
                {monthLabel}
              </span>
              <button
                type="button"
                className="comparison-cal-nav-btn"
                onClick={() => moveMonth(1)}
                aria-label="Mes siguiente"
                title="Mes siguiente"
              >
                <IconChevronRight size={14} />
              </button>
            </div>
            <button
              type="button"
              className={`comparison-cal-today-btn ${selectedDate === today ? 'comparison-cal-today-btn--active' : ''}`}
              onClick={() => handleSelectDate(today)}
            >
              Ir a hoy
            </button>
          </div>

          {comparisonResult && (
            <dl className="comparison-cal-totals" aria-label="Totales del mes">
              <div>
                <dt>Turnos de la sede</dt>
                <dd>{comparisonResult.summary.totalPlannedShifts}</dd>
              </div>
              <div>
                <dt>Jornadas de la organización</dt>
                <dd>{comparisonResult.summary.totalAttendanceRecords}</dd>
              </div>
            </dl>
          )}

          <div className="comparison-cal-weekdays" aria-hidden="true">
            <span>Lu</span>
            <span>Ma</span>
            <span>Mi</span>
            <span>Ju</span>
            <span>Vi</span>
            <span>Sá</span>
            <span>Do</span>
          </div>

          <div
            className="comparison-cal-grid"
            role="group"
            aria-label={monthLabel}
          >
            {calendarCells.map((cell) => {
              if (cell.isPadding) {
                return (
                  <div
                    key={cell.key}
                    className="comparison-cal-cell comparison-cal-cell--pad"
                    aria-hidden="true"
                  />
                );
              }

              const dateStr = cell.dateStr;
              const isSelected = dateStr === selectedDate;
              const isToday = dateStr === today;
              const stats = dayActivityMap.get(dateStr);
              const hasShifts = !!(stats && stats.plannedShifts > 0);
              const hasRecords = !!(stats && stats.attendanceRecords > 0);
              const hasActivity = hasShifts || hasRecords;

              const dateLabel = `${cell.dayNum} de ${monthLabel.toLowerCase()}`;
              const tooltipText = !comparisonResult ? dateLabel : hasActivity
                ? `${dateLabel}: ${stats?.plannedShifts || 0} turnos planificados, ${stats?.attendanceRecords || 0} marcaciones`
                : `${dateLabel}: sin actividad`;

              return (
                <button
                  key={cell.key}
                  type="button"
                  className={`comparison-cal-cell comparison-cal-cell--day ${
                    isSelected ? 'comparison-cal-cell--selected' : ''
                  } ${isToday ? 'comparison-cal-cell--today' : ''} ${
                    hasActivity ? 'comparison-cal-cell--has-activity' : 'comparison-cal-cell--empty'
                  }`}
                  onClick={() => handleSelectDate(dateStr)}
                  aria-pressed={isSelected}
                  aria-current={isToday ? 'date' : undefined}
                  aria-label={tooltipText}
                  title={tooltipText}
                >
                  <span className="comparison-cal-cell__num">{cell.dayNum}</span>
                  {hasActivity && (
                    <div className="comparison-cal-cell__indicators" aria-hidden="true">
                      {hasShifts && (
                        <span
                          className="comparison-cal-badge comparison-cal-badge--planned"
                          title={`${stats?.plannedShifts} turnos planificados`}
                        >
                          {stats?.plannedShifts}
                        </span>
                      )}
                      {hasRecords && (
                        <span
                          className="comparison-cal-badge comparison-cal-badge--recorded"
                          title={`${stats?.attendanceRecords} marcaciones`}
                        >
                          {stats?.attendanceRecords}
                        </span>
                      )}
                    </div>
                  )}
                </button>
              );
            })}
          </div>

          <div className="comparison-cal-footer">
            <div className="comparison-cal-legend" aria-hidden="true">
              <span className="comparison-cal-legend__item">
                <span className="comparison-cal-legend__badge comparison-cal-legend__badge--planned" /> Turnos
              </span>
              <span className="comparison-cal-legend__item">
                <span className="comparison-cal-legend__badge comparison-cal-legend__badge--recorded" /> Marcaciones
              </span>
            </div>
          </div>
        </aside>

        {/* ── 2. Tabla Única para el Día Seleccionado (Mayor parte del ancho) ── */}
        {currentDayGroup ? (
          <section
            className="comparison-agenda-main comparison-day-card"
            aria-labelledby={`day-title-${currentDayGroup.date}`}
          >
            {/* ── Encabezado único del día: Fecha, Estado de publicación, Conteos y Ayuda ── */}
            <header className="comparison-day-card__header">
              <div className="comparison-day-card__title-group">
                <h2 id={`day-title-${currentDayGroup.date}`} className="comparison-day-card__title">
                  <IconCalendar size={15} />
                  <span>
                    {currentDayGroup.dayLabel.charAt(0).toUpperCase() + currentDayGroup.dayLabel.slice(1)}
                  </span>
                </h2>
                <span
                  className={`comparison-day-card__badge ${
                    !currentDayGroup.isWeekPublished ? 'comparison-day-card__badge--unpublished' : ''
                  }`}
                >
                  {currentDayGroup.isWeekPublished ? 'Semana publicada' : 'Horario no publicado'}
                </span>
              </div>

              <div className="comparison-day-card__header-right">
                {allDayItems.length > 0 && (
                  <div className="comparison-day-card__stats" aria-label="Conteos del día seleccionado">
                    <span className="comparison-day-stat">
                      Turnos día: <strong>{dayStats.totalShifts}</strong>
                    </span>
                    <span className="comparison-day-stat">
                      Jornadas día: <strong>{dayStats.totalRecords}</strong>
                    </span>
                    {dayStats.openCount > 0 && (
                      <span className="comparison-day-stat comparison-day-stat--open">
                        En curso: <strong>{dayStats.openCount}</strong>
                      </span>
                    )}
                  </div>
                )}
                <button
                  type="button"
                  className="comparison-help-btn"
                  aria-expanded={isHelpOpen}
                  aria-controls="comparison-help-drawer"
                  onClick={() => setIsHelpOpen((prev) => !prev)}
                >
                  <IconInfo size={14} aria-hidden="true" />
                  <span>Cómo leer</span>
                </button>
              </div>
            </header>

            {isHelpOpen && (
              <div id="comparison-help-drawer" className="comparison-help-drawer" role="note">
                <IconInfo size={15} className="comparison-help-drawer__icon" aria-hidden="true" />
                <p>
                  Los turnos publicados corresponden a la sede seleccionada. Las marcaciones se registran a nivel
                  de organización y se muestran por separado. Esta vista no vincula marcaciones con turnos ni
                  calcula tardanzas o ausencias.
                </p>
              </div>
            )}

            {/* En un día vacío, muestra un mensaje breve en lugar de los encabezados de una tabla vacía */}
            {allDayItems.length === 0 ? (
              <div className="comparison-empty-day" role="status">
                <IconCalendar size={22} className="comparison-empty-day__icon" />
                <div>
                  <h3>Sin actividad en este día</h3>
                  <p>No hay turnos planificados en la sede ni marcaciones registradas para esta fecha.</p>
                </div>
              </div>
          ) : (
            <>
              {/* ── Barra de Filtros Locales del Día y Búsqueda Rápida ── */}
              <div className="comparison-day-actions">
                <div className="comparison-day-filters" role="tablist" aria-label="Filtros por estado de marcación">
                  <button
                    type="button"
                    role="tab"
                    aria-selected={dayFilter === 'ALL'}
                    className={`comparison-day-filter-btn ${
                      dayFilter === 'ALL' ? 'comparison-day-filter-btn--active' : ''
                    }`}
                    onClick={() => handleFilterChange('ALL')}
                  >
                    Todas <strong>({allDayItems.length})</strong>
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={dayFilter === 'WITH_ATTENDANCE'}
                    className={`comparison-day-filter-btn ${
                      dayFilter === 'WITH_ATTENDANCE' ? 'comparison-day-filter-btn--active' : ''
                    }`}
                    onClick={() => handleFilterChange('WITH_ATTENDANCE')}
                  >
                    Con marcación <strong>({withAttendanceCount})</strong>
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={dayFilter === 'WITHOUT_ATTENDANCE'}
                    className={`comparison-day-filter-btn ${
                      dayFilter === 'WITHOUT_ATTENDANCE' ? 'comparison-day-filter-btn--active' : ''
                    }`}
                    onClick={() => handleFilterChange('WITHOUT_ATTENDANCE')}
                  >
                    Sin marcación <strong>({withoutAttendanceCount})</strong>
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={dayFilter === 'OPEN_ATTENDANCE'}
                    className={`comparison-day-filter-btn ${
                      dayFilter === 'OPEN_ATTENDANCE' ? 'comparison-day-filter-btn--active' : ''
                    }`}
                    onClick={() => handleFilterChange('OPEN_ATTENDANCE')}
                  >
                    En curso <strong>({openAttendanceCount})</strong>
                  </button>
                </div>

                {allDayItems.length > 5 && (
                  <div className="comparison-day-search" role="search">
                    <IconSearch size={14} className="comparison-day-search__icon" />
                    <input
                      type="text"
                      className="comparison-day-search__input"
                      placeholder="Buscar colaborador..."
                      value={localSearchQuery}
                      onChange={(e) => handleSearchChange(e.target.value)}
                      aria-label="Buscar colaborador en este día"
                    />
                    {localSearchQuery && (
                      <button
                        type="button"
                        className="comparison-search-clear-btn"
                        onClick={() => handleSearchChange('')}
                        aria-label="Limpiar búsqueda en el día"
                      >
                        <IconClose size={12} />
                      </button>
                    )}
                  </div>
                )}
              </div>

              {/* Si la búsqueda o filtro no arroja resultados */}
              {filteredDayItems.length === 0 ? (
                <div className="comparison-empty-day" role="status">
                  <IconSearch size={22} className="comparison-empty-day__icon" />
                  <div>
                    <h3>Sin coincidencias para los filtros aplicados</h3>
                    <p>Ningún colaborador cumple con los criterios de búsqueda o filtro en este día.</p>
                  </div>
                </div>
              ) : (
                <div className="comparison-table-scroll">
                  <div className="comparison-table">
                    {/* ── Cabecera fija de 3 columnas (Desktop) ── */}
                    <div className="comparison-table__head" aria-hidden="true">
                      <div className="comparison-th comparison-th--collab">Colaborador</div>
                      <div className="comparison-th comparison-th--planned">Turnos planificados</div>
                      <div className="comparison-th comparison-th--recorded">Marcaciones</div>
                    </div>

                    <div className="comparison-table__body">
                      {paginatedItems.map((item) => {
                        const isExpandedP = !!expandedPlanned[item.employeeId];
                        const shiftsToShow = isExpandedP
                          ? item.plannedShifts
                          : item.plannedShifts.slice(0, 1);

                        const isExpandedA = !!expandedAttendance[item.employeeId];
                        const recordsToShow = isExpandedA
                          ? item.attendanceRecords
                          : item.attendanceRecords.slice(0, 1);

                        const hasMultiplePlanned = item.plannedShifts.length > 1;
                        const hasMultipleAttendance = item.attendanceRecords.length > 1;
                        const hasOpenAttendance = item.attendanceRecords.some((r) => r.status === 'ABIERTA');
                        const firstRecordIsOpen = item.attendanceRecords[0]?.status === 'ABIERTA';

                        return (
                          <article key={item.employeeId} className="comparison-row">
                            {/* ── Columna 1: Colaborador ── */}
                            <div className="comparison-cell comparison-cell--collab">
                              <span className="comparison-collab__name">{item.employeeName}</span>
                              {item.employeeCode && (
                                <span className="comparison-collab__code">{item.employeeCode}</span>
                              )}
                            </div>

                            {/* ── Columna 2: Turnos planificados ── */}
                            <div className="comparison-cell comparison-cell--planned">
                              <span className="comparison-mobile-header" aria-hidden="true">
                                Turnos planificados
                              </span>

                              {item.plannedShifts.length === 0 ? (
                                <span className="comparison-empty-text">
                                  {item.plannedStatusText}
                                </span>
                              ) : (
                                <div className="comparison-items-stack">
                                  {shiftsToShow.map((shift) => {
                                    const overnight = isShiftOvernight(shift.startsAt, shift.endsAt, timeZone);
                                    const posName = shift.positionNameSnapshot || 'Puesto asignado';
                                    const posTone = getPositionTone(shift.positionId, posName, positionTonesMap);
                                    const compactRange = formatTimeRange(shift.startsAt, shift.endsAt, timeZone).replace(' – ', '–');

                                    return (
                                      <div
                                        key={shift.assignmentId}
                                        className="comparison-shift-pill"
                                        style={{
                                          backgroundColor: posTone.stripBackground,
                                          borderColor: posTone.stripBorder,
                                          borderLeftColor: posTone.dotColor
                                        }}
                                      >
                                        <div className="comparison-shift-pill__line">
                                          <span className="comparison-shift-pill__time">
                                            <IconClock size={12} aria-hidden="true" />
                                            <span>
                                              {compactRange}
                                              {overnight && ' · +1 día'}
                                            </span>
                                          </span>
                                        </div>
                                        <div className="comparison-shift-pill__position">
                                          <span
                                            className="comparison-shift-pill__dot"
                                            style={{ backgroundColor: posTone.dotColor }}
                                            aria-hidden="true"
                                          />
                                          <span>{posName}</span>
                                        </div>
                                      </div>
                                    );
                                  })}

                                  {hasMultiplePlanned && (
                                    <button
                                      type="button"
                                      className="comparison-fold-btn comparison-fold-btn--planned"
                                      onClick={() =>
                                        setExpandedPlanned((prev) => ({
                                          ...prev,
                                          [item.employeeId]: !prev[item.employeeId]
                                        }))
                                      }
                                    >
                                      {isExpandedP
                                        ? 'Ver menos'
                                        : `Ver ${item.plannedShifts.length - 1} más`}
                                    </button>
                                  )}
                                </div>
                              )}
                            </div>

                            {/* ── Columna 3: Marcaciones ── */}
                            <div className="comparison-cell comparison-cell--recorded">
                              <span className="comparison-mobile-header" aria-hidden="true">
                                Marcaciones
                              </span>

                              {item.attendanceRecords.length === 0 ? (
                                <span className="comparison-empty-text">Sin marcación registrada</span>
                              ) : (
                                <div className="comparison-items-stack">
                                  {recordsToShow.map((rec) => {
                                    const overnight = isAttendanceOvernight(rec.clockInAt, rec.clockOutAt, timeZone);
                                    const inTime = formatAttendanceTime(rec.clockInAt, timeZone);
                                    const outTime = rec.clockOutAt
                                      ? formatAttendanceTime(rec.clockOutAt, timeZone)
                                      : 'En curso';
                                    const duration = calculateAttendanceDuration(rec.clockInAt, rec.clockOutAt);

                                    return (
                                      <div
                                        key={rec.id}
                                        className={`comparison-att-pill ${
                                          rec.status === 'ABIERTA' ? 'comparison-att-pill--open' : ''
                                        }`}
                                      >
                                        <div className="comparison-att-pill__line">
                                          <span className="comparison-att-pill__time">
                                            <IconClock size={12} aria-hidden="true" />
                                            <span>
                                              {inTime}–{outTime}
                                              {overnight && ' · +1 día'}
                                            </span>
                                          </span>
                                          <span
                                            className={`comparison-att-pill__status ${
                                              rec.status === 'ABIERTA'
                                                ? 'comparison-att-pill__status--open'
                                                : 'comparison-att-pill__status--closed'
                                            }`}
                                          >
                                            {rec.status === 'ABIERTA' ? 'En curso' : 'Cerrada'}
                                          </span>
                                        </div>
                                        <div className="comparison-att-pill__meta">
                                          Duración: <strong>{duration}</strong>
                                        </div>
                                      </div>
                                    );
                                  })}

                                  {hasMultipleAttendance && (
                                    <div className="comparison-fold-row">
                                      <button
                                        type="button"
                                        className="comparison-fold-btn comparison-fold-btn--recorded"
                                        onClick={() =>
                                          setExpandedAttendance((prev) => ({
                                            ...prev,
                                            [item.employeeId]: !prev[item.employeeId]
                                          }))
                                        }
                                      >
                                        {isExpandedA
                                          ? 'Ver menos'
                                          : `Ver ${item.attendanceRecords.length - 1} más`}
                                      </button>
                                      {!isExpandedA && hasOpenAttendance && !firstRecordIsOpen && (
                                        <span
                                          className="comparison-att-pill__status comparison-att-pill__status--open"
                                          title="El colaborador tiene una jornada en curso abierta más tarde en el día"
                                        >
                                          Jornada en curso
                                        </span>
                                      )}
                                    </div>
                                  )}
                                </div>
                              )}
                            </div>
                          </article>
                        );
                      })}
                    </div>
                  </div>
                </div>
              )}

              {/* ── Barra de Paginación (25 colaboradores por página) ── */}
              {totalPages > 1 && (
                <footer className="comparison-pagination" aria-label="Paginación de resultados del día">
                  <div className="comparison-pagination__info">
                    Mostrando{' '}
                    <strong>
                      {(effectiveCurrentPage - 1) * PAGE_SIZE + 1}–
                      {Math.min(effectiveCurrentPage * PAGE_SIZE, filteredDayItems.length)}
                    </strong>{' '}
                    de <strong>{filteredDayItems.length}</strong> colaboradores
                  </div>

                  <div className="comparison-pagination__controls">
                    <button
                      type="button"
                      className="comparison-pagination__btn"
                      disabled={effectiveCurrentPage <= 1}
                      onClick={() => setCurrentPage((p) => Math.max(1, p - 1))}
                      aria-label="Página anterior"
                    >
                      Anterior
                    </button>
                    <span className="comparison-pagination__current">
                      Página {effectiveCurrentPage} de {totalPages}
                    </span>
                    <button
                      type="button"
                      className="comparison-pagination__btn"
                      disabled={effectiveCurrentPage >= totalPages}
                      onClick={() => setCurrentPage((p) => Math.min(totalPages, p + 1))}
                      aria-label="Página siguiente"
                    >
                      Siguiente
                    </button>
                  </div>
                </footer>
              )}
            </>
          )}
        </section>
        ) : (
          <section className="comparison-agenda-main comparison-day-card" aria-label="Turnos y marcaciones del día">
            {error ? (
              <div className="comparison-loading" role="alert">
                <IconAlertTriangle size={16} /> {error}
                <button
                  type="button"
                  className="comparison-retry"
                  onClick={() => void executeQuery(firstDayOfMonth, lastDayOfMonth, filterEmployeeId, selectedSiteId)}
                >
                  Reintentar
                </button>
              </div>
            ) : (
              <p className="comparison-loading" role="status">
                {isLoading || isLoadingSites
                  ? 'Consultando turnos y marcaciones…'
                  : sitesError || 'No hay sedes autorizadas para consultar turnos.'}
              </p>
            )}
          </section>
        )}
      </div>
    </div>
  );
}
