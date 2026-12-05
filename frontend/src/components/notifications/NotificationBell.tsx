import { useState, useEffect, useRef, useCallback, useId, useMemo, type ReactNode } from 'react';
import { useRouter } from '../routing/Router';
import { useAuth } from '../../context/AuthContext';
import { absenceApi } from '../../api/absenceApi';
import { formatAbsencePeriod } from '../../utils/absenceUtils';
import {
  IconBell,
  IconCheck,
  IconCalendar,
  IconCalendarOff,
  IconBriefcase,
  IconRefresh,
  IconClock,
  IconAlertTriangle,
  IconChevronDown,
} from '../common/Icons';
import {
  getMyNotifications,
  markNotificationAsRead,
  markAllNotificationsAsRead,
} from '../../api/notificationApi';
import type { NotificationItem, NotificationType } from '../../types/notification';
import {
  type NotificationFilter,
  filterNotifications,
  formatRelativeNotificationTime,
  getNotificationRoute,
  getNotificationShortTitle,
  getNotificationSummary,
  markAllNotificationsReadState,
  markOneNotificationReadState,
} from './notificationUtils';
import './NotificationBell.css';

interface NotificationBellProps {
  readonly employeeId?: string | null;
}

function getEventIconAndTone(type: NotificationType): {
  icon: ReactNode;
  toneClass: string;
} {
  switch (type) {
    case 'HORARIO_PUBLICADO':
      return {
        icon: <IconCalendar size={16} />,
        toneClass: 'notif-item__icon--published',
      };
    case 'HORARIO_MODIFICADO':
      return {
        icon: <IconCalendar size={16} />,
        toneClass: 'notif-item__icon--modified',
      };
    case 'TURNO_ABIERTO_ADJUDICADO':
      return {
        icon: <IconCheck size={16} />,
        toneClass: 'notif-item__icon--awarded',
      };
    case 'POSTULACION_TURNO_ABIERTO_CREADA':
      return {
        icon: <IconBriefcase size={16} />,
        toneClass: 'notif-item__icon--claim',
      };
    case 'INTERCAMBIO_APROBADO':
    case 'INTERCAMBIO_SOLICITADO':
    case 'INTERCAMBIO_ACEPTADO_COMPANERO':
      return {
        icon: <IconRefresh size={16} />,
        toneClass: 'notif-item__icon--swap',
      };
    case 'SOLICITUD_AUSENCIA_CREADA':
      return {
        icon: <IconCalendarOff size={16} />,
        toneClass: 'notif-item__icon--absence',
      };
    case 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA':
      return {
        icon: <IconClock size={16} />,
        toneClass: 'notif-item__icon--attendance',
      };
    default:
      return {
        icon: <IconBell size={16} />,
        toneClass: 'notif-item__icon--published',
      };
  }
}

export function NotificationBell({ employeeId }: NotificationBellProps) {
  const { navigate } = useRouter();
  const { session } = useAuth();
  const timeZone = session?.organization?.timeZone || 'UTC';
  const [isOpen, setIsOpen] = useState(false);
  const [filter, setFilter] = useState<NotificationFilter>('all');
  const [notifications, setNotifications] = useState<NotificationItem[]>([]);
  const [unreadCount, setUnreadCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const requestGeneration = useRef(0);
  const [hasError, setHasError] = useState(false);
  const dropdownRef = useRef<HTMLDivElement>(null);
  const bellButtonRef = useRef<HTMLButtonElement>(null);
  const headingId = useId();
  const panelId = useId();

  const fetchNotifications = useCallback(async (nextPage = 0) => {
    const generation = ++requestGeneration.current;
    try {
      if (nextPage === 0) setLoading(true); else setLoadingMore(true);
      setHasError(false);
      const res = await getMyNotifications(filter === 'unread', nextPage);
      const enriched = await Promise.all(res.items.map(async (item) => {
        if (!isOpen || item.type !== 'SOLICITUD_AUSENCIA_CREADA' || !item.referenceId) return item;
        try {
          const absence = await absenceApi.getAbsenceRequestById(item.referenceId);
          return { ...item, absenceSummary: [absence.employeeDisplayName || absence.employeeCode || 'Colaborador', formatAbsencePeriod(absence, timeZone)].join(' · ') };
        } catch { return item; }
      }));
      if (generation !== requestGeneration.current) return;
      setNotifications(previous => nextPage === 0 ? enriched : [...previous, ...enriched.filter(item => !previous.some(existing => existing.id === item.id))]);
      setPage(nextPage);
      setHasMore(res.hasMore);
      setUnreadCount(res.unreadCount);
    } catch {
      if (generation === requestGeneration.current) setHasError(true);
    } finally {
      if (generation === requestGeneration.current) { setLoading(false); setLoadingMore(false); }
    }
  }, [filter, timeZone, isOpen]);

  // Carga inicial y sondeo periódico ligero (cada 45s)
  useEffect(() => {
    fetchNotifications();

    const interval = window.setInterval(() => {
      if (!isOpen) void fetchNotifications();
    }, 45000);

    return () => window.clearInterval(interval);
  }, [fetchNotifications, employeeId, isOpen]);

  const closePanel = useCallback((restoreFocus = false) => {
    setIsOpen(false);
    if (restoreFocus) {
      window.requestAnimationFrame(() => {
        bellButtonRef.current?.focus();
      });
    }
  }, []);

  // Cierra al hacer click afuera o presionar Escape
  useEffect(() => {
    if (!isOpen) return;

    function handleClickOutside(event: MouseEvent) {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        closePanel(false);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        event.preventDefault();
        closePanel(true);
      }
    }

    document.addEventListener('mousedown', handleClickOutside);
    document.addEventListener('keydown', handleKeyDown);

    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen, closePanel]);

  useEffect(() => {
    const onCloseEvent = () => closePanel(false);
    window.addEventListener('turnoshift:close-notifications', onCloseEvent);
    return () => window.removeEventListener('turnoshift:close-notifications', onCloseEvent);
  }, [closePanel]);

  const toggleDropdown = () => {
    if (!isOpen) {
      window.dispatchEvent(new CustomEvent('turnoshift:close-account-menu'));
      fetchNotifications();
    }
    setIsOpen((prev) => !prev);
  };

  const handleNotificationClick = async (notif: NotificationItem) => {
    ++requestGeneration.current;
    setLoading(false);
    setLoadingMore(false);
    if (!notif.isRead) {
      try {
        await markNotificationAsRead(notif.id);
        const next = markOneNotificationReadState(notifications, unreadCount, notif.id);
        setNotifications(next.items);
        setUnreadCount(next.unreadCount);
      } catch {
        // Fallo no fatal en la actualización de lectura
      }
    }
    closePanel(false);
    navigate(getNotificationRoute(notif));
  };

  const handleMarkAllAsRead = async (e: React.MouseEvent) => {
    e.stopPropagation();
    ++requestGeneration.current;
    setLoading(false);
    setLoadingMore(false);
    try {
      await markAllNotificationsAsRead();
      const next = markAllNotificationsReadState(notifications);
      setNotifications(next.items);
      setUnreadCount(next.unreadCount);
      if (filter === 'unread') setHasMore(false);
    } catch {
      // Fallo no fatal
    }
  };

  const visibleNotifications = useMemo(
    () => filterNotifications(notifications, filter),
    [notifications, filter]
  );

  return (
    <div className="notif-wrapper" ref={dropdownRef}>
      <button
        ref={bellButtonRef}
        type="button"
        className={`notif-bell-btn ${isOpen ? 'notif-bell-btn--active' : ''}`}
        onClick={toggleDropdown}
        aria-label={`Notificaciones${unreadCount > 0 ? ` (${unreadCount} sin leer)` : ''}`}
        aria-expanded={isOpen}
        aria-controls={isOpen ? panelId : undefined}
        aria-haspopup="dialog"
      >
        <IconBell size={18} />
        {unreadCount > 0 && (
          <span className="notif-bell-badge" aria-hidden="true">
            {unreadCount > 9 ? '9+' : unreadCount}
          </span>
        )}
      </button>

      {isOpen && (
        <>
          <div
            className="notif-backdrop"
            aria-hidden="true"
            onClick={() => closePanel(false)}
          />
          <div
            id={panelId}
            className="notif-dropdown"
            role="dialog"
            aria-labelledby={headingId}
          >
            <div className="notif-dropdown__sheet-handle" aria-hidden="true" />

            <div className="notif-dropdown__header">
              <h2 id={headingId} className="notif-dropdown__title">
                Notificaciones
              </h2>
            </div>

            <div className="notif-dropdown__controls">
              <div
                className="notif-dropdown__filters"
                role="tablist"
                aria-label="Filtrar notificaciones"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={filter === 'all'}
                  className={`notif-filter-tab ${filter === 'all' ? 'notif-filter-tab--active' : ''}`}
                  onClick={() => { if (filter !== 'all') { setNotifications([]); setHasMore(false); setFilter('all'); } }}
                >
                  Todas
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={filter === 'unread'}
                  className={`notif-filter-tab ${filter === 'unread' ? 'notif-filter-tab--active' : ''}`}
                  onClick={() => { if (filter !== 'unread') { setNotifications([]); setHasMore(false); setFilter('unread'); } }}
                >
                  <span>Sin leer</span>
                  {unreadCount > 0 && (
                    <span className="notif-filter-tab__count">{unreadCount}</span>
                  )}
                </button>
              </div>

              {unreadCount > 0 && !hasError && (
                <button
                  type="button"
                  className="notif-dropdown__mark-all-btn"
                  onClick={handleMarkAllAsRead}
                >
                  <IconCheck size={14} />
                  <span>Marcar todas como leídas</span>
                </button>
              )}
            </div>

            {loading && notifications.length > 0 && (
              <div className="notif-dropdown__loading-bar" aria-hidden="true" />
            )}

            <div className="notif-dropdown__list">
              {hasError ? (
                <div className="notif-dropdown__error">
                  <IconAlertTriangle size={28} className="notif-dropdown__error-icon" />
                  <p className="notif-dropdown__error-title">
                    No se pudieron cargar las notificaciones
                  </p>
                  <p className="notif-dropdown__error-subtitle">
                    Ocurrió un problema de conexión al consultar tus avisos.
                  </p>
                  <button
                    type="button"
                    className="notif-dropdown__retry-btn"
                    onClick={() => void fetchNotifications()}
                  >
                    Reintentar
                  </button>
                </div>
              ) : loading && notifications.length === 0 ? (
                <div className="notif-dropdown__empty" role="status"><p>Consultando notificaciones…</p></div>
              ) : notifications.length === 0 ? (
                <div className="notif-dropdown__empty">
                  <IconBell size={26} className="notif-dropdown__empty-icon" />
                  <p className="notif-dropdown__empty-title">
                    Todavía no tienes notificaciones
                  </p>
                  <p className="notif-dropdown__empty-subtitle">
                    Cuando haya novedades en tus turnos o solicitudes, aparecerán aquí.
                  </p>
                </div>
              ) : visibleNotifications.length === 0 ? (
                <div className="notif-dropdown__empty">
                  <IconCheck size={26} className="notif-dropdown__empty-icon" />
                  <p className="notif-dropdown__empty-title">Estás al día</p>
                  <p className="notif-dropdown__empty-subtitle">
                    No tienes notificaciones sin leer en este momento.
                  </p>
                </div>
              ) : (
                visibleNotifications.map((notif) => {
                  const { icon, toneClass } = getEventIconAndTone(notif.type);
                  const shortTitle = getNotificationShortTitle(notif);
                  const summary = getNotificationSummary(notif);
                  const route = getNotificationRoute(notif);
                  const relativeTime = formatRelativeNotificationTime(notif.createdAt);

                  return (
                    <a
                      key={notif.id}
                      href={route}
                      className={`notif-item ${notif.isRead ? 'notif-item--read' : 'notif-item--unread'}`}
                      onClick={(e) => {
                        e.preventDefault();
                        void handleNotificationClick(notif);
                      }}
                    >
                      <span className={`notif-item__icon ${toneClass}`} aria-hidden="true">
                        {icon}
                      </span>

                      <div className="notif-item__content">
                        <div className="notif-item__top">
                          <span className="notif-item__title">{shortTitle}</span>
                          <span className="notif-item__meta">
                            {relativeTime && (
                              <span className="notif-item__time">{relativeTime}</span>
                            )}
                            {!notif.isRead && (
                              <>
                                <span className="notif-item__dot" aria-hidden="true" />
                                <span className="sr-only">Sin leer</span>
                              </>
                            )}
                          </span>
                        </div>

                        {summary && <p className="notif-item__message">{summary}</p>}
                      </div>

                      <span className="notif-item__chevron" aria-hidden="true">
                        <IconChevronDown size={15} />
                      </span>
                    </a>
                  );
                })
              )}
              {!hasError && hasMore && <button type="button" className="notif-dropdown__more" disabled={loadingMore || loading} onClick={() => void fetchNotifications(page + 1)}>{loadingMore ? 'Cargando…' : 'Ver más notificaciones'}</button>}
            </div>
          </div>
        </>
      )}
    </div>
  );
}
