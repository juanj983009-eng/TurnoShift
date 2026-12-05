import { useState } from 'react';
import type { SwapDetailResponse, SwapStatus } from '../../types/swap';
import { formatDateWithYearReadable, formatTimeRange } from '../../utils/dateUtils';
import { capitalizeFirst } from '../../utils/myScheduleUtils';
import {
  IconRefresh,
  IconAlertTriangle,
  IconSearch,
  IconBriefcase,
  IconClock
} from '../../components/common/Icons';

export type SwapFilterTab = 'ALL' | 'PENDING' | 'COMPLETED';
export type SwapDirectionFilter = 'ALL' | 'SENT' | 'RECEIVED';

interface MySwapsSectionProps {
  swaps: SwapDetailResponse[];
  isLoading: boolean;
  error: string | null;
  currentUserId?: string;
  timeZone: string;
  filterTab: SwapFilterTab;
  directionFilter: SwapDirectionFilter;
  searchQuery: string;
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
  counts: Record<string, number>;
  onFilterTabChange: (tab: SwapFilterTab) => void;
  onDirectionChange: (dir: SwapDirectionFilter) => void;
  onSearchChange: (q: string) => void;
  onPageChange: (page: number) => void;
  onRefresh: () => void;
  onAccept: (swap: SwapDetailResponse) => void;
  onReject: (swap: SwapDetailResponse) => void;
  onCancel: (swap: SwapDetailResponse) => void;
}

export function getSwapStatusMeta(status: SwapStatus): { label: string; className: string } {
  switch (status) {
    case 'PENDIENTE_COMPANERO':
      return { label: 'Pendiente del compañero', className: 'swap-badge swap-badge--pending-peer' };
    case 'PENDIENTE_SUPERVISOR':
      return { label: 'Pendiente de supervisión', className: 'swap-badge swap-badge--pending-supervisor' };
    case 'APROBADA':
      return { label: 'Aprobada', className: 'swap-badge swap-badge--approved' };
    case 'RECHAZADA':
      return { label: 'Rechazada', className: 'swap-badge swap-badge--rejected' };
    case 'CANCELADA':
      return { label: 'Cancelada', className: 'swap-badge swap-badge--cancelled' };
    case 'VENCIDA':
      return { label: 'Vencida', className: 'swap-badge swap-badge--expired' };
    case 'INVALIDADA':
      return { label: 'Invalidada', className: 'swap-badge swap-badge--invalidated' };
    default:
      return { label: status, className: 'swap-badge' };
  }
}

export function MySwapsSection({
  swaps,
  isLoading,
  error,
  currentUserId,
  timeZone,
  filterTab,
  directionFilter,
  searchQuery,
  page,
  size,
  totalItems,
  totalPages,
  counts,
  onFilterTabChange,
  onDirectionChange,
  onSearchChange,
  onPageChange,
  onRefresh,
  onAccept,
  onReject,
  onCancel
}: MySwapsSectionProps) {
  const [searchDraft, setSearchDraft] = useState(searchQuery);

  const hasActiveFilters = filterTab !== 'ALL' || directionFilter !== 'ALL' || searchQuery.trim().length > 0;
  const allCount = counts.ALL ?? 0;
  const pendingCount = counts.PENDING ?? 0;
  const completedCount = counts.COMPLETED ?? 0;

  const startItem = totalItems === 0 ? 0 : page * size + 1;
  const endItem = Math.min(totalItems, (page + 1) * size);

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    onSearchChange(searchDraft.trim());
  };

  const handleClearFilters = () => {
    setSearchDraft('');
    onSearchChange('');
    onDirectionChange('ALL');
    onFilterTabChange('ALL');
  };

  return (
    <section className="my-schedule__requests-section my-swaps" aria-label="Mis intercambios de turnos">
      <div className="my-schedule__requests-header">
        <div className="my-swaps__title-group">
          <h2 className="my-schedule__section-title">Mis Intercambios de Turnos</h2>
          <span className="my-schedule__count-pill" title="Total de solicitudes según los criterios actuales">
            {allCount}
          </span>
        </div>
        <button
          type="button"
          className="swap-btn swap-btn--outline"
          onClick={onRefresh}
          disabled={isLoading}
        >
          <IconRefresh size={14} aria-hidden="true" />
          <span>Actualizar</span>
        </button>
      </div>

      {/* Barra de filtros, dirección y búsqueda */}
      <div className="my-swaps__controls" role="region" aria-label="Filtros de intercambios">
        <div className="my-swaps__tabs" role="tablist" aria-label="Filtrar por estado">
          <button
            type="button"
            role="tab"
            aria-selected={filterTab === 'ALL'}
            className={`my-swaps__tab ${filterTab === 'ALL' ? 'my-swaps__tab--active' : ''}`}
            onClick={() => onFilterTabChange('ALL')}
          >
            <span>Todas</span>
            <span className="my-swaps__tab-count">{allCount}</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={filterTab === 'PENDING'}
            className={`my-swaps__tab ${filterTab === 'PENDING' ? 'my-swaps__tab--active' : ''}`}
            onClick={() => onFilterTabChange('PENDING')}
          >
            <span>Pendientes</span>
            <span className="my-swaps__tab-count">{pendingCount}</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={filterTab === 'COMPLETED'}
            className={`my-swaps__tab ${filterTab === 'COMPLETED' ? 'my-swaps__tab--active' : ''}`}
            onClick={() => onFilterTabChange('COMPLETED')}
          >
            <span>Finalizadas</span>
            <span className="my-swaps__tab-count">{completedCount}</span>
          </button>
        </div>

        <div className="my-swaps__secondary-controls">
          <label htmlFor="my-swaps-direction" className="sr-only">
            Filtrar por tipo de solicitud
          </label>
          <select
            id="my-swaps-direction"
            className="my-swaps__select"
            value={directionFilter}
            onChange={(e) => onDirectionChange(e.target.value as SwapDirectionFilter)}
            aria-label="Filtrar por enviadas o recibidas"
          >
            <option value="ALL">Enviadas y recibidas</option>
            <option value="SENT">Solo enviadas</option>
            <option value="RECEIVED">Solo recibidas</option>
          </select>

          <form className="my-swaps__search-form" onSubmit={handleSearchSubmit} role="search">
            <label htmlFor="my-swaps-search" className="sr-only">
              Buscar por compañero o nota
            </label>
            <div className="my-swaps__search-input-wrap">
              <IconSearch size={14} className="my-swaps__search-icon" aria-hidden="true" />
              <input
                id="my-swaps-search"
                type="search"
                className="my-swaps__search-input"
                placeholder="Buscar compañero o nota..."
                value={searchDraft}
                onChange={(e) => {
                  const val = e.target.value;
                  setSearchDraft(val);
                  if (val === '' && searchQuery !== '') {
                    onSearchChange('');
                  }
                }}
              />
            </div>
            <button type="submit" className="my-swaps__search-btn">
              Buscar
            </button>
          </form>
        </div>
      </div>

      {/* Contenido según estado */}
      {isLoading ? (
        <div className="my-swaps__loading" aria-busy="true" aria-live="polite">
          <span className="app-loading-spinner" aria-hidden="true" />
          <span>Cargando tus solicitudes de intercambio...</span>
        </div>
      ) : error ? (
        <div className="my-schedule__inline-alert my-schedule__inline-alert--error" role="alert">
          <IconAlertTriangle size={16} aria-hidden="true" />
          <span className="my-schedule__inline-alert-text">{error}</span>
          <button type="button" className="swap-btn swap-btn--outline" onClick={onRefresh}>
            Reintentar
          </button>
        </div>
      ) : swaps.length === 0 ? (
        <div className="my-swaps__empty">
          {hasActiveFilters ? (
            <>
              <p className="my-schedule__state-desc">
                No se encontraron solicitudes que coincidan con los filtros aplicados.
              </p>
              <button
                type="button"
                className="my-schedule__action-btn"
                onClick={handleClearFilters}
              >
                Limpiar filtros
              </button>
            </>
          ) : (
            <p className="my-schedule__state-desc">
              No tienes solicitudes de intercambio activas ni registradas. Puedes proponer un intercambio desde cualquiera de tus turnos futuros arriba.
            </p>
          )}
        </div>
      ) : (
        <>
          <div className="my-swaps__grid">
            {swaps.map((s) => {
              const isRequester = s.requesterUserId === currentUserId;
              const otherPersonName = isRequester ? s.recipientName : s.requesterName;
              const myShift = isRequester ? s.sourceShift : s.targetShift;
              const otherShift = isRequester ? s.targetShift : s.sourceShift;

              const canAccept = s.availableActions.includes('ACCEPT');
              const canReject = s.availableActions.includes('REJECT');
              const canCancel = s.availableActions.includes('CANCEL');
              const statusMeta = getSwapStatusMeta(s.status);
              const isExpired = s.status === 'VENCIDA';

              return (
                <article
                  key={s.id}
                  className={`my-swaps__card ${isExpired ? 'my-swaps__card--expired' : ''}`}
                >
                  <div className="my-swaps__card-header">
                    <div className="my-swaps__direction">
                      <span className={`my-swaps__dir-pill ${isRequester ? 'my-swaps__dir-pill--sent' : 'my-swaps__dir-pill--received'}`}>
                        {isRequester ? 'Enviada' : 'Recibida'}
                      </span>
                      <span className="my-swaps__peer-name" title={otherPersonName}>
                        {isRequester ? `Para: ${otherPersonName}` : `De: ${otherPersonName}`}
                      </span>
                    </div>
                    <span className={statusMeta.className}>{statusMeta.label}</span>
                  </div>

                  <div className="my-swaps__comparison">
                    <div className="my-swaps__side my-swaps__side--mine">
                      <span className="my-swaps__side-label">Tu turno</span>
                      {myShift ? (
                        <>
                          <span className="my-swaps__side-date">
                            {capitalizeFirst(formatDateWithYearReadable(myShift.startsAt, timeZone))}
                          </span>
                          <span className="my-swaps__side-time">
                            <IconClock size={12} aria-hidden="true" />
                            <span>{formatTimeRange(myShift.startsAt, myShift.endsAt, timeZone)}</span>
                          </span>
                          {myShift.positionName && (
                            <span className="my-swaps__side-pos">
                              <IconBriefcase size={12} aria-hidden="true" />
                              <span>{myShift.positionName}</span>
                            </span>
                          )}
                        </>
                      ) : (
                        <span className="my-swaps__side-missing">Detalle de turno no disponible</span>
                      )}
                    </div>

                    <div className="my-swaps__arrow" aria-hidden="true">⇄</div>

                    <div className="my-swaps__side my-swaps__side--other">
                      <span className="my-swaps__side-label">Turno de {otherPersonName}</span>
                      {otherShift ? (
                        <>
                          <span className="my-swaps__side-date">
                            {capitalizeFirst(formatDateWithYearReadable(otherShift.startsAt, timeZone))}
                          </span>
                          <span className="my-swaps__side-time">
                            <IconClock size={12} aria-hidden="true" />
                            <span>{formatTimeRange(otherShift.startsAt, otherShift.endsAt, timeZone)}</span>
                          </span>
                          {otherShift.positionName && (
                            <span className="my-swaps__side-pos">
                              <IconBriefcase size={12} aria-hidden="true" />
                              <span>{otherShift.positionName}</span>
                            </span>
                          )}
                        </>
                      ) : (
                        <span className="my-swaps__side-missing">Detalle de turno no disponible</span>
                      )}
                    </div>
                  </div>

                  {s.resolutionNote && (
                    <div className="my-swaps__note">
                      Nota: «{s.resolutionNote}»
                    </div>
                  )}

                  {(canAccept || canReject || canCancel) && (
                    <div className="my-swaps__actions">
                      {canAccept && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--success"
                          onClick={() => onAccept(s)}
                        >
                          Aceptar
                        </button>
                      )}
                      {canReject && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--danger"
                          onClick={() => onReject(s)}
                        >
                          Rechazar
                        </button>
                      )}
                      {canCancel && (
                        <button
                          type="button"
                          className="swap-btn swap-btn--outline"
                          onClick={() => onCancel(s)}
                        >
                          Cancelar solicitud
                        </button>
                      )}
                    </div>
                  )}
                </article>
              );
            })}
          </div>

          {/* Paginación real del servidor */}
          {totalPages > 1 && (
            <nav className="my-swaps__pagination" aria-label="Paginación de intercambios">
              <span className="my-swaps__pagination-info">
                Mostrando {startItem}–{endItem} de {totalItems} solicitudes
              </span>
              <div className="my-swaps__pagination-controls">
                <button
                  type="button"
                  className="my-schedule__week-btn"
                  onClick={() => onPageChange(page - 1)}
                  disabled={page <= 0 || isLoading}
                  aria-label="Página anterior de intercambios"
                >
                  ← Anterior
                </button>
                <span className="my-swaps__pagination-page">
                  Página {page + 1} de {totalPages}
                </span>
                <button
                  type="button"
                  className="my-schedule__week-btn"
                  onClick={() => onPageChange(page + 1)}
                  disabled={page + 1 >= totalPages || isLoading}
                  aria-label="Página siguiente de intercambios"
                >
                  Siguiente →
                </button>
              </div>
            </nav>
          )}
        </>
      )}
    </section>
  );
}
