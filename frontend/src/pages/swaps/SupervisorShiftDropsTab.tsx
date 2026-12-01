import { useState, useEffect, useCallback, type ReactNode } from 'react';
import { shiftDropApi } from '../../api/shiftDropApi';
import { organizationApi } from '../../api/organizationApi';
import { ApiProblemError } from '../../types/api';
import type { ShiftDropResponse, ShiftDropStatus } from '../../types/shiftDrop';
import type { AccessibleSiteDto } from '../../types/organization';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconAlertTriangle,
  IconBriefcase,
  IconUsers
} from '../../components/common/Icons';
import { ShiftDropDetailModal } from './ShiftDropDetailModal';
import './Swaps.css';

interface SupervisorShiftDropsTabProps {
  readonly timeZone: string;
  readonly renderHeader: (loading: boolean, refresh: () => void, refreshLabel: string) => ReactNode;
  readonly sectionSelector: ReactNode;
}

const statusOptions = [
  { value: 'ALL', label: 'Todas', tone: 'all' },
  { value: 'DISPONIBLE_EN_BOLSA', label: 'En bolsa', tone: 'pending-peer' },
  { value: 'APROBADA', label: 'Aprobadas', tone: 'approved' },
] as const;

type DropFilter = typeof statusOptions[number]['value'];

const PAGE_SIZE = 12;
const COUNT_FORMATTER = new Intl.NumberFormat('es-ES');

export function SupervisorShiftDropsTab({ timeZone, renderHeader, sectionSelector }: SupervisorShiftDropsTabProps) {
  const [drops, setDrops] = useState<ShiftDropResponse[]>([]);
  const [sites, setSites] = useState<AccessibleSiteDto[]>([]);
  const [selectedSiteId, setSelectedSiteId] = useState<string>('ALL');
  const [statusFilter, setStatusFilter] = useState<DropFilter>('ALL');
  const [page, setPage] = useState<number>(0);
  const [totalItems, setTotalItems] = useState<number>(0);
  const [totalPages, setTotalPages] = useState<number>(0);
  const [counts, setCounts] = useState<Record<DropFilter, number>>({
    ALL: 0,
    DISPONIBLE_EN_BOLSA: 0,
    APROBADA: 0
  });
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);

  const [selectedDropForDetailId, setSelectedDropForDetailId] = useState<string | null>(null);

  // Cargar sedes accesibles
  useEffect(() => {
    organizationApi.listAccessibleSites()
      .then((data) => setSites(data))
      .catch(() => setSites([]));
  }, []);

  const fetchDrops = useCallback(async (targetPage: number = page) => {
    setIsLoading(true);
    setErrorProblem(null);
    const siteParam = selectedSiteId === 'ALL' ? undefined : selectedSiteId;
    const statusParam = statusFilter === 'ALL' ? undefined : statusFilter;
    try {
      const data = await shiftDropApi.getSupervisorShiftDropsPage(siteParam, statusParam, targetPage, PAGE_SIZE);
      if (data.items.length === 0 && data.totalPages > 0 && targetPage >= data.totalPages) {
        const lastPage = data.totalPages - 1;
        setPage(lastPage);
        const fallback = await shiftDropApi.getSupervisorShiftDropsPage(siteParam, statusParam, lastPage, PAGE_SIZE);
        setDrops(fallback.items);
        setTotalItems(fallback.totalItems);
        setTotalPages(fallback.totalPages);
        setCounts({
          ALL: fallback.counts.ALL ?? 0,
          DISPONIBLE_EN_BOLSA: fallback.counts.DISPONIBLE_EN_BOLSA ?? 0,
          APROBADA: fallback.counts.APROBADA ?? 0
        });
        return;
      }
      setDrops(data.items);
      setTotalItems(data.totalItems);
      setTotalPages(data.totalPages);
      setCounts({
        ALL: data.counts.ALL ?? 0,
        DISPONIBLE_EN_BOLSA: data.counts.DISPONIBLE_EN_BOLSA ?? 0,
        APROBADA: data.counts.APROBADA ?? 0
      });
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setErrorProblem(err);
      } else {
        setErrorProblem(ApiProblemError.createNetworkError());
      }
      setDrops([]);
      setTotalItems(0);
      setTotalPages(0);
    } finally {
      setIsLoading(false);
    }
  }, [selectedSiteId, statusFilter, page]);

  useEffect(() => {
    fetchDrops(page);
  }, [fetchDrops, page]);

  const filteredDrops = drops;

  const getStatusBadge = (status: ShiftDropStatus) => {
    switch (status) {
      case 'DISPONIBLE_EN_BOLSA':
        return <span className="shift-drop-badge shift-drop-badge--active">Disponible en Bolsa</span>;
      case 'APROBADA':
        return <span className="shift-drop-badge shift-drop-badge--approved">Aprobada / Cubierta</span>;
      case 'RECHAZADA':
        return <span className="shift-drop-badge shift-drop-badge--rejected">Rechazada</span>;
      case 'RETIRADA':
        return <span className="shift-drop-badge shift-drop-badge--withdrawn">Retirada por Titular</span>;
      case 'VENCIDA':
        return <span className="shift-drop-badge shift-drop-badge--expired">Vencida</span>;
      default:
        return <span className="shift-drop-badge">{status}</span>;
    }
  };

  return (
    <div className="swaps-page">
      {renderHeader(isLoading, () => fetchDrops(page), 'Actualizar solicitudes de cesión')}
      <div className="swaps__list-toolbar">
        {sectionSelector}
        <div className="swaps__drop-controls">
          <select
            className="swaps__site-select"
            aria-label="Sede de las cesiones"
            value={selectedSiteId}
            onChange={(event) => {
              setPage(0);
              setSelectedSiteId(event.target.value);
            }}
          >
            <option value="ALL">Todas las sedes autorizadas</option>
            {sites.map((site) => (
              <option key={site.id} value={site.id}>
                {site.name}{site.isPrimary ? ' (Principal)' : ''}
              </option>
            ))}
          </select>
          <div className="swaps__filters-bar" role="group" aria-label="Filtro de estados de cesiones">
            {statusOptions.map(({ value, label, tone }) => (
              <button
                key={value}
                type="button"
                className={`swaps__filter-btn ${statusFilter === value ? 'swaps__filter-btn--active' : ''}`}
                aria-pressed={statusFilter === value}
                onClick={() => {
                  setPage(0);
                  setStatusFilter(value);
                }}
              >
                <span>{label}</span>
                <span className={`swaps__filter-count swaps__filter-count--${tone}`}>{COUNT_FORMATTER.format(counts[value])}</span>
              </button>
            ))}
          </div>
        </div>
      </div>

      {isLoading ? (
        <div className="my-schedule__state-card" aria-busy="true">
          <span className="app-loading-spinner" aria-hidden="true" />
          <h2 className="my-schedule__state-title">Cargando cesiones...</h2>
        </div>
      ) : errorProblem ? (
        <div className="my-schedule__state-card" role="alert">
          <div className="my-schedule__state-icon my-schedule__state-icon--error">
            <IconAlertTriangle size={28} />
          </div>
          <h2 className="my-schedule__state-title">{errorProblem.title}</h2>
          <p className="my-schedule__state-desc">{errorProblem.detail}</p>
        </div>
      ) : filteredDrops.length === 0 ? (
        <div className="my-schedule__state-card">
          <div className="my-schedule__state-icon">
            <IconBriefcase size={28} />
          </div>
          <h2 className="my-schedule__state-title">Sin solicitudes de cesión</h2>
          <p className="my-schedule__state-desc">
            No hay solicitudes de cesión en la sede y estado seleccionados.
          </p>
        </div>
      ) : (
        <div className="swaps__grid swaps__grid--requests">
          {filteredDrops.map((drop) => (
            <article key={drop.id} className="swap-card">
              <div className="swap-card__header">
                <span className="swap-card__id">Cesión · {drop.id.slice(0, 8)}</span>
                {getStatusBadge(drop.status)}
              </div>

              <div className="swap-comparison swap-comparison--drop">
                <div className="swap-comparison__side">
                  <span className="swap-comparison__label">Titular</span>
                  <span className="swap-comparison__person">{drop.titularEmployeeName || 'Titular'}</span>
                  {drop.positionName && <span className="swap-comparison__shift">{drop.positionName}</span>}
                </div>
                <div className="swap-comparison__side">
                  <span className="swap-comparison__label">Turno</span>
                  <span className="swap-comparison__person">{formatTimeRange(drop.startsAt, drop.endsAt, timeZone)}</span>
                  <span className="swap-comparison__shift">{formatDateReadable(drop.startsAt, timeZone)}</span>
                  {drop.plannedBreaksCount > 0 && (
                    <span className="swap-comparison__shift">
                      {drop.plannedBreaksCount} {drop.plannedBreaksCount === 1 ? 'pausa planificada' : 'pausas planificadas'}
                    </span>
                  )}
                </div>
                {drop.reasonNote && <p className="swap-card__reason">Motivo · {drop.reasonNote}</p>}
              </div>

              <div className="swap-card__actions">
                <span className="swap-card__deadline">
                  <IconUsers size={14} />
                  {drop.claimsCount} {drop.claimsCount === 1 ? 'postulante' : 'postulantes'}
                </span>
                <button
                  type="button"
                  className="swap-btn swap-btn--primary"
                  onClick={() => setSelectedDropForDetailId(drop.id)}
                >
                  Ver postulantes
                </button>
              </div>
            </article>
          ))}
        </div>
      )}

      {!isLoading && !errorProblem && totalItems > 0 && (
        <nav className="swaps__pagination" aria-label="Paginación de cesiones">
          <span className="swaps__pagination-summary">
            {COUNT_FORMATTER.format(page * PAGE_SIZE + 1)}–
            {COUNT_FORMATTER.format(Math.min((page + 1) * PAGE_SIZE, totalItems))} de{' '}
            {COUNT_FORMATTER.format(totalItems)} solicitudes
          </span>
          <div className="swaps__pagination-actions">
            <button
              type="button"
              className="swaps-btn swaps-btn--secondary swaps__pagination-btn"
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              disabled={page === 0}
            >
              Anterior
            </button>
            <button
              type="button"
              className="swaps-btn swaps-btn--secondary swaps__pagination-btn"
              onClick={() => setPage((p) => (p + 1 < totalPages ? p + 1 : p))}
              disabled={page + 1 >= totalPages}
            >
              Siguiente
            </button>
          </div>
        </nav>
      )}

      {/* Modal de Detalle y Postulantes */}
      {selectedDropForDetailId && (
        <ShiftDropDetailModal
          isOpen={true}
          onClose={() => setSelectedDropForDetailId(null)}
          dropId={selectedDropForDetailId}
          timeZone={timeZone}
          onDropUpdated={() => fetchDrops(page)}
        />
      )}
    </div>
  );
}
