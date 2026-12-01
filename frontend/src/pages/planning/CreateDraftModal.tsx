import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import type { SchedulePublicationResponse, PlanningTemplateHeaderResponse, PlanningTemplateDetailResponse } from '../../types/schedule';
import { scheduleApi } from '../../api/scheduleApi';
import { addDays, formatWeekRangeReadable } from '../../utils/dateUtils';
import {
  IconClose,
  IconCalendar,
  IconCopy,
  IconBookmark,
  IconHistory,
  IconPlus
} from '../../components/common/Icons';
import './CreateDraftModal.css';

export interface CreateDraftOptions {
  readonly initializeFromCurrentPublication: boolean;
  readonly copyFromPreviousWeek: boolean;
  readonly expectedSourcePublicationId?: string;
  readonly templateId?: string;
}

interface CreateDraftModalProps {
  readonly weekStart: string;
  readonly siteId: string;
  readonly siteName?: string;
  readonly currentPublication: SchedulePublicationResponse | null;
  readonly timeZone?: string;
  readonly isOpen: boolean;
  readonly isSubmitting: boolean;
  readonly onClose: () => void;
  readonly onConfirm: (options: CreateDraftOptions) => Promise<void>;
}

export type DraftOriginType = 'EMPTY' | 'CURRENT_WEEK' | 'PREVIOUS_WEEK' | 'TEMPLATE';

export function getCreateDraftButtonDisabled(params: {
  isSubmitting: boolean;
  draftOrigin: DraftOriginType;
  currentPublication: SchedulePublicationResponse | null;
  previousPublication: SchedulePublicationResponse | null;
  isLoadingPrev: boolean;
  isLoadingTemplates: boolean;
  templatesCount: number;
  selectedTemplateId: string;
}): boolean {
  const {
    isSubmitting,
    draftOrigin,
    currentPublication,
    previousPublication,
    isLoadingPrev,
    isLoadingTemplates,
    templatesCount,
    selectedTemplateId
  } = params;

  return (
    isSubmitting ||
    (draftOrigin === 'PREVIOUS_WEEK' && (isLoadingPrev || !previousPublication || !previousPublication.id)) ||
    (draftOrigin === 'CURRENT_WEEK' && (!currentPublication || !currentPublication.id)) ||
    (draftOrigin === 'TEMPLATE' && (isLoadingTemplates || !selectedTemplateId || templatesCount === 0))
  );
}

export function CreateDraftModal({
  weekStart,
  siteId,
  siteName,
  currentPublication,
  isOpen,
  isSubmitting,
  onClose,
  onConfirm
}: CreateDraftModalProps) {
  const [previousPublication, setPreviousPublication] = useState<SchedulePublicationResponse | null>(null);
  const [isLoadingPrev, setIsLoadingPrev] = useState<boolean>(true);
  const [prevLoadError, setPrevLoadError] = useState<boolean>(false);

  const [templates, setTemplates] = useState<PlanningTemplateHeaderResponse[]>([]);
  const [isLoadingTemplates, setIsLoadingTemplates] = useState<boolean>(true);
  const [selectedTemplateId, setSelectedTemplateId] = useState<string>('');

  const [templateDetail, setTemplateDetail] = useState<PlanningTemplateDetailResponse | null>(null);
  const [isLoadingDetail, setIsLoadingDetail] = useState<boolean>(false);
  const [detailError, setDetailError] = useState<boolean>(false);

  const [draftOrigin, setDraftOrigin] = useState<DraftOriginType>('EMPTY');
  const userSelectedOriginRef = useRef<boolean>(false);

  const prevWeekStart = addDays(weekStart, -7);
  const prevWeekEnd = addDays(prevWeekStart, 6);
  const weekRangeLabel = formatWeekRangeReadable(weekStart, addDays(weekStart, 6));
  const prevWeekRangeLabel = formatWeekRangeReadable(prevWeekStart, prevWeekEnd);

  useEffect(() => {
    if (!isOpen) {
      userSelectedOriginRef.current = false;
      return;
    }
    let isCancelled = false;
    setIsLoadingPrev(true);
    setPrevLoadError(false);
    setIsLoadingTemplates(true);
    setSelectedTemplateId('');

    if (!userSelectedOriginRef.current) {
      setDraftOrigin(currentPublication ? 'CURRENT_WEEK' : 'EMPTY');
    }

    scheduleApi.getWeeklySchedule(prevWeekStart, siteId)
      .then((data) => {
        if (!isCancelled) {
          const prevPub = data.currentPublication || null;
          setPreviousPublication(prevPub);

          if (!userSelectedOriginRef.current) {
            if (currentPublication) {
              setDraftOrigin('CURRENT_WEEK');
            } else if (prevPub) {
              setDraftOrigin('PREVIOUS_WEEK');
            } else {
              setDraftOrigin('EMPTY');
            }
          }
        }
      })
      .catch(() => {
        if (!isCancelled) {
          setPreviousPublication(null);
          setPrevLoadError(true);
          if (!userSelectedOriginRef.current && !currentPublication) {
            setDraftOrigin('EMPTY');
          }
        }
      })
      .finally(() => {
        if (!isCancelled) {
          setIsLoadingPrev(false);
        }
      });

    scheduleApi.getPlanningTemplates(siteId)
      .then((tpls) => {
        if (!isCancelled) {
          setTemplates(tpls);
        }
      })
      .catch(() => {
        if (!isCancelled) {
          setTemplates([]);
        }
      })
      .finally(() => {
        if (!isCancelled) {
          setIsLoadingTemplates(false);
        }
      });

    return () => {
      isCancelled = true;
    };
  }, [isOpen, weekStart, prevWeekStart, siteId, currentPublication]);

  useEffect(() => {
    if (!isOpen || draftOrigin !== 'TEMPLATE' || !selectedTemplateId) {
      setTemplateDetail(null);
      setIsLoadingDetail(false);
      setDetailError(false);
      return;
    }

    let isCancelled = false;
    setIsLoadingDetail(true);
    setDetailError(false);

    scheduleApi.getPlanningTemplate(selectedTemplateId)
      .then((detail) => {
        if (!isCancelled) {
          setTemplateDetail(detail);
        }
      })
      .catch(() => {
        if (!isCancelled) {
          setTemplateDetail(null);
          setDetailError(true);
        }
      })
      .finally(() => {
        if (!isCancelled) {
          setIsLoadingDetail(false);
        }
      });

    return () => {
      isCancelled = true;
    };
  }, [isOpen, draftOrigin, selectedTemplateId]);

  if (!isOpen) return null;

  const isConfirmDisabled = getCreateDraftButtonDisabled({
    isSubmitting,
    draftOrigin,
    currentPublication,
    previousPublication,
    isLoadingPrev,
    isLoadingTemplates,
    templatesCount: templates.length,
    selectedTemplateId
  });

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isConfirmDisabled) return;

    if (draftOrigin === 'TEMPLATE') {
      if (!selectedTemplateId) return;
      await onConfirm({
        initializeFromCurrentPublication: false,
        copyFromPreviousWeek: false,
        templateId: selectedTemplateId
      });
    } else if (draftOrigin === 'PREVIOUS_WEEK') {
      if (!previousPublication?.id) return;
      await onConfirm({
        initializeFromCurrentPublication: false,
        copyFromPreviousWeek: true,
        expectedSourcePublicationId: previousPublication.id
      });
    } else if (draftOrigin === 'CURRENT_WEEK') {
      if (!currentPublication?.id) return;
      await onConfirm({
        initializeFromCurrentPublication: true,
        copyFromPreviousWeek: false
      });
    } else {
      await onConfirm({
        initializeFromCurrentPublication: false,
        copyFromPreviousWeek: false
      });
    }
  };

  const selectOrigin = (origin: DraftOriginType) => {
    userSelectedOriginRef.current = true;
    setDraftOrigin(origin);
  };

  const selectedTemplate = templates.find((t) => t.id === selectedTemplateId);
  const prevDisabled = isLoadingPrev || prevLoadError || !previousPublication;
  const templatesDisabled = isLoadingTemplates || templates.length === 0;

  return (
    <ModalBackdrop
      tone="violet"
      className="planning-modal-backdrop"
      onClose={() => {
        if (!isSubmitting) onClose();
      }}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) onClose();
      }}
      role="presentation"
    >
      <div
        className="planning-modal create-draft-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-draft-title"
      >
        <div className="planning-modal__header create-draft-modal__header">
          <div className="modal-header__heading">
            <ModalHeaderIcon>
              <IconCalendar size={18} />
            </ModalHeaderIcon>
            <div className="create-draft-modal__title-block">
              <h2 id="create-draft-title" className="planning-modal__title">
                Crear borrador
              </h2>
              <p className="create-draft-modal__subtitle">
                {weekRangeLabel}
                {siteName ? ` · ${siteName}` : ''}
              </p>
            </div>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <form className="create-draft-modal__form" onSubmit={handleSubmit}>
          <div className="planning-modal__body create-draft-modal__body">
            <p className="create-draft-modal__notice">
              {currentPublication
                ? 'El horario vigente seguirá publicado hasta que se publique una nueva versión.'
                : 'Podrás ajustar los turnos y verificar las reglas antes de publicar.'}
            </p>

            <div className="create-draft-origins" role="radiogroup" aria-label="Origen de los turnos">
              {/* 1. Copiar publicación vigente */}
              {currentPublication && (
                <label
                  className={`create-draft-option ${
                    draftOrigin === 'CURRENT_WEEK' ? 'create-draft-option--selected' : ''
                  }`}
                >
                  <input
                    type="radio"
                    name="draftOrigin"
                    className="create-draft-option__radio"
                    value="CURRENT_WEEK"
                    checked={draftOrigin === 'CURRENT_WEEK'}
                    onChange={() => selectOrigin('CURRENT_WEEK')}
                    disabled={isSubmitting}
                  />
                  <span className="create-draft-option__icon" aria-hidden="true">
                    <IconCopy size={16} />
                  </span>
                  <span className="create-draft-option__content">
                    <span className="create-draft-option__title">Copiar publicación vigente</span>
                    <span className="create-draft-option__desc">
                      v{currentPublication.publicationNumber} · {currentPublication.assignmentCount}{' '}
                      {currentPublication.assignmentCount === 1 ? 'turno' : 'turnos'}
                    </span>
                  </span>
                </label>
              )}

              {/* 2. Usar una plantilla */}
              <div
                className={`create-draft-option ${
                  draftOrigin === 'TEMPLATE' ? 'create-draft-option--selected' : ''
                } ${templatesDisabled ? 'create-draft-option--disabled' : ''}`}
              >
                <input
                  id="origin-template"
                  type="radio"
                  name="draftOrigin"
                  className="create-draft-option__radio"
                  value="TEMPLATE"
                  checked={draftOrigin === 'TEMPLATE'}
                  onChange={() => selectOrigin('TEMPLATE')}
                  disabled={isSubmitting || templatesDisabled}
                />
                <span className="create-draft-option__icon" aria-hidden="true">
                  <IconBookmark size={16} />
                </span>
                <div className="create-draft-option__content">
                  <label htmlFor="origin-template" style={{ cursor: templatesDisabled ? 'not-allowed' : 'pointer' }}>
                    <span className="create-draft-option__title">Usar una plantilla</span>
                    <span className="create-draft-option__desc" style={{ display: 'block' }}>
                      {isLoadingTemplates
                        ? 'Consultando plantillas disponibles…'
                        : templates.length === 0
                        ? 'No hay plantillas guardadas en esta sede.'
                        : 'Aplica la distribución semanal de una plantilla guardada.'}
                    </span>
                  </label>

                  {!templatesDisabled && draftOrigin === 'TEMPLATE' && (
                    <div className="create-draft-option__template-box">
                      <select
                        className="planning-form-input create-draft-option__select"
                        value={selectedTemplateId}
                        onChange={(e) => setSelectedTemplateId(e.target.value)}
                        disabled={isSubmitting}
                        aria-label="Seleccionar plantilla"
                      >
                        <option value="">Selecciona una plantilla...</option>
                        {templates.map((tpl) => (
                          <option key={tpl.id} value={tpl.id}>
                            {tpl.name}
                            {siteName ? ` · ${siteName}` : ''} ({tpl.shiftCount}{' '}
                            {tpl.shiftCount === 1 ? 'turno' : 'turnos'})
                          </option>
                        ))}
                      </select>

                      {selectedTemplate && (
                        <div className="create-draft-option__template-meta">
                          {isLoadingDetail ? (
                            <span>Consultando pausas de la plantilla…</span>
                          ) : detailError ? (
                            <span style={{ color: 'var(--color-danger, #dc2626)' }}>
                              No se pudo consultar el detalle de pausas.
                            </span>
                          ) : templateDetail ? (
                            (() => {
                              const breakCount = templateDetail.shifts.reduce((acc, s) => acc + (s.breaks?.length ?? 0), 0);
                              return (
                                <span>
                                  {templateDetail.shiftCount} {templateDetail.shiftCount === 1 ? 'turno' : 'turnos'} ·{' '}
                                  {breakCount} {breakCount === 1 ? 'pausa' : 'pausas'}
                                </span>
                              );
                            })()
                          ) : null}
                        </div>
                      )}
                    </div>
                  )}
                </div>
              </div>

              {/* 3. Copiar semana anterior */}
              <label
                className={`create-draft-option ${
                  draftOrigin === 'PREVIOUS_WEEK' ? 'create-draft-option--selected' : ''
                } ${prevDisabled ? 'create-draft-option--disabled' : ''}`}
              >
                <input
                  type="radio"
                  name="draftOrigin"
                  className="create-draft-option__radio"
                  value="PREVIOUS_WEEK"
                  checked={draftOrigin === 'PREVIOUS_WEEK'}
                  onChange={() => selectOrigin('PREVIOUS_WEEK')}
                  disabled={isSubmitting || prevDisabled}
                />
                <span className="create-draft-option__icon" aria-hidden="true">
                  <IconHistory size={16} />
                </span>
                <span className="create-draft-option__content">
                  <span className="create-draft-option__title">Copiar semana anterior</span>
                  <span className="create-draft-option__desc">
                    {isLoadingPrev
                      ? `Consultando ${prevWeekRangeLabel}…`
                      : prevLoadError
                      ? `No se pudo consultar ${prevWeekRangeLabel}.`
                      : previousPublication
                      ? `${prevWeekRangeLabel} · v${previousPublication.publicationNumber} (${previousPublication.assignmentCount} turnos)`
                      : `Sin publicación en ${prevWeekRangeLabel} para copiar.`}
                  </span>
                </span>
              </label>

              {/* 4. Empezar desde cero */}
              <label
                className={`create-draft-option ${
                  draftOrigin === 'EMPTY' ? 'create-draft-option--selected' : ''
                }`}
              >
                <input
                  type="radio"
                  name="draftOrigin"
                  className="create-draft-option__radio"
                  value="EMPTY"
                  checked={draftOrigin === 'EMPTY'}
                  onChange={() => selectOrigin('EMPTY')}
                  disabled={isSubmitting}
                />
                <span className="create-draft-option__icon" aria-hidden="true">
                  <IconPlus size={16} />
                </span>
                <span className="create-draft-option__content">
                  <span className="create-draft-option__title">Empezar desde cero</span>
                  <span className="create-draft-option__desc">Borrador sin turnos</span>
                </span>
              </label>
            </div>
          </div>

          <div className="planning-modal__footer create-draft-modal__footer">
            <button
              type="button"
              className="modal-btn-cancel create-draft-modal__btn"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="config-btn-save create-draft-modal__btn"
              disabled={isConfirmDisabled}
            >
              {isSubmitting ? 'Creando…' : 'Crear borrador'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
