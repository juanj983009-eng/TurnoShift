import { SuccessNotice } from '../../components/common/SuccessNotice';
/**
 * TurnoShift — Planning Templates Management Section
 * Consulta y administración de plantillas de planificación guardadas por sede.
 */

import { useState, useEffect, useCallback, useRef } from 'react';
import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { organizationApi } from '../../api/organizationApi';
import { scheduleApi } from '../../api/scheduleApi';
import type { SiteResponse } from '../../types/organization';
import type {
  PlanningTemplateHeaderResponse,
  PlanningTemplateDetailResponse,
  PlanningTemplateShiftResponse
} from '../../types/schedule';
import { ApiProblemError } from '../../types/api';
import {
  IconBookmark,
  IconRefresh,
  IconClose,
  IconAlertTriangle,
  IconLock
} from '../../components/common/Icons';
import './PlanningTemplatesSection.css';

interface PlanningTemplatesSectionProps {
  isAdmin: boolean;
}

interface TemplateListItem extends PlanningTemplateHeaderResponse {
  siteName: string;
}

const DAY_LABELS = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];

function formatDayOffset(offset: number): string {
  return DAY_LABELS[offset] ?? `Día ${offset + 1}`;
}

function formatShortTime(timeStr: string): string {
  return timeStr.slice(0, 5);
}

function formatDate(iso: string): string {
  try {
    return new Date(iso).toLocaleDateString('es-PE', {
      year: 'numeric',
      month: 'short',
      day: 'numeric'
    });
  } catch {
    return iso;
  }
}

export function prepareTemplateShifts(shifts: PlanningTemplateShiftResponse[]): {
  shifts: PlanningTemplateShiftResponse[];
  hasPositions: boolean;
  hasEmployees: boolean;
} {
  const sorted = [...shifts].sort((a, b) => {
    if (a.startDayOffset !== b.startDayOffset) {
      return a.startDayOffset - b.startDayOffset;
    }
    return a.startTime.localeCompare(b.startTime);
  });
  const hasPositions = sorted.some((s) => Boolean(s.positionNameSnapshot?.trim()));
  const hasEmployees = sorted.some((s) => Boolean(s.employeeNameSnapshot?.trim()));
  return { shifts: sorted, hasPositions, hasEmployees };
}

export default function PlanningTemplatesSection({ isAdmin }: PlanningTemplatesSectionProps) {
  const [listOpen, setListOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(1);
  const [templates, setTemplates] = useState<TemplateListItem[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<{ message: string; isForbidden: boolean } | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Estado del modal de detalle
  const [detailTemplate, setDetailTemplate] = useState<PlanningTemplateDetailResponse | null>(null);
  const [detailSiteName, setDetailSiteName] = useState<string>('');
  const [detailTitleFallback, setDetailTitleFallback] = useState<string>('');
  const [activeDetailId, setActiveDetailId] = useState<string | null>(null);
  const [isLoadingDetail, setIsLoadingDetail] = useState<boolean>(false);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const detailTriggerRefs = useRef<Record<string, HTMLButtonElement | null>>({});

  const loadTemplates = useCallback(async () => {
    if (!isAdmin) return;
    setIsLoading(true);
    setLoadError(null);
    try {
      const sites: SiteResponse[] = await organizationApi.listSites();
      const siteMap = new Map(sites.map((s) => [s.id, s.name]));

      const perSiteResults = await Promise.allSettled(
        sites.map((site) => scheduleApi.getPlanningTemplates(site.id))
      );

      const collected: TemplateListItem[] = [];
      let firstError: unknown = null;
      let anySucceeded = sites.length === 0;

      for (const res of perSiteResults) {
        if (res.status === 'fulfilled') {
          anySucceeded = true;
          for (const tpl of res.value) {
            collected.push({
              ...tpl,
              siteName: siteMap.get(tpl.siteId) ?? 'Sede'
            });
          }
        } else if (!firstError) {
          firstError = res.reason;
        }
      }

      if (!anySucceeded && firstError) {
        throw firstError;
      }

      collected.sort((a, b) => a.name.localeCompare(b.name, 'es'));
      setTemplates(collected);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        const isForbidden = err.status === 403 || err.code === 'ACCESS_DENIED';
        setLoadError({
          isForbidden,
          message: isForbidden
            ? err.detail || 'No tienes permiso para consultar las plantillas de planificación.'
            : err.detail || err.title || 'No fue posible cargar las plantillas.'
        });
      } else {
        setLoadError({
          isForbidden: false,
          message: 'No fue posible cargar las plantillas de planificación.'
        });
      }
    } finally {
      setIsLoading(false);
    }
  }, [isAdmin]);

  useEffect(() => {
    void loadTemplates();
  }, [loadTemplates]);

  const handleOpenDetail = async (item: TemplateListItem) => {
    setActiveDetailId(item.id);
    setDetailTitleFallback(item.name);
    setDetailSiteName(item.siteName);
    setDetailTemplate(null);
    setDetailError(null);
    setIsLoadingDetail(true);
    try {
      const detail = await scheduleApi.getPlanningTemplate(item.id);
      setDetailTemplate(detail);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setDetailError(err.detail || err.title || 'No se pudo cargar el detalle de la plantilla.');
      } else {
        setDetailError('No se pudo cargar el detalle de la plantilla.');
      }
    } finally {
      setIsLoadingDetail(false);
    }
  };

  const handleCloseDetail = useCallback(() => {
    const triggerId = activeDetailId;
    setActiveDetailId(null);
    setDetailTemplate(null);
    setDetailError(null);
    setIsLoadingDetail(false);
    if (triggerId) {
      requestAnimationFrame(() => detailTriggerRefs.current[triggerId]?.focus());
    }
  }, [activeDetailId]);

  const handleDelete = async (item: TemplateListItem) => {
    if (!window.confirm(`¿Deseas eliminar la plantilla '${item.name}'? Esta acción no se puede deshacer.`)) {
      return;
    }
    setDeletingId(item.id);
    setActionError(null);
    setSuccessMessage(null);
    try {
      await scheduleApi.deletePlanningTemplate(item.id);
      setSuccessMessage(`Plantilla '${item.name}' eliminada.`);
      await loadTemplates();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setActionError(err.detail || err.title || 'No fue posible eliminar la plantilla.');
      } else {
        setActionError('No fue posible eliminar la plantilla.');
      }
    } finally {
      setDeletingId(null);
    }
  };

  const filtered = templates.filter((item) => [item.name, item.siteName, item.description ?? ''].some((value) => value.toLocaleLowerCase('es').includes(query.trim().toLocaleLowerCase('es'))));
  const pageCount = Math.max(1, Math.ceil(filtered.length / 8));
  const currentPage = Math.min(page, pageCount);
  const visibleTemplates = filtered.slice((currentPage - 1) * 8, currentPage * 8);

  if (!isAdmin) {
    return null;
  }

  return (
    <section className="planning-templates-section" aria-labelledby="planning-templates-title">
      <div className="planning-templates-section__header">
        <div className="planning-templates-section__title-group">
          <div className="planning-templates-section__icon-box" aria-hidden="true">
            <IconBookmark size={20} />
          </div>
          <div>
            <h2 id="planning-templates-title" className="planning-templates-section__title">
              Plantillas de planificación
            </h2>
            <p className="planning-templates-section__subtitle">
              Estructuras semanales guardadas desde Planificación.
            </p>
          </div>
        </div>
      </div>

      <div className="planning-templates-summary">
        <span>{isLoading ? 'Cargando plantillas…' : loadError ? 'No se pudieron cargar las plantillas' : <>{templates.length} {templates.length === 1 ? 'plantilla guardada' : 'plantillas guardadas'}</>}</span>
        <button type="button" className="break-types-btn-action planning-templates-open" onClick={() => { setQuery(''); setPage(1); setListOpen(true); }}>Ver plantillas</button>
      </div>
      {listOpen && !activeDetailId && (
        <ModalBackdrop tone="violet" className="planning-template-modal-overlay" onClose={() => setListOpen(false)} onClick={(e) => { if (e.target === e.currentTarget) setListOpen(false); }}>
          <div className="planning-template-modal planning-template-list-modal" role="dialog" aria-modal="true" aria-labelledby="planning-template-list-title">
            <div className="planning-template-modal__header">
              <div className="modal-header__heading"><ModalHeaderIcon><IconBookmark size={18} /></ModalHeaderIcon><div className="planning-template-modal__title-group"><h3 id="planning-template-list-title">Plantillas de planificación</h3><p className="planning-template-modal__subtitle">Tus horarios guardados, listos para volver a usar.</p></div></div>
              <button type="button" className="break-types-btn-action planning-template-modal__close" onClick={() => setListOpen(false)} aria-label="Cerrar plantillas" autoFocus><IconClose size={16} /></button>
            </div>
            <div className="planning-template-modal__body">
      {actionError && (
        <div className="planning-templates-banner planning-templates-banner--error" role="alert">
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
            <IconAlertTriangle size={16} />
            <span>{actionError}</span>
          </span>
          <button
            type="button"
            className="break-types-btn-action"
            onClick={() => setActionError(null)}
            aria-label="Cerrar mensaje de error"
          >
            <IconClose size={14} />
          </button>
        </div>
      )}

      <SuccessNotice message={successMessage} onDismiss={() => setSuccessMessage(null)} />

      {isLoading ? (
        <p className="config-field__helper" aria-busy="true">
          Cargando plantillas de planificación...
        </p>
      ) : loadError ? (
        <div className="planning-templates-banner planning-templates-banner--error" role="alert">
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
            {loadError.isForbidden ? <IconLock size={16} /> : <IconAlertTriangle size={16} />}
            <span>{loadError.message}</span>
          </span>
          {!loadError.isForbidden && (
            <button
              type="button"
              className="break-types-btn-action"
              onClick={() => void loadTemplates()}
              aria-label="Reintentar carga de plantillas"
            >
              <IconRefresh size={14} /> Reintentar
            </button>
          )}
        </div>
      ) : templates.length === 0 ? (
        <div className="settings-catalog__empty">
          <IconBookmark size={16} aria-hidden="true" />
          <span>Aún no hay plantillas de planificación guardadas.</span>
        </div>
      ) : (
        <>
        <div className="planning-templates-toolbar">
          <div><span className="planning-templates-eyebrow">BIBLIOTECA SEMANAL</span><p>{filtered.length} {filtered.length === 1 ? 'plantilla disponible' : 'plantillas disponibles'}</p></div>
          <label className="planning-templates-search"><span className="planning-templates-search__label">Buscar plantilla</span><span className="planning-templates-search__field"><svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8"><circle cx="11" cy="11" r="7"/><path d="m16 16 4 4"/></svg><input type="search" value={query} onChange={(e) => { setQuery(e.target.value); setPage(1); }} placeholder="Buscar por nombre o sede" /></span></label>
        </div>
        {filtered.length === 0 ? <p className="settings-catalog__empty">No hay plantillas que coincidan con la búsqueda.</p> : <>
        <div className="planning-templates-table-wrapper">
          <table className="planning-templates-table">
            <thead>
              <tr>
                <th scope="col">Plantilla</th>
                <th scope="col">Alcance</th>
                <th scope="col">Turnos</th>
                <th scope="col" style={{ textAlign: 'right' }}>Acciones</th>
              </tr>
            </thead>
            <tbody>
              {visibleTemplates.map((tpl) => (
                <tr key={tpl.id}>
                  <th scope="row" className="settings-catalog__identity">
                    <div className="planning-template-identity"><span className="planning-template-identity__icon" aria-hidden="true"><IconBookmark size={17} /></span><div><strong>{tpl.name}</strong>
                    {tpl.description && (
                      <div className="planning-templates-desc">{tpl.description}</div>
                    )}</div></div>
                  </th>
                  <td>
                    <span className="planning-template-badge--site">
                      Sede: {tpl.siteName}
                    </span>
                  </td>
                  <td>
                    <span className="planning-templates-count">
                      {tpl.shiftCount} {tpl.shiftCount === 1 ? 'turno' : 'turnos'}
                    </span>
                  </td>
                  <td style={{ textAlign: 'right' }}>
                    <div className="settings-catalog__actions">
                      <button
                        ref={(el) => {
                          detailTriggerRefs.current[tpl.id] = el;
                        }}
                        type="button"
                        className="break-types-btn-action planning-template-detail-btn"
                        onClick={() => void handleOpenDetail(tpl)}
                        aria-label={`Consultar plantilla ${tpl.name}`}
                      >
                        Ver detalle
                      </button>
                      <button
                        type="button"
                        className="break-types-btn-action planning-template-delete-btn"
                        disabled={deletingId === tpl.id}
                        onClick={() => void handleDelete(tpl)}
                        aria-label={`Eliminar plantilla ${tpl.name}`}
                      >
                        <IconClose size={14} />
                        {deletingId === tpl.id ? 'Eliminando...' : 'Eliminar'}
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pageCount > 1 && <div className="planning-templates-pagination"><button type="button" className="break-types-btn-action" disabled={currentPage === 1} onClick={() => setPage(currentPage - 1)}>Anterior</button><span>Página {currentPage} de {pageCount}</span><button type="button" className="break-types-btn-action" disabled={currentPage === pageCount} onClick={() => setPage(currentPage + 1)}>Siguiente</button></div>}
        </>}
        </>
      )}

            </div>
            <div className="planning-template-list-footer"><span>Las plantillas se crean desde Planificación.</span><button type="button" className="break-types-btn-action" onClick={() => setListOpen(false)}>Cerrar</button></div>
          </div>
        </ModalBackdrop>
      )}

      {(isLoadingDetail || detailTemplate || detailError) && (() => {
        const prepared = detailTemplate ? prepareTemplateShifts(detailTemplate.shifts) : null;
        return (
          <ModalBackdrop
            tone="blue"
            className="planning-template-modal-overlay"
            onClose={handleCloseDetail}
            onClick={(e) => {
              if (e.target === e.currentTarget) handleCloseDetail();
            }}
          >
            <div
              className="planning-template-modal"
              role="dialog"
              aria-modal="true"
              aria-labelledby="planning-template-modal-title"
            >
              <div className="planning-template-modal__header">
                <div className="modal-header__heading">
                  <ModalHeaderIcon>
                    <IconBookmark size={18} />
                  </ModalHeaderIcon>
                  <div className="planning-template-modal__title-group">
                    <h3 id="planning-template-modal-title">
                      {detailTemplate ? detailTemplate.name : detailTitleFallback || 'Detalle de plantilla'}
                    </h3>
                    <p className="planning-template-modal__subtitle">
                      {detailSiteName ? `Sede: ${detailSiteName}` : 'Toda la organización'}
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  className="break-types-btn-action planning-template-modal__close"
                  onClick={handleCloseDetail}
                  aria-label="Cerrar detalle de plantilla"
                  autoFocus
                >
                  <IconClose size={16} />
                </button>
              </div>

              <div className="planning-template-modal__body">
                {isLoadingDetail ? (
                  <p className="config-field__helper" aria-busy="true">Cargando turnos de la plantilla...</p>
                ) : detailError ? (
                  <div className="planning-templates-banner planning-templates-banner--error" role="alert">
                    <span>{detailError}</span>
                  </div>
                ) : detailTemplate && prepared ? (
                  <>
                    <div className="planning-template-modal__summary">
                      <div className="planning-template-modal__meta">
                        <span>
                          <strong>{detailTemplate.shiftCount}</strong>{' '}
                          {detailTemplate.shiftCount === 1 ? 'turno' : 'turnos'}
                        </span>
                        <span aria-hidden="true">·</span>
                        <span>Creada el {formatDate(detailTemplate.createdAt)}</span>
                      </div>
                      {detailTemplate.description && (
                        <p className="planning-template-modal__description">{detailTemplate.description}</p>
                      )}
                    </div>

                    {prepared.shifts.length === 0 ? (
                      <p className="config-field__helper">Esta plantilla no tiene turnos registrados.</p>
                    ) : (
                      <div className="planning-template-shifts-wrapper">
                        <table className="planning-template-shifts-table">
                          <thead>
                            <tr>
                              <th scope="col">Día</th>
                              <th scope="col" className="planning-template-shifts-col-time">Horario</th>
                              {prepared.hasPositions && <th scope="col">Puesto</th>}
                              {prepared.hasEmployees && <th scope="col">Colaborador</th>}
                            </tr>
                          </thead>
                          <tbody>
                            {prepared.shifts.map((shift) => {
                              const posName = shift.positionNameSnapshot?.trim() || '—';
                              const empName = shift.employeeNameSnapshot?.trim() || '—';
                              return (
                                <tr key={shift.id}>
                                  <td data-label="Día" className="planning-template-shifts-day">
                                    {formatDayOffset(shift.startDayOffset)}
                                  </td>
                                  <td data-label="Horario" className="planning-template-shifts-time">
                                    {formatShortTime(shift.startTime)} – {formatShortTime(shift.endTime)}
                                  </td>
                                  {prepared.hasPositions && (
                                    <td data-label="Puesto" className={posName === '—' ? 'planning-template-shifts-missing' : undefined}>
                                      {posName}
                                    </td>
                                  )}
                                  {prepared.hasEmployees && (
                                    <td data-label="Colaborador" className={empName === '—' ? 'planning-template-shifts-missing' : undefined}>
                                      {empName}
                                    </td>
                                  )}
                                </tr>
                              );
                            })}
                          </tbody>
                        </table>
                      </div>
                    )}
                  </>
                ) : null}
              </div>
            </div>
          </ModalBackdrop>
        );
      })()}
    </section>
  );
}
