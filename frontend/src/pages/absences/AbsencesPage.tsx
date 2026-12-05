import { SuccessNotice } from '../../components/common/SuccessNotice';
import { useState, useEffect, useCallback, useMemo } from 'react';
import { useAuth } from '../../context/AuthContext';
import { useRouter } from '../../components/routing/Router';
import { absenceApi } from '../../api/absenceApi';
import { ApiProblemError } from '../../types/api';
import type {
  AbsenceRequestResponse,
  AbsenceRequestStatus
} from '../../types/absence';
import { ABSENCE_REASON_LABELS } from '../../types/absence';
import {
  formatAbsencePeriod,
  formatAbsenceRequestedDate,
  getAbsenceStatusBadge
} from '../../utils/absenceUtils';
import {
  IconPlus,
  IconCalendar,
  IconRefresh,
  IconAlertTriangle,
  IconClose,
  IconSearch
} from '../../components/common/Icons';
import { CreateAbsenceModal } from './CreateAbsenceModal';
import { CancelAbsenceModal } from './CancelAbsenceModal';
import { ApproveAbsenceModal } from './ApproveAbsenceModal';
import { RejectAbsenceModal } from './RejectAbsenceModal';
import { VacationBalanceWidget } from '../../components/vacation/VacationBalanceWidget';
import absenceArt from '../../assets/illustrations/headers-3d/absences.png';
import './Absences.css';

export default function AbsencesPage() {
  const { session } = useAuth();
  const { currentPath, navigate } = useRouter();
  const requestId = new URLSearchParams(currentPath.split('?')[1] || '').get('requestId');
  const role = session?.user?.role;
  const timeZone = session?.organization?.timeZone || 'UTC';

  const isCollaborator = role === 'COLABORADOR';
  const isSupervisorOrAdmin = role === 'ADMINISTRADOR' || role === 'SUPERVISOR';

  // ── Estados de datos ─────────────────────────────────────────────────────
  const [requests, setRequests] = useState<AbsenceRequestResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Filtros
  const [statusFilter, setStatusFilter] = useState<AbsenceRequestStatus | 'ALL'>('ALL');
  const [searchEmployee, setSearchEmployee] = useState<string>('');

  // Notificaciones / Feedback
  const [feedback, setFeedback] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);

  // Trigger para recargar el saldo de vacaciones tras crear o cancelar solicitudes
  const [vacationRefreshKey, setVacationRefreshKey] = useState<number>(0);

  // Modales
  const [isCreateModalOpen, setIsCreateModalOpen] = useState<boolean>(false);
  const [cancelTarget, setCancelTarget] = useState<AbsenceRequestResponse | null>(null);
  const [approveTarget, setApproveTarget] = useState<AbsenceRequestResponse | null>(null);
  const [rejectTarget, setRejectTarget] = useState<AbsenceRequestResponse | null>(null);

  // ── Cargar solicitudes ───────────────────────────────────────────────────
  const fetchRequests = useCallback(async () => {
    setIsLoading(true);
    setErrorMsg(null);

    try {
      if (isCollaborator) {
        const data = await absenceApi.getMyAbsenceRequests();
        setRequests(data);
      } else if (isSupervisorOrAdmin) {
        const data = await absenceApi.getOrganizationAbsenceRequests();
        setRequests(data);
      }
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setErrorMsg(err.detail || `Error (${err.code}): No se pudieron cargar las solicitudes.`);
      } else {
        setErrorMsg('Error de conexión al cargar las solicitudes de ausencia.');
      }
    } finally {
      setIsLoading(false);
    }
  }, [isCollaborator, isSupervisorOrAdmin]);

  useEffect(() => {
    fetchRequests();
  }, [fetchRequests]);

  useEffect(() => {
    if (!requestId || isLoading || errorMsg) return;
    const timer = window.setTimeout(() => document.getElementById('absence-request-' + requestId)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 100);
    return () => window.clearTimeout(timer);
  }, [requestId, isLoading, errorMsg, requests]);

  useEffect(() => {
    if (requestId) { setStatusFilter('ALL'); setSearchEmployee(''); }
  }, [requestId]);

  // Contadores por estado
  const counts = useMemo(() => {
    return {
      ALL: requests.length,
      PENDIENTE: requests.filter((r) => r.status === 'PENDIENTE').length,
      APROBADA: requests.filter((r) => r.status === 'APROBADA').length,
      RECHAZADA: requests.filter((r) => r.status === 'RECHAZADA').length,
      CANCELADA: requests.filter((r) => r.status === 'CANCELADA').length
    };
  }, [requests]);

  // Filtrado en memoria
  const filteredRequests = useMemo(() => {
    return requests.filter((r) => {
      if (statusFilter !== 'ALL' && r.status !== statusFilter) {
        return false;
      }
      if (searchEmployee.trim()) {
        const q = searchEmployee.trim().toLowerCase();
        const name = (r.employeeDisplayName || '').toLowerCase();
        const code = (r.employeeCode || '').toLowerCase();
        const explanation = (r.explanation || '').toLowerCase();
        if (!name.includes(q) && !code.includes(q) && !explanation.includes(q)) {
          return false;
        }
      }
      return true;
    });
  }, [requests, statusFilter, searchEmployee]);

  // ── Callbacks de modales ──────────────────────────────────────────────────
  const handleRequestCreated = (created: AbsenceRequestResponse) => {
    setRequests((prev) => [created, ...prev]);
    setIsCreateModalOpen(false);
    setVacationRefreshKey((k) => k + 1);
    setFeedback({
      type: 'success',
      message: 'Solicitud de ausencia registrada exitosamente.'
    });
  };

  const handleRequestCancelled = (cancelled: AbsenceRequestResponse) => {
    setRequests((prev) => prev.map((r) => (r.id === cancelled.id ? cancelled : r)));
    setVacationRefreshKey((k) => k + 1);
    setFeedback({
      type: 'success',
      message: 'Solicitud de ausencia retirada exitosamente.'
    });
  };

  const handleRequestApproved = (approved: AbsenceRequestResponse) => {
    setRequests((prev) => prev.map((r) => (r.id === approved.id ? approved : r)));
    setVacationRefreshKey((k) => k + 1);
    setFeedback({
      type: 'success',
      message: 'Solicitud aprobada e indisponibilidad oficial generada exitosamente.'
    });
  };

  const handleRequestRejected = (rejected: AbsenceRequestResponse) => {
    setRequests((prev) => prev.map((r) => (r.id === rejected.id ? rejected : r)));
    setVacationRefreshKey((k) => k + 1);
    setFeedback({
      type: 'success',
      message: 'Solicitud de ausencia rechazada exitosamente.'
    });
  };

  return (
    <div className="absences-page">
      {/* ── Encabezado Institucional ────────────────────────────────────────── */}
      <header className="absences__header">
        <img
          src={absenceArt}
          alt=""
          className="absences__header-art page-header-art"
          aria-hidden="true"
        />
        <div className="absences__header-content">
          <span className="absences__eyebrow">
            {isCollaborator ? 'OPERACIONES • PORTAL DEL COLABORADOR' : 'OPERACIONES • GESTIÓN DE AUSENCIAS'}
          </span>
          <h1 className="absences__title">
            {isCollaborator ? 'Mis ausencias' : 'Solicitudes de ausencia'}
          </h1>
          <p className="absences__subtitle">
            {isCollaborator
              ? `Solicita períodos de descanso o permisos y consulta el estado de tus solicitudes. Horarios en ${timeZone}.`
              : `Revisa, aprueba o rechaza solicitudes de ausencia respetando los turnos y compromisos publicados. Horarios en ${timeZone}.`}
          </p>
        </div>

        <div className="absences__header-actions">
          {isCollaborator && (
            <button
              type="button"
              className="absences-btn absences-btn--primary"
              onClick={() => setIsCreateModalOpen(true)}
            >
              <IconPlus size={16} />
              <span>Solicitar ausencia</span>
            </button>
          )}

          <button
            type="button"
            className="absences-btn absences-btn--secondary"
            onClick={fetchRequests}
            disabled={isLoading}
            aria-label="Actualizar solicitudes de ausencia"
            title="Actualizar solicitudes"
          >
            <IconRefresh size={16} className={isLoading ? 'absences-btn__spinner--active' : ''} />
            <span>Actualizar</span>
          </button>
        </div>
      </header>

      {/* ── Banner de Feedback ──────────────────────────────────────────────── */}
      {feedback?.type === 'success' ? (
        <SuccessNotice message={feedback.message} onDismiss={() => setFeedback(null)} />
      ) : feedback && (
        <div
          className={`absences-feedback absences-feedback--${feedback.type}`}
          role="status"
        >
          <span>{feedback.message}</span>
          <button
            type="button"
            style={{ background: 'transparent', border: 'none', cursor: 'pointer', color: 'inherit' }}
            onClick={() => setFeedback(null)}
            aria-label="Cerrar aviso"
          >
            <IconClose size={16} />
          </button>
        </div>
      )}

      {/* ── Banner de Error de Carga ────────────────────────────────────────── */}
      {errorMsg && (
        <div className="alert-banner alert-banner--error" role="alert">
          <IconAlertTriangle size={18} />
          <span>{errorMsg}</span>
        </div>
      )}

      {requestId && !isLoading && !errorMsg && (
        <div className="absence-notification-target" role="status">
          <span>{requests.some(request => request.id.toLowerCase() === requestId.toLowerCase()) ? 'Solicitud de la notificación resaltada.' : 'No se encontró la solicitud; puede que ya no esté disponible para tu cuenta.'}</span>
          <button type="button" className="absences-btn absences-btn--secondary" onClick={() => navigate('/app/ausencias', { replace: true })}>Ver todas</button>
        </div>
      )}

      {/* ── Saldo Personal de Vacaciones (Colaborador) ───────────────────── */}
      {isCollaborator && (
        <VacationBalanceWidget refreshTrigger={vacationRefreshKey} />
      )}

      {/* ── Barra de Herramientas: Filtros y Buscador ──────────────────────── */}
      <nav className="absences-toolbar" aria-label="Filtros y búsqueda de solicitudes de ausencia">
        <div className="absences__filters-bar absences-toolbar__filters" role="group" aria-label="Filtrar por estado">
          <button
            type="button"
            className={`absences__filter-btn ${statusFilter === 'ALL' ? 'absences__filter-btn--active' : ''}`}
            onClick={() => setStatusFilter('ALL')}
            aria-pressed={statusFilter === 'ALL'}
          >
            <span>Todas</span>
            <span className="absences__filter-count absences__filter-count--all">{counts.ALL}</span>
          </button>

          <button
            type="button"
            className={`absences__filter-btn ${statusFilter === 'PENDIENTE' ? 'absences__filter-btn--active' : ''}`}
            onClick={() => setStatusFilter('PENDIENTE')}
            aria-pressed={statusFilter === 'PENDIENTE'}
          >
            <span>Pendientes</span>
            <span className="absences__filter-count absences__filter-count--pending">{counts.PENDIENTE}</span>
          </button>

          <button
            type="button"
            className={`absences__filter-btn ${statusFilter === 'APROBADA' ? 'absences__filter-btn--active' : ''}`}
            onClick={() => setStatusFilter('APROBADA')}
            aria-pressed={statusFilter === 'APROBADA'}
          >
            <span>Aprobadas</span>
            <span className="absences__filter-count absences__filter-count--approved">{counts.APROBADA}</span>
          </button>

          <button
            type="button"
            className={`absences__filter-btn ${statusFilter === 'RECHAZADA' ? 'absences__filter-btn--active' : ''}`}
            onClick={() => setStatusFilter('RECHAZADA')}
            aria-pressed={statusFilter === 'RECHAZADA'}
          >
            <span>Rechazadas</span>
            <span className="absences__filter-count absences__filter-count--rejected">{counts.RECHAZADA}</span>
          </button>

          <button
            type="button"
            className={`absences__filter-btn ${statusFilter === 'CANCELADA' ? 'absences__filter-btn--active' : ''}`}
            onClick={() => setStatusFilter('CANCELADA')}
            aria-pressed={statusFilter === 'CANCELADA'}
          >
            <span>Retiradas</span>
            <span className="absences__filter-count absences__filter-count--cancelled">{counts.CANCELADA}</span>
          </button>
        </div>

        {isSupervisorOrAdmin && (
          <div className="absences-toolbar__search absences-search-wrapper" role="search">
            <IconSearch size={15} className="absences-search-icon" aria-hidden="true" />
            <input
              type="text"
              className="absences__search-input"
              placeholder="Buscar por colaborador o código..."
              value={searchEmployee}
              onChange={(e) => setSearchEmployee(e.target.value)}
              aria-label="Buscar colaborador por nombre o código"
            />
            {searchEmployee && (
              <button
                type="button"
                className="absences-search-clear"
                onClick={() => setSearchEmployee('')}
                aria-label="Limpiar búsqueda"
              >
                <IconClose size={14} />
              </button>
            )}
          </div>
        )}
      </nav>

      {/* ── Lista de Solicitudes y Estados Vacíos ────────────────────────────── */}
      {isLoading ? (
        <div className="absences-empty absences-empty-state" aria-busy="true">
          <div className="absences-empty__icon">
            <IconRefresh size={24} className="absences-btn__spinner--active" />
          </div>
          <p className="absences-empty__title">Cargando solicitudes de ausencia...</p>
          <p className="absences-empty__desc">Consultando registros y estados actualizados desde el servidor.</p>
        </div>
      ) : filteredRequests.length === 0 ? (
        <div className="absences-empty absences-empty-state">
          <div className="absences-empty__icon" aria-hidden="true">
            <IconCalendar size={26} />
          </div>
          <h3 className="absences-empty__title">
            {requests.length === 0
              ? isCollaborator
                ? 'No tienes solicitudes de ausencia registradas'
                : 'No hay solicitudes de ausencia en la organización'
              : 'Ninguna solicitud coincide con los filtros aplicados'}
          </h3>
          <p className="absences-empty__desc">
            {requests.length === 0
              ? isCollaborator
                ? 'Puedes solicitar vacaciones, permisos médicos o días personales haciendo clic en "Solicitar ausencia".'
                : 'Cuando los colaboradores registren solicitudes de vacaciones o permisos, aparecerán aquí para su revisión.'
              : statusFilter !== 'ALL' && searchEmployee.trim()
              ? `No se encontraron solicitudes con estado "${statusFilter.toLowerCase()}" que contengan "${searchEmployee.trim()}".`
              : statusFilter !== 'ALL'
              ? `No se encontraron solicitudes con estado "${statusFilter.toLowerCase()}".`
              : `No se encontraron solicitudes que coincidan con la búsqueda "${searchEmployee.trim()}".`}
          </p>
          {requests.length === 0 && isCollaborator && (
            <button
              type="button"
              className="absences-btn absences-btn--primary absences-empty__action"
              onClick={() => setIsCreateModalOpen(true)}
            >
              <IconPlus size={16} />
              <span>Solicitar ausencia</span>
            </button>
          )}
          {requests.length > 0 && (statusFilter !== 'ALL' || searchEmployee.trim() !== '') && (
            <button
              type="button"
              className="absences-btn absences-btn--secondary absences-empty__action"
              onClick={() => {
                setStatusFilter('ALL');
                setSearchEmployee('');
              }}
            >
              <span>Restablecer filtros</span>
            </button>
          )}
        </div>
      ) : (
        <div className="absences-grid">
          {filteredRequests.map((req) => {
            const badge = getAbsenceStatusBadge(req.status);
            const reasonLabel = ABSENCE_REASON_LABELS[req.reasonCode] || req.reasonCode;
            const periodFormatted = formatAbsencePeriod(req, timeZone);
            const requestedFormatted = formatAbsenceRequestedDate(req.createdAt, timeZone);
            const explanationText = req.explanation?.trim() || '';
            const primaryName = isSupervisorOrAdmin
              ? req.employeeDisplayName || 'Colaborador'
              : req.employeeDisplayName || session?.user?.displayName || reasonLabel;

            return (
              <article key={req.id} id={requestId && req.id.toLowerCase() === requestId.toLowerCase() ? 'absence-request-' + requestId : undefined} className={requestId && req.id.toLowerCase() === requestId.toLowerCase() ? 'absence-card absence-card--notification-target' : 'absence-card'}>
                <div className="absence-card__header">
                  <div className="absence-card__user-info">
                    <span className="absence-card__user-name">{primaryName}</span>
                    <div className="absence-card__meta">
                      {req.employeeCode && (
                        <span className="absence-card__user-code">{req.employeeCode}</span>
                      )}
                      <span className="absence-card__reason-badge">{reasonLabel}</span>
                    </div>
                  </div>
                  <span className={`absence-badge ${badge.className}`}>{badge.label}</span>
                </div>

                <div className="absence-card__dates">
                  <div className="absence-card__date-row">
                    <IconCalendar size={16} className="absence-card__date-icon" aria-hidden="true" />
                    <span className="absence-card__date-text">{periodFormatted}</span>
                  </div>
                  {req.vacationBreakdown && req.vacationBreakdown.length > 0 && (
                    <div className="absence-card__breakdown-row">
                      <span className="absence-card__breakdown-label">Desglose anual:</span>
                      {req.vacationBreakdown.map((b) => (
                        <span key={b.periodYear} className="badge-neutral absence-card__breakdown-pill">
                          {b.periodYear}: <strong>{b.daysRequested} {b.daysRequested === 1 ? 'día' : 'días'}</strong>
                        </span>
                      ))}
                    </div>
                  )}
                </div>

                {explanationText && (
                  <div className="absence-card__explanation">
                    <span className="absence-card__explanation-label">Motivo</span>
                    <p className="absence-card__explanation-text">{explanationText}</p>
                  </div>
                )}

                {/* Info de revisión */}
                {(req.status === 'APROBADA' || req.status === 'RECHAZADA') && req.reviewComment && (
                  <div className="absence-card__review-box">
                    <span>Nota del revisor:</span>
                    <span className="absence-card__review-comment">"{req.reviewComment}"</span>
                  </div>
                )}

                <div className="absence-card__footer">
                  <span className="absence-card__time-info">
                    Solicitado el {requestedFormatted}
                  </span>

                  <div className="absence-card__actions">
                    {/* Acción del colaborador: retirar si está pendiente */}
                    {isCollaborator && req.status === 'PENDIENTE' && (
                      <button
                        type="button"
                        className="absence-card-btn absence-card-btn--cancel"
                        onClick={() => setCancelTarget(req)}
                      >
                        Retirar
                      </button>
                    )}

                    {/* Acciones de supervisor/admin: aprobar o rechazar si está pendiente */}
                    {isSupervisorOrAdmin && req.status === 'PENDIENTE' && (
                      <>
                        <button
                          type="button"
                          className="absence-card-btn absence-card-btn--reject"
                          onClick={() => setRejectTarget(req)}
                        >
                          Rechazar
                        </button>
                        <button
                          type="button"
                          className="absence-card-btn absence-card-btn--primary"
                          onClick={() => setApproveTarget(req)}
                        >
                          Aprobar
                        </button>
                      </>
                    )}
                  </div>
                </div>
              </article>
            );
          })}
        </div>
      )}

      {/* ── Modales ─────────────────────────────────────────────────────────── */}
      {isCreateModalOpen && (
        <CreateAbsenceModal
          isOpen={isCreateModalOpen}
          onClose={() => setIsCreateModalOpen(false)}
          onCreated={handleRequestCreated}
          timeZone={timeZone}
        />
      )}

      {cancelTarget && (
        <CancelAbsenceModal
          isOpen={Boolean(cancelTarget)}
          onClose={() => setCancelTarget(null)}
          request={cancelTarget}
          timeZone={timeZone}
          onCancelled={handleRequestCancelled}
        />
      )}

      {approveTarget && (
        <ApproveAbsenceModal
          isOpen={Boolean(approveTarget)}
          onClose={() => setApproveTarget(null)}
          request={approveTarget}
          timeZone={timeZone}
          onApproved={handleRequestApproved}
        />
      )}

      {rejectTarget && (
        <RejectAbsenceModal
          isOpen={Boolean(rejectTarget)}
          onClose={() => setRejectTarget(null)}
          request={rejectTarget}
          timeZone={timeZone}
          onRejected={handleRequestRejected}
        />
      )}
    </div>
  );
}
