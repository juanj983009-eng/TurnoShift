import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, useCallback, useRef, type CSSProperties } from 'react';
import type { EmployeeResponse } from '../../types/employee';
import type { AttendanceHoursReport, AttendanceHoursEmployeeSummary } from '../../types/attendance';
import { attendanceApi } from '../../api/attendanceApi';
import { ApiProblemError } from '../../types/api';
import { getLocalDateString, getMonday, addDays } from '../../utils/dateUtils';
import {
  formatAttendanceDate,
  formatAttendanceTime,
  isAttendanceOvernight
} from '../../utils/attendanceUtils';
import {
  IconCalendar,
  IconAlertTriangle,
  IconDownload,
  IconHistory,
  IconInfo,
  IconSearch,
  IconClock,
  IconCheck,
  IconUsers,
  IconArrowRight,
  IconClose
} from '../../components/common/Icons';
import './AttendanceHoursReport.css';

interface Props {
  readonly timeZone: string;
  readonly employees: EmployeeResponse[];
}

interface ReportFilters {
  startDate: string;
  endDate: string;
  employeeId: string;
}

const PAGE_SIZE = 25;
const dateLabel = new Intl.DateTimeFormat('es-PE', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
const searchKey = (value: string) => value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();

export function AttendanceHoursReportView({ timeZone, employees }: Props) {
  const today = getLocalDateString(new Date(), timeZone);
  const monday = getMonday(today, timeZone);
  const sunday = addDays(monday, 6);
  const [year, month] = today.split('-').map(Number);

  const [filters, setFilters] = useState<ReportFilters>({ startDate: monday, endDate: sunday, employeeId: '' });
  const [result, setResult] = useState<{ report: AttendanceHoursReport; filters: ReportFilters } | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [isExporting, setIsExporting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [exportError, setExportError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [onlyOpen, setOnlyOpen] = useState(false);
  const [sortKey, setSortKey] = useState<'name' | 'net'>('name');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('asc');
  const [page, setPage] = useState(0);
  const [expandedEmployeeId, setExpandedEmployeeId] = useState<string | null>(null);
  const [isMethodOpen, setIsMethodOpen] = useState(false);
  const requestId = useRef(0);

  const fetchReport = useCallback(async (requested: ReportFilters) => {
    const id = ++requestId.current;
    const { startDate, endDate, employeeId } = requested;
    setExportError(null);
    if (!startDate || !endDate || startDate > endDate) {
      setIsLoading(false);
      setError('Selecciona un rango de fechas válido.');
      return;
    }

    setIsLoading(true);
    setError(null);
    try {
      const report = await attendanceApi.getAttendanceHoursReport({ startDate, endDate, employeeId: employeeId || undefined });
      if (id !== requestId.current) return;
      setResult({ report, filters: requested });
      setQuery('');
      setOnlyOpen(false);
      setPage(0);
      setExpandedEmployeeId(null);
    } catch (err) {
      if (id !== requestId.current) return;
      setError(err instanceof ApiProblemError && err.detail ? err.detail : 'No se pudo cargar el reporte. Vuelve a consultar.');
    } finally {
      if (id === requestId.current) setIsLoading(false);
    }
  }, []);

  useEffect(() => {
    void fetchReport({ startDate: monday, endDate: sunday, employeeId: '' });
    return () => { requestId.current += 1; };
  }, [fetchReport, monday, sunday, timeZone]);

  const report = result?.report;
  const applied = result?.filters;
  const dirty = !!applied && (
    applied.startDate !== filters.startDate || applied.endDate !== filters.endDate || applied.employeeId !== filters.employeeId
  );
  const canExport = !!report?.items.length && !dirty && !error && !isLoading && !isExporting;

  const exportExcel = async () => {
    if (!applied || !canExport) return;
    setExportError(null);
    setIsExporting(true);
    try {
      await attendanceApi.exportAttendanceHoursReport({ ...applied, employeeId: applied.employeeId || undefined });
    } catch (err) {
      setExportError(err instanceof ApiProblemError && err.detail ? err.detail : 'No se pudo exportar el reporte a Excel.');
    } finally {
      setIsExporting(false);
    }
  };

  const term = searchKey(query.trim());
  const rows = (report?.items ?? [])
    .filter(
      (item) =>
        (!onlyOpen || item.openRecordsCount > 0) &&
        searchKey(`${item.employeeDisplayName} ${item.employeeCode ?? ''}`).includes(term)
    )
    .sort((a, b) => {
      const direction = sortDir === 'asc' ? 1 : -1;
      if (sortKey === 'net') {
        const diff = a.totalDurationSeconds - b.totalDurationSeconds;
        if (diff !== 0) return diff * direction;
      }
      return a.employeeDisplayName.localeCompare(b.employeeDisplayName, 'es') * (sortKey === 'name' ? direction : 1);
    });
  const pageCount = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
  const offset = page * PAGE_SIZE;
  const summary = report?.summary;
  const hasItems = !!report?.items.length;
  const appliedEmployee = applied?.employeeId && employees.find((employee) => employee.id === applied.employeeId);
  const presets = [
    { label: 'Semana actual', startDate: monday, endDate: sunday },
    { label: 'Semana anterior', startDate: addDays(monday, -7), endDate: addDays(monday, -1) },
    { label: 'Mes actual', startDate: today.slice(0, 7) + '-01', endDate: new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10) },
  ];
  const resetPage = () => {
    setPage(0);
    setExpandedEmployeeId(null);
  };
  const toggleColumnSort = (column: 'name' | 'net') => {
    if (sortKey === column) {
      setSortDir((prev) => (prev === 'asc' ? 'desc' : 'asc'));
    } else {
      setSortKey(column);
      setSortDir(column === 'net' ? 'desc' : 'asc');
    }
    resetPage();
  };

  const totalItems = report?.items.length ?? 0;
  const hasTableFilters = Boolean(query.trim() || onlyOpen);
  const rowsCountLabel =
    hasTableFilters
      ? `${rows.length} de ${totalItems} ${totalItems === 1 ? 'colaborador' : 'colaboradores'}`
      : `${totalItems} ${totalItems === 1 ? 'colaborador' : 'colaboradores'}`;

  return (
    <div className="hours-report-view">
      <section className="hours-report-toolbar" aria-label="Filtros del reporte de horas">
        <form className="hours-report-toolbar__row" onSubmit={(event) => { event.preventDefault(); void fetchReport(filters); }}>
          <label className="hours-report-toolbar__field">
            Desde
            <DatePicker
              timeZone={timeZone}
              required
              className="hours-report-toolbar__input"
              value={filters.startDate}
              onSelectDate={(value) => setFilters({ ...filters, startDate: value })}
            />
          </label>
          <label className="hours-report-toolbar__field">
            Hasta
            <DatePicker
              timeZone={timeZone}
              required
              className="hours-report-toolbar__input"
              value={filters.endDate}
              onSelectDate={(value) => setFilters({ ...filters, endDate: value })}
            />
          </label>
          <label className="hours-report-toolbar__field hours-report-toolbar__field--employee">
            Colaborador
            <select
              className="hours-report-toolbar__select"
              value={filters.employeeId}
              onChange={(event) => setFilters({ ...filters, employeeId: event.target.value })}
            >
              <option value="">Todos los colaboradores</option>
              {employees.map((employee) => (
                <option key={employee.id} value={employee.id}>
                  {employee.displayName}
                  {employee.code && ` · ${employee.code}`}
                </option>
              ))}
            </select>
          </label>
          <button type="submit" className="hours-report-btn-primary" disabled={isLoading}>
            {isLoading ? 'Consultando…' : 'Consultar'}
          </button>
        </form>

        <div className="hours-report-toolbar__presets" role="group" aria-label="Períodos rápidos">
          {presets.map(({ label, startDate, endDate }) => (
            <button
              key={label}
              type="button"
              className="hours-report-preset-btn"
              aria-pressed={filters.startDate === startDate && filters.endDate === endDate}
              onClick={() => {
                const next = { ...filters, startDate, endDate };
                setFilters(next);
                void fetchReport(next);
              }}
            >
              {label}
            </button>
          ))}
        </div>
      </section>

      {error && (
        <p className="hours-report-error" role="alert">
          <IconAlertTriangle size={16} aria-hidden="true" /> {error}
        </p>
      )}
      {dirty && !isLoading && (
        <p className="hours-report-status" role="status">
          Pulsa Consultar para aplicar los cambios. Se muestra el último período consultado.
        </p>
      )}
      {error && report && !dirty && <p className="hours-report-status">Se muestra el último reporte disponible.</p>}

      {isLoading && !report ? (
        <section className="hours-report-summary-section" aria-label="Cargando resumen del período" aria-busy="true">
          <div className="hours-report-metrics">
            <div className="hours-report-metric hours-report-metric--net hours-report-metric--skeleton" />
            <div className="hours-report-metric hours-report-metric--closed hours-report-metric--skeleton" />
            <div className="hours-report-metric hours-report-metric--open-zero hours-report-metric--skeleton" />
            <div className="hours-report-metric hours-report-metric--employees hours-report-metric--skeleton" />
          </div>
        </section>
      ) : hasItems && summary ? (
        <section className="hours-report-summary-section" aria-label="Resumen del período consultado">
          <div
            key={`${report.startDate}:${report.endDate}:${applied?.employeeId ?? ''}`}
            className={`hours-report-metrics ${isLoading ? 'is-loading' : 'is-ready'}`}
          >
            <div className="hours-report-metric hours-report-metric--net" style={{ '--metric-index': 0 } as CSSProperties}>
              <div className="hours-report-metric__left">
                <span className="hours-report-metric__icon" aria-hidden="true">
                  <IconClock size={15} />
                </span>
                <span className="hours-report-metric__label">Tiempo neto total</span>
                <button
                  type="button"
                  className="hours-report-method-icon-btn"
                  aria-label="Cómo se calculan las horas"
                  title="Cómo se calculan las horas"
                  aria-expanded={isMethodOpen}
                  aria-controls="hours-report-method-drawer"
                  onClick={() => setIsMethodOpen((prev) => !prev)}
                >
                  <IconInfo size={14} aria-hidden="true" />
                </button>
              </div>
              <strong className="hours-report-metric__net-val">{summary.totalDurationFormatted}</strong>
            </div>

            <div className="hours-report-metric hours-report-metric--closed" style={{ '--metric-index': 1 } as CSSProperties}>
              <div className="hours-report-metric__left">
                <span className="hours-report-metric__icon" aria-hidden="true">
                  <IconCheck size={15} />
                </span>
                <span className="hours-report-metric__label">Jornadas cerradas</span>
              </div>
              <strong className="hours-report-metric__val">{summary.totalClosedRecords}</strong>
            </div>

            <div
              className={`hours-report-metric ${
                summary.totalOpenRecords > 0 ? 'hours-report-metric--open' : 'hours-report-metric--open-zero'
              }`}
              style={{ '--metric-index': 2 } as CSSProperties}
            >
              <div className="hours-report-metric__left">
                <span className="hours-report-metric__icon" aria-hidden="true">
                  {summary.totalOpenRecords > 0 ? <IconAlertTriangle size={15} /> : <IconClock size={15} />}
                </span>
                <span className="hours-report-metric__label">Jornadas abiertas</span>
              </div>
              <strong className="hours-report-metric__val">{summary.totalOpenRecords}</strong>
            </div>

            <div className="hours-report-metric hours-report-metric--employees" style={{ '--metric-index': 3 } as CSSProperties}>
              <div className="hours-report-metric__left">
                <span className="hours-report-metric__icon" aria-hidden="true">
                  <IconUsers size={15} />
                </span>
                <span className="hours-report-metric__label">Colaboradores</span>
              </div>
              <strong className="hours-report-metric__val">{summary.totalEmployees}</strong>
            </div>
          </div>

          {isMethodOpen && (
            <div id="hours-report-method-drawer" className="hours-report-method-drawer" role="note">
              <p>
                El tiempo neto de las jornadas cerradas descuenta las pausas no computables. Las jornadas abiertas
                suman tiempo al cerrarse. Se usan las marcaciones efectivas, incluidas las correcciones autorizadas.
                Reporte operativo de asistencia, sin cálculo de nómina.
              </p>
              <dl className="hours-report-breakdown">
                <div>
                  <dt>Tiempo bruto</dt>
                  <dd>{summary.totalGrossDurationFormatted ?? '—'}</dd>
                </div>
                <div>
                  <dt>Pausas computables</dt>
                  <dd>{summary.totalComputableBreakFormatted ?? '—'}</dd>
                </div>
                <div>
                  <dt>Pausas no computables</dt>
                  <dd>{summary.totalNonComputableBreakFormatted ?? '—'}</dd>
                </div>
                <div>
                  <dt>Jornadas corregidas</dt>
                  <dd>{summary.totalCorrectedRecords}</dd>
                </div>
              </dl>
            </div>
          )}
        </section>
      ) : null}

      <section className="hours-report-table-card" aria-labelledby="hours-report-heading" aria-busy={isLoading}>
        <div className="hours-report-table-header">
          <div>
            <h2 id="hours-report-heading">Horas por colaborador</h2>
            {report && (
              <p>
                {dateLabel.formatRange(new Date(`${report.startDate}T00:00:00Z`), new Date(`${report.endDate}T00:00:00Z`))} ·{' '}
                {report.timeZone}
                {appliedEmployee && ` · ${appliedEmployee.displayName}`}
              </p>
            )}
          </div>
          {hasItems && (
            <div className="hours-report-table-header__export">
              <button
                type="button"
                className="hours-report-btn-excel"
                onClick={exportExcel}
                disabled={!canExport}
                aria-describedby="hours-report-export-scope"
              >
                <IconDownload size={15} aria-hidden="true" />
                <span>{isExporting ? 'Exportando…' : 'Exportar a Excel'}</span>
              </button>
              <span id="hours-report-export-scope" className="hours-report-export-scope">
                El Excel incluye toda la consulta; estos filtros solo cambian la vista.
              </span>
            </div>
          )}
        </div>
        {exportError && (
          <p className="hours-report-error hours-report-error--inline" role="alert">
            {exportError}
          </p>
        )}

        {!report && isLoading && (
          <p className="hours-report-empty" role="status">
            Cargando reporte…
          </p>
        )}
        {!hasItems && report && (
          <div className="hours-report-empty">
            <span className="hours-report-empty__icon">
              <IconCalendar size={21} />
            </span>
            <strong>Sin jornadas registradas</strong>
            <p>Prueba otro período o selecciona otro colaborador.</p>
          </div>
        )}

        {hasItems && report && (
          <>
            <div className="hours-report-results-tools">
              <div className="hours-report-results-tools__controls">
                <label className="hours-report-search">
                  <IconSearch size={14} className="hours-report-search__icon" aria-hidden="true" />
                  <span className="hours-report-sr-only">Buscar por nombre o código</span>
                  <input
                    type="search"
                    placeholder="Buscar por nombre o código…"
                    value={query}
                    onChange={(event) => {
                      setQuery(event.target.value);
                      resetPage();
                    }}
                  />
                  {query && (
                    <button
                      type="button"
                      className="hours-report-search__clear"
                      onClick={() => {
                        setQuery('');
                        resetPage();
                      }}
                      aria-label="Limpiar búsqueda"
                    >
                      <IconClose size={12} aria-hidden="true" />
                    </button>
                  )}
                </label>
                <label className="hours-report-open-filter">
                  <input
                    type="checkbox"
                    checked={onlyOpen}
                    onChange={(event) => {
                      setOnlyOpen(event.target.checked);
                      resetPage();
                    }}
                  />
                  <span>Solo con jornadas abiertas</span>
                </label>
                {hasTableFilters && (
                  <button
                    type="button"
                    className="hours-report-clear-btn"
                    onClick={() => {
                      setQuery('');
                      setOnlyOpen(false);
                      resetPage();
                    }}
                  >
                    Limpiar filtros
                  </button>
                )}
              </div>
              <span className="hours-report-count" aria-live="polite">
                {rowsCountLabel}
              </span>
            </div>
            {rows.length === 0 ? (
              <div className="hours-report-empty" role="status">
                <span className="hours-report-empty__icon">
                  <IconSearch size={20} />
                </span>
                <strong>Sin coincidencias</strong>
                <p>Ningún colaborador coincide con los filtros de la tabla.</p>
                <button
                  className="hours-report-btn-detail"
                  type="button"
                  onClick={() => {
                    setQuery('');
                    setOnlyOpen(false);
                    resetPage();
                  }}
                >
                  Limpiar filtros
                </button>
              </div>
            ) : (
              <div className="hours-report-table-scroll">
                <table className="hours-report-table" aria-label="Horas registradas por colaborador">
                  <thead>
                    <tr>
                      <th
                        scope="col"
                        aria-sort={sortKey === 'name' ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none'}
                      >
                        <button
                          type="button"
                          className={`hours-report-sort-btn ${sortKey === 'name' ? 'is-active' : ''}`}
                          onClick={() => toggleColumnSort('name')}
                        >
                          <span>Colaborador</span>
                          <span className="hours-report-sort-indicator" aria-hidden="true">
                            {sortKey === 'name' ? (sortDir === 'asc' ? '↑' : '↓') : '↕'}
                          </span>
                        </button>
                      </th>
                      <th
                        scope="col"
                        className="hours-report-number"
                        aria-sort={sortKey === 'net' ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none'}
                      >
                        <button
                          type="button"
                          className={`hours-report-sort-btn hours-report-sort-btn--right ${sortKey === 'net' ? 'is-active' : ''}`}
                          onClick={() => toggleColumnSort('net')}
                        >
                          <span>Tiempo neto</span>
                          <span className="hours-report-sort-indicator" aria-hidden="true">
                            {sortKey === 'net' ? (sortDir === 'asc' ? '↑' : '↓') : '↕'}
                          </span>
                        </button>
                      </th>
                      <th scope="col" className="hours-report-number">
                        Jornadas cerradas
                      </th>
                      <th scope="col" className="hours-report-number">
                        Jornadas abiertas
                      </th>
                      <th scope="col">
                        <span className="hours-report-sr-only">Acciones</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody key={`${sortKey}:${sortDir}:${onlyOpen}:${term}:${page}`} className="hours-report-tbody">
                    {rows.slice(offset, offset + PAGE_SIZE).map((item) => (
                      <EmployeeReportRow
                        key={item.employeeId}
                        empSummary={item}
                        timeZone={report.timeZone}
                        isExpanded={expandedEmployeeId === item.employeeId}
                        onToggle={() =>
                          setExpandedEmployeeId(expandedEmployeeId === item.employeeId ? null : item.employeeId)
                        }
                      />
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {rows.length > 0 && pageCount > 1 && (
              <div className="hours-report-results-footer">
                <span role="status">
                  Página {page + 1} de {pageCount}
                </span>
                <nav aria-label="Páginas del reporte">
                  <button
                    type="button"
                    disabled={page === 0}
                    onClick={() => {
                      setPage(page - 1);
                      setExpandedEmployeeId(null);
                    }}
                  >
                    Anterior
                  </button>
                  <button
                    type="button"
                    disabled={page === pageCount - 1}
                    onClick={() => {
                      setPage(page + 1);
                      setExpandedEmployeeId(null);
                    }}
                  >
                    Siguiente
                  </button>
                </nav>
              </div>
            )}
          </>
        )}
      </section>
    </div>
  );
}

interface RowProps {
  readonly empSummary: AttendanceHoursEmployeeSummary;
  readonly isExpanded: boolean;
  readonly onToggle: () => void;
  readonly timeZone: string;
}

function EmployeeReportRow({ empSummary, isExpanded, onToggle, timeZone }: RowProps) {
  const detailId = `hours-report-detail-${empSummary.employeeId}`;
  return (
    <>
      <tr className={isExpanded ? 'hours-report-row--expanded-parent' : undefined}>
        <th scope="row" className="hours-report-employee">
          <span className="hours-report-emp-name">{empSummary.employeeDisplayName}</span>
          {empSummary.employeeCode && <span className="hours-report-emp-code">{empSummary.employeeCode}</span>}
        </th>
        <td className="hours-report-number hours-report-duration">{empSummary.totalDurationFormatted}</td>
        <td className="hours-report-number">{empSummary.closedRecordsCount}</td>
        <td className="hours-report-number">
          <span className={empSummary.openRecordsCount ? 'hours-report-badge-count hours-report-badge-count--open' : ''}>
            {empSummary.openRecordsCount}
          </span>
        </td>
        <td className="hours-report-row-action">
          <button
            type="button"
            className={`hours-report-btn-detail ${isExpanded ? 'is-expanded' : ''}`}
            onClick={onToggle}
            aria-expanded={isExpanded}
            aria-controls={isExpanded ? detailId : undefined}
            aria-label={`${isExpanded ? 'Ocultar' : 'Ver'} jornadas de ${empSummary.employeeDisplayName}`}
          >
            <span>{isExpanded ? 'Ocultar jornadas' : 'Ver jornadas'}</span>
            <IconArrowRight size={13} className="hours-report-btn-detail__arrow" aria-hidden="true" />
          </button>
        </td>
      </tr>
      {isExpanded && (
        <tr className="hours-report-expanded-row" id={detailId}>
          <td colSpan={5}>
            <div className="hours-report-detail-box">
              <div className="hours-report-detail-header">
                <div className="hours-report-detail-title">
                  <IconHistory size={14} aria-hidden="true" />
                  <span>Jornadas de {empSummary.employeeDisplayName}</span>
                </div>
                <div className="hours-report-detail-summary">
                  <span className="hours-report-detail-pill">
                    {empSummary.closedRecordsCount} {empSummary.closedRecordsCount === 1 ? 'cerrada' : 'cerradas'}
                  </span>
                  {empSummary.openRecordsCount > 0 && (
                    <span className="hours-report-detail-pill hours-report-detail-pill--open">
                      {empSummary.openRecordsCount} {empSummary.openRecordsCount === 1 ? 'abierta' : 'abiertas'}
                    </span>
                  )}
                  {empSummary.correctedRecordsCount > 0 && (
                    <span className="hours-report-detail-pill hours-report-detail-pill--corrected">
                      {empSummary.correctedRecordsCount} {empSummary.correctedRecordsCount === 1 ? 'corregida' : 'corregidas'}
                    </span>
                  )}
                </div>
              </div>
              {empSummary.records.length === 0 ? (
                <p className="hours-report-detail-empty">Sin jornadas registradas en el período.</p>
              ) : (
                <div className="hours-report-detail-scroll" tabIndex={0} role="region" aria-label="Detalle de marcaciones">

                  <table className="hours-report-detail-table">
                    <thead>
                      <tr>
                        <th scope="col">Fecha</th>
                        <th scope="col">Horario</th>
                        <th scope="col">Estado</th>
                        <th scope="col">Pausas</th>
                        <th scope="col" className="hours-report-number">
                          Tiempo neto
                        </th>
                      </tr>
                    </thead>
                    <tbody>
                      {empSummary.records.map((rec) => {
                        const inTime = formatAttendanceTime(rec.clockInAt, timeZone);
                        const outTime = rec.clockOutAt ? formatAttendanceTime(rec.clockOutAt, timeZone) : null;
                        const overnight = isAttendanceOvernight(rec.clockInAt, rec.clockOutAt, timeZone);
                        const compSec = rec.computableBreakSeconds ?? 0;
                        const nonCompSec = rec.nonComputableBreakSeconds ?? 0;
                        const hasBreaks = compSec > 0 || nonCompSec > 0;
                        const hasDiffGross =
                          Boolean(rec.grossDurationFormatted) &&
                          rec.grossDurationFormatted !== rec.effectiveDurationFormatted;
                        const hasObservations = rec.isCorrected || rec.crossesBoundary;

                        return (
                          <tr key={rec.recordId} className="hours-report-detail-item-row">
                            <td data-label="Fecha" className="hours-report-detail-date">
                              {formatAttendanceDate(rec.clockInAt, timeZone)}
                            </td>
                            <td data-label="Horario" className="hours-report-detail-schedule">
                              <span className="hours-report-detail-range">
                                <span>{inTime}</span>
                                <span aria-hidden="true"> → </span>
                                {outTime ? (
                                  <span>{outTime}</span>
                                ) : (
                                  <span className="hours-report-detail-no-out">Sin salida</span>
                                )}
                              </span>
                              {overnight && (
                                <span className="hours-report-badge-overnight" title="La salida ocurrió al día siguiente">
                                  +1 día
                                </span>
                              )}
                              {hasObservations && (
                                <div className="hours-report-detail-obs">
                                  {rec.isCorrected && (
                                    <span className="hours-report-badge-corrected">Corregida</span>
                                  )}
                                  {rec.crossesBoundary && (
                                    <span
                                      className="hours-report-badge-boundary"
                                      title="Inició antes o terminó después de los límites del rango"
                                    >
                                      Cruza límite de rango
                                    </span>
                                  )}
                                </div>
                              )}
                            </td>
                            <td data-label="Estado">
                              <span
                                className={`attendance-status-badge ${
                                  rec.status === 'ABIERTA'
                                    ? 'attendance-status-badge--open'
                                    : 'attendance-status-badge--closed'
                                }`}
                              >
                                <span className="attendance-status-badge__dot" aria-hidden="true" />
                                {rec.status === 'ABIERTA' ? 'Abierta' : 'Cerrada'}
                              </span>
                            </td>
                            <td data-label="Pausas" className="hours-report-detail-breaks">
                              {!hasBreaks ? (
                                <span className="hours-report-detail-muted">Sin pausas registradas</span>
                              ) : (
                                <div className="hours-report-detail-breaks-list">
                                  {compSec > 0 && (
                                    <span className="hours-report-break-comp">
                                      Comp.: {rec.computableBreakFormatted || `${Math.round(compSec / 60)}m`}
                                    </span>
                                  )}
                                  {nonCompSec > 0 && (
                                    <span className="hours-report-break-noncomp">
                                      No comp.: {rec.nonComputableBreakFormatted || `${Math.round(nonCompSec / 60)}m`}
                                    </span>
                                  )}
                                </div>
                              )}
                            </td>
                            <td data-label="Tiempo neto" className="hours-report-number hours-report-detail-net">
                              <span className="hours-report-detail-net-val">
                                {rec.effectiveDurationFormatted || (rec.status === 'ABIERTA' ? 'En curso' : '—')}
                              </span>
                              {hasDiffGross && (
                                <span className="hours-report-detail-gross">
                                  Bruto: {rec.grossDurationFormatted}
                                </span>
                              )}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </td>
        </tr>
      )}
    </>
  );
}
