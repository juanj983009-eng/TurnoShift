import type { NotificationItem, NotificationType } from '../../types/notification';

export type NotificationFilter = 'all' | 'unread';

const GENERIC_REPETITIVE_MESSAGES = new Set([
  'un colaborador se ha postulado a una oferta de turno abierto disponible para revisión.',
  'un colaborador se ha postulado a una oferta de turno abierto.',
]);

function normalizeForComparison(value: string): string {
  return value
    .trim()
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[.,:;!?¡¿()]/g, '')
    .replace(/\s+/g, ' ');
}

/**
 * Resume el cuerpo del aviso con datos que distingan cada evento (colaborador,
 * puesto o fecha). Si esos datos faltan y el texto solo repite el título, retorna null.
 */
export function getNotificationSummary(notif: NotificationItem): string | null {
  if (notif.type === 'SOLICITUD_AUSENCIA_CREADA' && notif.absenceSummary) return notif.absenceSummary;
  if (notif.type === 'POSTULACION_TURNO_ABIERTO_CREADA') {
    const parts = [
      notif.employeeName?.trim(),
      notif.positionName?.trim(),
      formatShiftDateHint(notif.shiftDate ?? notif.shiftStartsAt),
    ].filter((part): part is string => Boolean(part));

    if (parts.length > 0) {
      return parts.join(' · ');
    }
  }

  const rawMsg = notif.message?.trim() ?? '';
  if (!rawMsg) return null;
  if (GENERIC_REPETITIVE_MESSAGES.has(rawMsg.toLowerCase())) return null;

  const shortTitle = getNotificationShortTitle(notif);
  const normMsg = normalizeForComparison(rawMsg);
  const normTitle = normalizeForComparison(notif.title?.trim() || shortTitle);
  const normShort = normalizeForComparison(shortTitle);

  if (normMsg === normTitle || normMsg === normShort) {
    return null;
  }

  return rawMsg;
}

/**
 * Resuelve la ruta de navegación al hacer clic en una notificación.
 */
export function getNotificationRoute(notif: NotificationItem): string {
  switch (notif.type) {
    case 'INTERCAMBIO_ACEPTADO_COMPANERO':
      return '/app/intercambios';
    case 'SOLICITUD_AUSENCIA_CREADA':
      return notif.referenceId?.trim() ? `/app/ausencias?requestId=${encodeURIComponent(notif.referenceId.trim())}` : '/app/ausencias';
    case 'POSTULACION_TURNO_ABIERTO_CREADA': {
      const offerTargetId =
        notif.offerId?.trim() || notif.openShiftId?.trim() || notif.referenceId?.trim();
      return offerTargetId
        ? `/app/turnos-abiertos?offerId=${encodeURIComponent(offerTargetId)}`
        : '/app/turnos-abiertos';
    }
    case 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA':
      return '/app/asistencia?tab=solicitudes';
    case 'INTERCAMBIO_SOLICITADO':
      return '/app/mi-horario';
    default:
      return notif.weekStart ? `/app/mi-horario?weekStart=${notif.weekStart}` : '/app/inicio';
  }
}

/**
 * Devuelve la etiqueta de acción corta y clara para cada tipo de notificación.
 */
export function getNotificationActionLabel(type: NotificationType): string {
  switch (type) {
    case 'POSTULACION_TURNO_ABIERTO_CREADA':
      return 'Ver postulación';
    case 'INTERCAMBIO_ACEPTADO_COMPANERO':
      return 'Revisar intercambio';
    case 'INTERCAMBIO_SOLICITADO':
      return 'Ver propuesta';
    case 'SOLICITUD_AUSENCIA_CREADA':
      return 'Revisar ausencia';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA':
      return 'Revisar asistencia';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA':
    case 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA':
      return 'Ver en Asistencia';
    default:
      return 'Ver en Mi horario';
  }
}

/**
 * Devuelve un título breve y fácil de escanear para cada notificación.
 */
export function getNotificationShortTitle(notif: NotificationItem): string {
  switch (notif.type) {
    case 'POSTULACION_TURNO_ABIERTO_CREADA':
      return 'Nueva postulación';
    case 'TURNO_ABIERTO_ADJUDICADO':
      return 'Turno adjudicado';
    case 'HORARIO_PUBLICADO':
      return notif.publicationNumber ? `Horario publicado (v${notif.publicationNumber})` : 'Horario publicado';
    case 'HORARIO_MODIFICADO':
      return 'Horario modificado';
    case 'INTERCAMBIO_SOLICITADO':
      return 'Propuesta de intercambio';
    case 'INTERCAMBIO_ACEPTADO_COMPANERO':
      return 'Intercambio por revisar';
    case 'INTERCAMBIO_APROBADO':
      return 'Intercambio aprobado';
    case 'SOLICITUD_AUSENCIA_CREADA':
      return 'Solicitud de ausencia';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA':
      return 'Revisión de asistencia';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA':
      return 'Corrección revisada';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA':
      return 'Corrección rechazada';
    case 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA':
      return 'Corrección aplicada';
    default:
      return notif.title?.trim() || 'Notificación';
  }
}

function formatShiftDateHint(rawDate: string | null | undefined): string | null {
  if (!rawDate) return null;
  const trimmed = rawDate.trim();
  if (!trimmed) return null;
  const parsed = new Date(trimmed);
  if (Number.isNaN(parsed.getTime())) return trimmed;
  return parsed.toLocaleDateString('es-ES', { day: 'numeric', month: 'short' });
}

export function filterNotifications(
  items: readonly NotificationItem[],
  filter: NotificationFilter
): NotificationItem[] {
  if (filter === 'unread') {
    return items.filter((item) => !item.isRead);
  }
  return [...items];
}

export function markOneNotificationReadState(
  items: readonly NotificationItem[],
  unreadCount: number,
  notificationId: string
): { items: NotificationItem[]; unreadCount: number } {
  let changed = false;
  const nextItems = items.map((item) => {
    if (item.id === notificationId && !item.isRead) {
      changed = true;
      return { ...item, isRead: true };
    }
    return item;
  });

  return {
    items: nextItems,
    unreadCount: changed ? Math.max(0, unreadCount - 1) : unreadCount,
  };
}

export function markAllNotificationsReadState(
  items: readonly NotificationItem[]
): { items: NotificationItem[]; unreadCount: number } {
  return {
    items: items.map((item) => (item.isRead ? item : { ...item, isRead: true })),
    unreadCount: 0,
  };
}

export function formatRelativeNotificationTime(isoString: string): string {
  try {
    const date = new Date(isoString);
    if (Number.isNaN(date.getTime())) return '';
    const diffMs = Date.now() - date.getTime();
    const diffMins = Math.floor(diffMs / 60000);
    const diffHours = Math.floor(diffMins / 60);

    if (diffMins < 1) return 'Ahora';
    if (diffMins < 60) return `Hace ${diffMins} min`;
    if (diffHours < 24) return `Hace ${diffHours} h`;
    return date.toLocaleDateString('es-ES', { day: 'numeric', month: 'short' });
  } catch {
    return '';
  }
}
