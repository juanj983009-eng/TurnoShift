import { useState, useEffect, useCallback } from 'react';
import swapsHeaderArt from '../../assets/illustrations/headers-3d/swaps.png';
import { useAuth } from '../../context/AuthContext';
import { swapApi } from '../../api/swapApi';
import { ApiProblemError } from '../../types/api';
import type { SwapDetailResponse, SwapStatus } from '../../types/swap';
import { formatTime, getLocalDateString } from '../../utils/dateUtils';
import { ReviewSwapModal } from './ReviewSwapModal';
import { SupervisorShiftDropsTab } from './SupervisorShiftDropsTab';
import {
  IconRefresh,
  IconAlertTriangle,
  IconClock,
  IconCheck
} from '../../components/common/Icons';
import './Swaps.css';

function formatSwapShortDate(isoUtc: string, timeZone: string, includeYear: boolean = false): string {
  try {
    const parts = new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'short',
      day: 'numeric',
      month: 'short',
      ...(includeYear ? { year: 'numeric' } : {})
    }).formatToParts(new Date(isoUtc));

    const rawWeekday = parts.find((p) => p.type === 'weekday')?.value.replace(/\.$/, '') || '';
    const day = parts.find((p) => p.type === 'day')?.value || '';
    const rawMonth = parts.find((p) => p.type === 'month')?.value.replace(/\.$/, '') || '';
    const year = includeYear ? parts.find((p) => p.type === 'year')?.value || '' : '';

    const weekday = rawWeekday ? `${rawWeekday.charAt(0).toUpperCase()}${rawWeekday.slice(1)}.` : '';
    const month = rawMonth ? `${rawMonth.toLowerCase()}.` : '';
    return [weekday, day, month, year].filter(Boolean).join(' ');
  } catch {
    return isoUtc.slice(0, 10);
  }
}

function formatSwapTimeCompact(startsAt: string, endsAt: string, timeZone: string): string {
  return `${formatTime(startsAt, timeZone)}–${formatTime(endsAt, timeZone)}`;
}

const PAGE_SIZE = 12;
const COUNT_FORMATTER = new Intl.NumberFormat('es-ES');

export default function SwapsPage() {
  const { session } = useAuth();
  const timeZone = session?.organization?.timeZone || 'UTC';

  const [mainTab, setMainTab] = useState<'swaps' | 'drops'>('swaps');
  const [statusFilter, setStatusFilter] = useState<SwapStatus | undefined>('PENDIENTE_SUPERVISOR');
  const [page, setPage] = useState<number>(0);
  const [swaps, setSwaps] = useState<SwapDetailResponse[]>([]);
  const [totalItems, setTotalItems] = useState<number>(0);
  const [totalPages, setTotalPages] = useState<number>(0);
  const [counts, setCounts] = useState({
    ALL: 0,
    PENDIENTE_SUPERVISOR: 0,
    PENDIENTE_COMPANERO: 0,
    APROBADA: 0,
    VENCIDA: 0
  });
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);

  const [selectedSwapForReview, setSelectedSwapForReview] = useState<SwapDetailResponse | null>(null);

  const fetchSwaps = useCallback(async (targetPage: number = page) => {
    setIsLoading(true);
    setErrorProblem(null);
    try {
      const data = await swapApi.getAdminSwapsPage(statusFilter, targetPage, PAGE_SIZE);
      if (data.items.length === 0 && data.totalPages > 0 && targetPage >= data.totalPages) {
        const lastPage = data.totalPages - 1;
        setPage(lastPage);
        const fallback = await swapApi.getAdminSwapsPage(statusFilter, lastPage, PAGE_SIZE);
        setSwaps(fallback.items);
        setTotalItems(fallback.totalItems);
        setTotalPages(fallback.totalPages);
        setCounts({
          ALL: fallback.counts.ALL ?? 0,
          PENDIENTE_SUPERVISOR: fallback.counts.PENDIENTE_SUPERVISOR ?? 0,
          PENDIENTE_COMPANERO: fallback.counts.PENDIENTE_COMPANERO ?? 0,
          APROBADA: fallback.counts.APROBADA ?? 0,
          VENCIDA: fallback.counts.VENCIDA ?? 0
        });
        return;
      }
      setSwaps(data.items);
      setTotalItems(data.totalItems);
      setTotalPages(data.totalPages);
      setCounts({
        ALL: data.counts.ALL ?? 0,
        PENDIENTE_SUPERVISOR: data.counts.PENDIENTE_SUPERVISOR ?? 0,
        PENDIENTE_COMPANERO: data.counts.PENDIENTE_COMPANERO ?? 0,
        APROBADA: data.counts.APROBADA ?? 0,
        VENCIDA: data.counts.VENCIDA ?? 0
      });
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setErrorProblem(err);
      } else {
        setErrorProblem(ApiProblemError.createNetworkError());
      }
      setSwaps([]);
      setTotalItems(0);
      setTotalPages(0);
    } finally {
      setIsLoading(false);
    }
  }, [statusFilter, page]);

  useEffect(() => {
    fetchSwaps(page);
  }, [fetchSwaps, page]);

  const handleFilterChange = (nextStatus: SwapStatus | undefined) => {
    setPage(0);
    setStatusFilter(nextStatus);
  };

  const filteredSwaps = swaps;

  const getStatusBadge = (status: SwapStatus) => {
    switch (status) {
      case 'PENDIENTE_COMPANERO':
        return <span className="swap-badge swap-badge--pending-peer">Espera respuesta</span>;
      case 'PENDIENTE_SUPERVISOR':
        return <span className="swap-badge swap-badge--pending-supervisor">Por revisar</span>;
      case 'APROBADA':
        return (
          <span className="swap-badge swap-badge--approved">
            <IconCheck size={12} aria-hidden="true" />
            <span>Aprobada</span>
          </span>
        );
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

  const renderHeader = (loading: boolean, refresh: () => void, refreshLabel: string) => (
    <header className="swaps__header">
      <img
        className="swaps-header-art page-header-art"
        src={swapsHeaderArt}
        alt=""
        aria-hidden="true"
      />
      <div className="swaps__header-content">
        <span className="swaps__eyebrow">SUPERVISIÓN DE TURNOS</span>
        <h1 className="swaps__title">Intercambios de Turnos</h1>
        <p className="swaps__subtitle">
          Revisa las solicitudes de tu equipo y decide cuáles aprobar. Horarios en {timeZone}.
        </p>
      </div>
      <button
        type="button"
        className="swaps-btn swaps-btn--secondary"
        onClick={refresh}
        disabled={loading}
        aria-label={refreshLabel}
      >
        <IconRefresh size={16} className={loading ? 'swaps-btn__spinner--active' : ''} />
        <span>Actualizar</span>
      </button>
    </header>
  );

  const sectionSelector = (
    <div className="swaps__filters-bar" role="group" aria-label="Secciones de supervisión">
      <button
        type="button"
        className={`swaps__filter-btn ${mainTab === 'swaps' ? 'swaps__filter-btn--active' : ''}`}
        onClick={() => setMainTab('swaps')}
        aria-pressed={mainTab === 'swaps'}
      >
        <span>Entre compañeros</span>
      </button>
      <button
        type="button"
        className={`swaps__filter-btn ${mainTab === 'drops' ? 'swaps__filter-btn--active' : ''}`}
        onClick={() => setMainTab('drops')}
        aria-pressed={mainTab === 'drops'}
      >
        <span>Cesiones y cobertura</span>
      </button>
    </div>
  );

  if (mainTab === 'drops') {
    return (
      <SupervisorShiftDropsTab
        timeZone={timeZone}
        renderHeader={renderHeader}
        sectionSelector={sectionSelector}
      />
    );
  }

  return (
    <div className="swaps-page">
      {renderHeader(isLoading, () => fetchSwaps(page), 'Actualizar solicitudes de intercambio')}
      <div className="swaps__list-toolbar">
        {sectionSelector}
        <div className="swaps__filters-bar" role="group" aria-label="Filtro de estados de intercambio">
          <button
            type="button"
            className={`swaps__filter-btn ${statusFilter === undefined ? 'swaps__filter-btn--active' : ''}`}
            aria-pressed={statusFilter === undefined}
            onClick={() => handleFilterChange(undefined)}
          >
            <span>Todas</span>
            <span className="swaps__filter-count swaps__filter-count--all">{COUNT_FORMATTER.format(counts.ALL)}</span>
          </button>
          <button
            type="button"
            className={`swaps__filter-btn ${statusFilter === 'PENDIENTE_SUPERVISOR' ? 'swaps__filter-btn--active' : ''}`}
            aria-pressed={statusFilter === 'PENDIENTE_SUPERVISOR'}
            onClick={() => handleFilterChange('PENDIENTE_SUPERVISOR')}
          >
            <span>Por revisar</span>
            <span className="swaps__filter-count swaps__filter-count--pending-supervisor">{COUNT_FORMATTER.format(counts.PENDIENTE_SUPERVISOR)}</span>
          </button>
          <button
            type="button"
            className={`swaps__filter-btn ${statusFilter === 'PENDIENTE_COMPANERO' ? 'swaps__filter-btn--active' : ''}`}
            aria-pressed={statusFilter === 'PENDIENTE_COMPANERO'}
            onClick={() => handleFilterChange('PENDIENTE_COMPANERO')}
          >
            <span>Espera respuesta</span>
            <span className="swaps__filter-count swaps__filter-count--pending-peer">{COUNT_FORMATTER.format(counts.PENDIENTE_COMPANERO)}</span>
          </button>
          <button
            type="button"
            className={`swaps__filter-btn ${statusFilter === 'APROBADA' ? 'swaps__filter-btn--active' : ''}`}
            aria-pressed={statusFilter === 'APROBADA'}
            onClick={() => handleFilterChange('APROBADA')}
          >
            <span>Aprobadas</span>
            <span className="swaps__filter-count swaps__filter-count--approved">{COUNT_FORMATTER.format(counts.APROBADA)}</span>
          </button>
          <button
            type="button"
            className={`swaps__filter-btn ${statusFilter === 'VENCIDA' ? 'swaps__filter-btn--active' : ''}`}
            aria-pressed={statusFilter === 'VENCIDA'}
            onClick={() => handleFilterChange('VENCIDA')}
          >
            <span>Vencidas</span>
            <span className="swaps__filter-count swaps__filter-count--expired">{COUNT_FORMATTER.format(counts.VENCIDA)}</span>
          </button>
        </div>
      </div>

      {/* Contenido */}
      {isLoading ? (
        <div className="my-schedule__state-card" aria-busy="true">
          <span className="app-loading-spinner" aria-hidden="true" />
          <h2 className="my-schedule__state-title">Cargando solicitudes...</h2>
        </div>
      ) : errorProblem ? (
        <div className="my-schedule__state-card" role="alert">
          <div className="my-schedule__state-icon my-schedule__state-icon--error">
            <IconAlertTriangle size={28} />
          </div>
          <h2 className="my-schedule__state-title">{errorProblem.title}</h2>
          <p className="my-schedule__state-desc">{errorProblem.detail}</p>
          <button
            type="button"
            className="planning-btn planning-btn--primary"
            onClick={() => fetchSwaps()}
          >
            Reintentar
          </button>
        </div>
      ) : filteredSwaps.length === 0 ? (
        <div className="my-schedule__state-card">
          <div className="my-schedule__state-icon">
            <IconCheck size={28} />
          </div>
          <h2 className="my-schedule__state-title">
            {counts.ALL === 0
              ? 'No hay solicitudes de intercambio'
              : statusFilter === 'PENDIENTE_SUPERVISOR'
                ? 'Estás al día'
                : 'No hay solicitudes en este filtro'}
          </h2>
          <p className="my-schedule__state-desc">
            {counts.ALL === 0
              ? 'No hay solicitudes de intercambio registradas en la organización.'
              : statusFilter === 'PENDIENTE_SUPERVISOR'
                ? 'Tu equipo no tiene intercambios pendientes de revisión.'
                : 'Elige otro estado para ver más solicitudes.'}
          </p>
        </div>
      ) : (
        <div className="swaps__grid swaps__grid--requests">
          {filteredSwaps.map((s) => {
            const isExpiredByTime = Date.parse(s.expiresAt) <= Date.now();
            const canReview =
              s.status === 'PENDIENTE_SUPERVISOR' &&
              !isExpiredByTime &&
              (s.availableActions.includes('APPROVE_PREVIEW') || s.availableActions.includes('APPROVE'));
            const currentYear = getLocalDateString(new Date(), timeZone).slice(0, 4);
            const sourceYear = s.sourceShift
              ? getLocalDateString(new Date(s.sourceShift.startsAt), timeZone).slice(0, 4)
              : currentYear;
            const targetYear = s.targetShift
              ? getLocalDateString(new Date(s.targetShift.startsAt), timeZone).slice(0, 4)
              : currentYear;
            const showShiftYear =
              sourceYear !== targetYear || sourceYear !== currentYear || targetYear !== currentYear;
            const expiresYear = getLocalDateString(new Date(s.expiresAt), timeZone).slice(0, 4);
            const showExpiresYear = expiresYear !== currentYear;

            const statusCardClass =
              s.status === 'APROBADA'
                ? 'swap-card--approved'
                : s.status === 'PENDIENTE_SUPERVISOR'
                ? 'swap-card--pending-supervisor'
                : s.status === 'PENDIENTE_COMPANERO'
                ? 'swap-card--pending-peer'
                : s.status === 'RECHAZADA'
                ? 'swap-card--rejected'
                : 'swap-card--neutral';

            return (
              <article
                key={s.id}
                className={`swap-card ${statusCardClass} ${canReview ? 'swap-card--actionable' : ''}`}
              >
                <div className="swap-card__header">
                  <span className="swap-card__id">Solicitud · {s.id.slice(0, 8)}</span>
                  {getStatusBadge(s.status)}
                </div>

                <div className="swap-comparison">
                  <div className="swap-comparison__side">
                    <span className="swap-comparison__label">Solicitante</span>
                    <span className="swap-comparison__person">{s.requesterName}</span>
                    {s.sourceShift && (
                      <div className="swap-comparison__shift">
                        <span className="swap-comparison__date">
                          {formatSwapShortDate(s.sourceShift.startsAt, timeZone, showShiftYear)}
                        </span>
                        <span className="swap-comparison__time">
                          {formatSwapTimeCompact(s.sourceShift.startsAt, s.sourceShift.endsAt, timeZone)}
                        </span>
                        <span className="swap-comparison__position">{s.sourceShift.positionName}</span>
                      </div>
                    )}
                  </div>

                  <div className="swap-comparison__arrow" aria-hidden="true">⇄</div>

                  <div className="swap-comparison__side">
                    <span className="swap-comparison__label">Destinatario</span>
                    <span className="swap-comparison__person">{s.recipientName}</span>
                    {s.targetShift && (
                      <div className="swap-comparison__shift">
                        <span className="swap-comparison__date">
                          {formatSwapShortDate(s.targetShift.startsAt, timeZone, showShiftYear)}
                        </span>
                        <span className="swap-comparison__time">
                          {formatSwapTimeCompact(s.targetShift.startsAt, s.targetShift.endsAt, timeZone)}
                        </span>
                        <span className="swap-comparison__position">{s.targetShift.positionName}</span>
                      </div>
                    )}
                  </div>
                </div>

                {s.resolutionNote && (
                  <p className="swap-card__note">Nota: "{s.resolutionNote}"</p>
                )}

                <div className="swap-card__actions">
                  {(s.status === 'PENDIENTE_SUPERVISOR' || s.status === 'PENDIENTE_COMPANERO' || s.status === 'VENCIDA') && (
                    <span className="swap-card__deadline">
                      <IconClock size={12} aria-hidden="true" />
                      <span>
                        {s.status === 'VENCIDA' ? 'Venció ' : 'Vence '}
                        {formatSwapShortDate(s.expiresAt, timeZone, showExpiresYear)}
                      </span>
                    </span>
                  )}
                  {canReview && (
                    <button
                      type="button"
                      className="swap-btn swap-btn--primary"
                      onClick={() => setSelectedSwapForReview(s)}
                    >
                      Revisar solicitud
                    </button>
                  )}
                  {!canReview && s.status === 'PENDIENTE_SUPERVISOR' && (
                    <span className="swap-card__unavailable">No disponible para revisión con tu cuenta.</span>
                  )}
                </div>
              </article>
            );
          })}
        </div>
      )}

      {!isLoading && !errorProblem && totalItems > 0 && (
        <nav className="swaps__pagination" aria-label="Paginación de intercambios">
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

      {/* Modal de revisión y aprobación */}
      <ReviewSwapModal
        isOpen={selectedSwapForReview !== null}
        onClose={() => setSelectedSwapForReview(null)}
        swap={selectedSwapForReview}
        timeZone={timeZone}
        onSwapResolved={() => fetchSwaps(page)}
      />
    </div>
  );
}
