import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import React, { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import { coverageApi } from '../../api/coverageApi';
import type { PositionResponse } from '../../types/position';
import type {
  OperationalCoverageReportResponse,
  RequirementCoverageResponse,
  StaffingRequirementResponse,
  CoverageSegmentResponse,
  CoverageSource,
  CreateStaffingRequirementRequest,
  UpdateStaffingRequirementRequest
} from '../../types/coverage';
import { ApiProblemError } from '../../types/api';
import {
  IconClose,
  IconCheck,
  IconAlertTriangle,
  IconUsers,
  IconRefresh,
  IconPlus,
  IconEdit,
  IconCalendar,
  IconChevronDown
} from '../../components/common/Icons';
import { addDays, formatDateReadable } from '../../utils/dateUtils';
import './StaffingCoverageModal.css';

interface StaffingCoverageModalProps {
  readonly isOpen: boolean;
  readonly siteId: string;
  readonly siteName?: string;
  readonly onClose: () => void;
  readonly weekStart: string; // YYYY-MM-DD (Lunes)
  readonly timeZone: string;
  readonly activeDraftId?: string | null;
  readonly hasPublishedSchedule: boolean;
  readonly positions: readonly PositionResponse[];
}

type TabType = 'EVALUATION' | 'REQUIREMENTS';
type EvaluationQuickFilter = 'ALL' | 'DEFICIT';

const shortDate = new Intl.DateTimeFormat('es-PE', { day: 'numeric', month: 'short', timeZone: 'UTC' });
const DAY_NAMES = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];

export function formatDurationReadable(totalSec: number | null | undefined): string {
  if (totalSec === null || totalSec === undefined || !Number.isFinite(totalSec)) {
    return '—';
  }
  if (totalSec <= 0) {
    return '0 h';
  }
  const totalMinutes = Math.round(totalSec / 60);
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;
  if (minutes === 0) return `${hours} h`;
  if (hours === 0) return `${minutes} min`;
  return `${hours} h ${minutes} min`;
}

export function getSegmentDurationSeconds(
  seg: Pick<CoverageSegmentResponse, 'startsAt' | 'endsAt'> & { durationMinutes?: number | null }
): number | null {
  if (typeof seg.durationMinutes === 'number' && Number.isFinite(seg.durationMinutes) && seg.durationMinutes >= 0) {
    return seg.durationMinutes * 60;
  }
  if (seg.startsAt && seg.endsAt) {
    const startMs = Date.parse(seg.startsAt);
    const endMs = Date.parse(seg.endsAt);
    if (Number.isFinite(startMs) && Number.isFinite(endMs) && endMs >= startMs) {
      return (endMs - startMs) / 1000;
    }
  }
  return null;
}

export function formatSegmentRange(
  seg: Pick<CoverageSegmentResponse, 'startsAt' | 'endsAt' | 'localStartTime' | 'localEndTime'>,
  timeZone: string
): { label: string; isOvernight: boolean } {
  const startStr = (seg.localStartTime || '').slice(0, 5);
  const endStr = (seg.localEndTime || '').slice(0, 5);

  let isOvernight = false;
  if (seg.startsAt && seg.endsAt) {
    const startMs = Date.parse(seg.startsAt);
    const endMs = Date.parse(seg.endsAt);
    if (Number.isFinite(startMs) && Number.isFinite(endMs)) {
      const fmt = new Intl.DateTimeFormat('en-CA', {
        timeZone,
        year: 'numeric',
        month: '2-digit',
        day: '2-digit'
      });
      if (fmt.format(new Date(startMs)) !== fmt.format(new Date(endMs))) {
        isOvernight = true;
      }
    }
  } else if (startStr && endStr && endStr <= startStr) {
    isOvernight = true;
  }

  return {
    label: `${startStr}–${endStr}`,
    isOvernight
  };
}

function CoverageTimePicker({ value, onChange, label, disabled }: {
  value: string;
  onChange: (value: string) => void;
  label: string;
  disabled: boolean;
}) {
  const [hour = '08', minute = '00'] = value.split(':');
  return (
    <div className="coverage-modal__time-picker" role="group" aria-label={label}>
      <select aria-label={`Hora de ${label}`} value={hour} disabled={disabled}
        onChange={(event) => onChange(`${event.target.value}:${minute}`)}>
        {Array.from({ length: 24 }, (_, i) => {
          const option = String(i).padStart(2, '0');
          return <option key={option} value={option}>{option}</option>;
        })}
      </select>
      <span aria-hidden="true">:</span>
      <select aria-label={`Minutos de ${label}`} value={minute} disabled={disabled}
        onChange={(event) => onChange(`${hour}:${event.target.value}`)}>
        {Array.from({ length: 60 }, (_, i) => {
          const option = String(i).padStart(2, '0');
          return <option key={option} value={option}>{option}</option>;
        })}
      </select>
    </div>
  );
}

function hasRequirementDeficit(item: RequirementCoverageResponse): boolean {
  if (item.status && item.status !== 'CUBIERTO') return true;
  if (typeof item.deficitSeconds === 'number' && item.deficitSeconds > 0) return true;
  if (item.fullyCovered === false) return true;
  return item.segments.some((seg) => seg.status !== 'CUBIERTO' || seg.deficit > 0);
}

export type SegmentCoverageKind = 'ok' | 'surplus' | 'deficit';

export function getSegmentCoveragePresentation(
  seg: Pick<CoverageSegmentResponse, 'status' | 'deficit' | 'plannedCount' | 'requiredCount'>
): { kind: SegmentCoverageKind; pillLabel: string; rowClass: string; pillClass: string } {
  if (seg.status !== 'CUBIERTO' || seg.deficit > 0) {
    const missing = seg.deficit > 0 ? seg.deficit : Math.max(0, seg.requiredCount - seg.plannedCount);
    const pillLabel = missing === 1 ? 'Falta 1' : missing > 1 ? `Faltan ${missing}` : 'Déficit';
    return {
      kind: 'deficit',
      pillLabel,
      rowClass: 'coverage-segment-row--deficit',
      pillClass: 'coverage-status-pill--deficit'
    };
  }
  if (seg.plannedCount > seg.requiredCount) {
    const extra = seg.plannedCount - seg.requiredCount;
    return {
      kind: 'surplus',
      pillLabel: `Por encima (+${extra})`,
      rowClass: 'coverage-segment-row--surplus',
      pillClass: 'coverage-status-pill--surplus'
    };
  }
  return {
    kind: 'ok',
    pillLabel: 'Cubierto',
    rowClass: 'coverage-segment-row--ok',
    pillClass: 'coverage-status-pill--ok'
  };
}

export function formatDeficitHighlight(
  seg: Pick<CoverageSegmentResponse, 'startsAt' | 'endsAt' | 'localStartTime' | 'localEndTime' | 'deficit' | 'requiredCount' | 'plannedCount'> & {
    durationMinutes?: number | null;
  },
  timeZone: string,
  totalDeficitSegments: number
): string {
  const range = formatSegmentRange(seg, timeZone);
  const missing = seg.deficit > 0 ? seg.deficit : Math.max(0, seg.requiredCount - seg.plannedCount);
  const missingText = missing === 1 ? 'Falta 1 persona' : missing > 1 ? `Faltan ${missing} personas` : 'Con déficit';
  const durationSec = getSegmentDurationSeconds(seg);
  const durationStr = durationSec !== null ? formatDurationReadable(durationSec) : null;
  const parts = [
    `${range.label}${range.isOvernight ? ' (+1 d)' : ''}`,
    missingText,
    ...(durationStr && durationStr !== '—' ? [durationStr] : [])
  ];
  const extraSegments = totalDeficitSegments > 1 ? ` (+${totalDeficitSegments - 1} tramos)` : '';
  return `${parts.join(' · ')}${extraSegments}`;
}

export function StaffingCoverageModal({
  isOpen,
  siteId,
  siteName,
  onClose,
  weekStart,
  timeZone,
  activeDraftId,
  hasPublishedSchedule,
  positions
}: StaffingCoverageModalProps) {
  const [activeTab, setActiveTab] = useState<TabType>('EVALUATION');

  // Evaluación
  const defaultSource: CoverageSource = activeDraftId ? 'DRAFT' : 'PUBLISHED';
  const [selectedSource, setSelectedSource] = useState<CoverageSource>(defaultSource);
  const [selectedDateFilter, setSelectedDateFilter] = useState<string>('');
  const [selectedPositionFilter, setSelectedPositionFilter] = useState<string>('');
  const [quickFilter, setQuickFilter] = useState<EvaluationQuickFilter>('ALL');
  const [expandedItems, setExpandedItems] = useState<Set<string>>(new Set());
  const [isEvaluationStale, setIsEvaluationStale] = useState<boolean>(false);

  const [coverageReport, setCoverageReport] = useState<OperationalCoverageReportResponse | null>(null);
  const [evaluatedScope, setEvaluatedScope] = useState<{
    source: CoverageSource;
    date: string;
    positionId: string;
  } | null>(null);
  const [isCoverageLoading, setIsCoverageLoading] = useState<boolean>(false);
  const [coverageError, setCoverageError] = useState<string | null>(null);
  const coverageRequestIdRef = useRef<number>(0);

  // Requisitos
  const [requirementsList, setRequirementsList] = useState<StaffingRequirementResponse[]>([]);
  const [isRequirementsLoading, setIsRequirementsLoading] = useState<boolean>(false);
  const [requirementsError, setRequirementsError] = useState<string | null>(null);
  const [reqDayFilter, setReqDayFilter] = useState<string>('');

  // Formulario Crear/Editar
  const [isFormOpen, setIsFormOpen] = useState<boolean>(false);
  const [editingRequirement, setEditingRequirement] = useState<StaffingRequirementResponse | null>(null);
  const [formPositionId, setFormPositionId] = useState<string>('');
  const [formDate, setFormDate] = useState<string>(weekStart);
  const [formStartTime, setFormStartTime] = useState<string>('08:00');
  const [formEndTime, setFormEndTime] = useState<string>('16:00');
  const [formMinEmployees, setFormMinEmployees] = useState<number>(1);
  const [formPositionError, setFormPositionError] = useState<string | null>(null);
  const [formTimeError, setFormTimeError] = useState<string | null>(null);
  const [formMinError, setFormMinError] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [isSubmittingForm, setIsSubmittingForm] = useState<boolean>(false);
  const [openMenuReqId, setOpenMenuReqId] = useState<string | null>(null);
  const [reqMovedFeedback, setReqMovedFeedback] = useState<{
    targetDate: string;
    targetLabel: string;
    activeFilterLabel: string;
  } | null>(null);
  const formTriggerRef = useRef<HTMLButtonElement | null>(null);
  const reqDayFilterRef = useRef<HTMLSelectElement | null>(null);

  const weekDays = useMemo(() => {
    return Array.from({ length: 7 }, (_, i) => {
      const dateStr = addDays(weekStart, i);
      return {
        dateStr,
        dayName: DAY_NAMES[i],
        label: `${DAY_NAMES[i]} · ${shortDate.format(new Date(`${dateStr}T00:00:00Z`))}`
      };
    });
  }, [weekStart]);

  useEffect(() => {
    if (activeDraftId) {
      setSelectedSource('DRAFT');
    } else {
      setSelectedSource('PUBLISHED');
    }
  }, [activeDraftId]);

  const loadCoverage = useCallback(async () => {
    if (!isOpen) return;

    let sourceToUse = selectedSource;
    if (sourceToUse === 'DRAFT' && !activeDraftId) {
      sourceToUse = 'PUBLISHED';
      setSelectedSource('PUBLISHED');
    }

    const reqId = ++coverageRequestIdRef.current;
    const requestedDate = selectedDateFilter;
    const requestedPositionId = selectedPositionFilter;

    setIsCoverageLoading(true);
    setCoverageError(null);

    try {
      const report = await coverageApi.getCoverage({
        weekStart,
        siteId,
        source: sourceToUse,
        draftId: sourceToUse === 'DRAFT' ? activeDraftId ?? undefined : undefined,
        date: requestedDate || undefined,
        positionId: requestedPositionId || undefined
      });
      if (reqId !== coverageRequestIdRef.current) return;
      setCoverageReport(report);
      setEvaluatedScope({
        source: sourceToUse,
        date: requestedDate,
        positionId: requestedPositionId
      });
      setIsEvaluationStale(false);
    } catch (err) {
      if (reqId !== coverageRequestIdRef.current) return;
      if (err instanceof ApiProblemError) {
        setCoverageError(err.detail || err.message);
      } else {
        setCoverageError('No se pudo cargar la evaluación de cobertura operativa.');
      }
    } finally {
      if (reqId === coverageRequestIdRef.current) {
        setIsCoverageLoading(false);
      }
    }
  }, [isOpen, selectedSource, activeDraftId, weekStart, siteId, selectedDateFilter, selectedPositionFilter]);

  const loadRequirements = useCallback(async () => {
    if (!isOpen) return;
    setIsRequirementsLoading(true);
    setRequirementsError(null);

    try {
      const list = await coverageApi.getRequirements(weekStart, { siteId });
      setRequirementsList(list);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setRequirementsError(err.detail || err.message);
      } else {
        setRequirementsError('No se pudieron consultar los requisitos de dotación.');
      }
    } finally {
      setIsRequirementsLoading(false);
    }
  }, [isOpen, weekStart, siteId]);

  useEffect(() => {
    if (isOpen) {
      setExpandedItems(new Set());
      setIsFormOpen(false);
      setEditingRequirement(null);
      setIsEvaluationStale(false);
      setOpenMenuReqId(null);
      setReqMovedFeedback(null);
      void loadCoverage();
      void loadRequirements();
    }
  }, [isOpen, loadCoverage, loadRequirements]);

  useEffect(() => {
    if (!openMenuReqId) return;
    const handlePointerDown = (event: MouseEvent) => {
      const target = event.target as HTMLElement | null;
      if (target?.closest('[data-req-action-menu]')) return;
      setOpenMenuReqId(null);
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.stopPropagation();
        setOpenMenuReqId(null);
      }
    };
    document.addEventListener('mousedown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [openMenuReqId]);

  const resetForm = useCallback(() => {
    setEditingRequirement(null);
    setFormPositionId(positions.length > 0 ? positions[0].id : '');
    setFormDate(reqDayFilter || weekStart);
    setFormStartTime('08:00');
    setFormEndTime('16:00');
    setFormMinEmployees(1);
    setFormPositionError(null);
    setFormTimeError(null);
    setFormMinError(null);
    setFormError(null);
  }, [positions, reqDayFilter, weekStart]);

  const closeFormDialog = useCallback(() => {
    if (isSubmittingForm) return;
    resetForm();
    setIsFormOpen(false);
    requestAnimationFrame(() => {
      const trigger = formTriggerRef.current;
      if (trigger && document.contains(trigger)) {
        trigger.focus();
      } else if (reqDayFilterRef.current && document.contains(reqDayFilterRef.current)) {
        reqDayFilterRef.current.focus();
      }
    });
  }, [isSubmittingForm, resetForm]);

  const handleOpenCreate = (triggerEl: HTMLButtonElement) => {
    formTriggerRef.current = triggerEl;
    setOpenMenuReqId(null);
    resetForm();
    setIsFormOpen(true);
  };

  const handleStartEdit = (req: StaffingRequirementResponse, triggerEl: HTMLButtonElement) => {
    formTriggerRef.current = triggerEl;
    setOpenMenuReqId(null);
    setEditingRequirement(req);
    setFormPositionId(req.positionId);
    setFormDate(req.requirementDate);
    setFormStartTime(req.startTime.substring(0, 5));
    setFormEndTime(req.endTime.substring(0, 5));
    setFormMinEmployees(req.minEmployees);
    setFormPositionError(null);
    setFormTimeError(null);
    setFormMinError(null);
    setFormError(null);
    setIsFormOpen(true);
    setActiveTab('REQUIREMENTS');
  };

  const handleSaveRequirement = async (e: React.FormEvent) => {
    e.preventDefault();
    let hasFieldError = false;

    if (!formPositionId) {
      setFormPositionError('Selecciona un puesto de trabajo.');
      hasFieldError = true;
    } else {
      setFormPositionError(null);
    }

    if (formStartTime >= formEndTime) {
      setFormTimeError('La hora de inicio debe ser anterior a la hora de fin.');
      hasFieldError = true;
    } else {
      setFormTimeError(null);
    }

    if (formMinEmployees < 1 || formMinEmployees > 99) {
      setFormMinError('Debe ser entre 1 y 99 personas.');
      hasFieldError = true;
    } else {
      setFormMinError(null);
    }

    if (hasFieldError) return;

    setIsSubmittingForm(true);
    setFormError(null);

    try {
      if (editingRequirement) {
        const updatePayload: UpdateStaffingRequirementRequest = {
          requirementDate: formDate,
          positionId: formPositionId,
          startTime: formStartTime,
          endTime: formEndTime,
          minEmployees: formMinEmployees,
          expectedLockVersion: editingRequirement.lockVersion
        };
        await coverageApi.updateRequirement(editingRequirement.id, updatePayload);
      } else {
        const createPayload: CreateStaffingRequirementRequest = {
          siteId: siteId ?? '',
          weekStart,
          requirementDate: formDate,
          positionId: formPositionId,
          startTime: formStartTime,
          endTime: formEndTime,
          minEmployees: formMinEmployees
        };
        await coverageApi.createRequirement(createPayload);
      }

      const savedDate = formDate;
      const wasMovedOutOfFilter = Boolean(reqDayFilter && savedDate !== reqDayFilter);

      resetForm();
      setIsFormOpen(false);
      await loadRequirements();
      setIsEvaluationStale(true);

      if (wasMovedOutOfFilter) {
        const targetLabel = weekDays.find((d) => d.dateStr === savedDate)?.label ?? savedDate;
        const activeFilterLabel = weekDays.find((d) => d.dateStr === reqDayFilter)?.label ?? reqDayFilter;
        setReqMovedFeedback({ targetDate: savedDate, targetLabel, activeFilterLabel });
      } else {
        setReqMovedFeedback(null);
      }

      requestAnimationFrame(() => {
        const trigger = formTriggerRef.current;
        if (trigger && document.contains(trigger)) {
          trigger.focus();
        } else if (reqDayFilterRef.current && document.contains(reqDayFilterRef.current)) {
          reqDayFilterRef.current.focus();
        }
      });
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.code === 'STAFFING_REQUIREMENT_CONFLICT') {
          setFormError('El requisito fue modificado concurrentemente por otro usuario. Se recargó la lista.');
          await loadRequirements();
        } else {
          setFormError(err.detail || err.message);
        }
      } else {
        setFormError('Error inesperado guardando el requisito.');
      }
    } finally {
      setIsSubmittingForm(false);
    }
  };

  const handleDeleteRequirement = async (req: StaffingRequirementResponse) => {
    const confirmDelete = window.confirm(
      `¿Deseas eliminar el requisito de ${req.positionName} (${req.startTime.substring(0, 5)} - ${req.endTime.substring(0, 5)}) para el día ${req.requirementDate}?`
    );
    if (!confirmDelete) return;

    try {
      await coverageApi.deleteRequirement(req.id, req.lockVersion);
      if (editingRequirement?.id === req.id) {
        resetForm();
        setIsFormOpen(false);
      }
      await loadRequirements();
      setIsEvaluationStale(true);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.code === 'STAFFING_REQUIREMENT_CONFLICT') {
          setRequirementsError('El requisito fue modificado por otro usuario. Se recargaron los datos.');
          await loadRequirements();
        } else {
          setRequirementsError(err.detail || err.message);
        }
      } else {
        setRequirementsError('Error inesperado eliminando el requisito.');
      }
    }
  };

  const toggleItemExpanded = (key: string) => {
    setExpandedItems((prev) => {
      const next = new Set(prev);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  };

  const deficitItemsCount = useMemo(() => {
    if (!coverageReport) return 0;
    return coverageReport.items.filter(hasRequirementDeficit).length;
  }, [coverageReport]);

  const sortedAndFilteredItems = useMemo(() => {
    if (!coverageReport) return [];
    const sorted = [...coverageReport.items].sort((a, b) => {
      const aDef = hasRequirementDeficit(a);
      const bDef = hasRequirementDeficit(b);
      if (aDef !== bDef) {
        return aDef ? -1 : 1;
      }
      if (a.requirement.requirementDate !== b.requirement.requirementDate) {
        return a.requirement.requirementDate.localeCompare(b.requirement.requirementDate);
      }
      return a.requirement.startTime.localeCompare(b.requirement.startTime);
    });
    if (quickFilter === 'DEFICIT') {
      return sorted.filter(hasRequirementDeficit);
    }
    return sorted;
  }, [coverageReport, quickFilter]);

  const segmentStats = useMemo(() => {
    if (!coverageReport) return { total: 0, covered: 0 };
    let total = 0;
    let covered = 0;
    for (const item of coverageReport.items) {
      for (const seg of item.segments) {
        total++;
        if (seg.status === 'CUBIERTO') covered++;
      }
    }
    return { total, covered };
  }, [coverageReport]);

  const filteredRequirements = useMemo(() => {
    if (!reqDayFilter) return requirementsList;
    return requirementsList.filter((r) => r.requirementDate === reqDayFilter);
  }, [requirementsList, reqDayFilter]);

  const groupedRequirements = useMemo(() => {
    const groups = new Map<string, StaffingRequirementResponse[]>();
    for (const req of filteredRequirements) {
      const existing = groups.get(req.requirementDate);
      if (existing) {
        existing.push(req);
      } else {
        groups.set(req.requirementDate, [req]);
      }
    }

    return Array.from(groups.entries())
      .sort(([dateA], [dateB]) => dateA.localeCompare(dateB))
      .map(([dateStr, items]) => {
        const sortedItems = [...items].sort((a, b) => {
          const startCmp = a.startTime.localeCompare(b.startTime);
          if (startCmp !== 0) return startCmp;
          const endCmp = a.endTime.localeCompare(b.endTime);
          if (endCmp !== 0) return endCmp;
          return a.positionName.localeCompare(b.positionName);
        });
        const dayInfo = weekDays.find((d) => d.dateStr === dateStr);
        return {
          dateStr,
          label: dayInfo?.label ?? dateStr,
          items: sortedItems
        };
      });
  }, [filteredRequirements, weekDays]);

  if (!isOpen) return null;

  const activeEvalDate = evaluatedScope?.date ?? selectedDateFilter;
  const activeEvalPos = evaluatedScope?.positionId ?? selectedPositionFilter;
  const hasFilters = Boolean(activeEvalDate || activeEvalPos);
  const selectedDayLabel = weekDays.find((d) => d.dateStr === activeEvalDate)?.label;
  const selectedPosLabel = positions.find((p) => p.id === activeEvalPos)?.name;
  const scopeText = hasFilters
    ? `Alcance: ${[selectedDayLabel, selectedPosLabel].filter(Boolean).join(' · ')}`
    : 'Alcance: toda la semana y todos los puestos';

  const noScheduleAvailable = !activeDraftId && !hasPublishedSchedule;

  return (
    <>
    <ModalBackdrop
      tone="blue"
      className="planning-modal-backdrop"
      onClose={isFormOpen ? undefined : onClose}
      onClick={(e) => {
        if (!isFormOpen && e.target === e.currentTarget) onClose();
      }}
    >
      <div
        className="planning-modal coverage-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="coverage-modal-title"
      >
        {/* Cabecera fija */}
        <div className="planning-modal__header coverage-modal__header">
          <div className="modal-header__heading">
            <ModalHeaderIcon>
              <IconUsers size={18} />
            </ModalHeaderIcon>
            <div className="coverage-modal__title-block">
              <h2 id="coverage-modal-title" className="planning-modal__title">
                Cobertura de personal
              </h2>
              <p className="coverage-modal__muted">
                Semana del {formatDateReadable(weekStart, timeZone)}
                {siteName ? ` · ${siteName}` : ''} · {timeZone}
              </p>
            </div>
          </div>
          <button
            type="button"
            className="planning-btn planning-btn--secondary planning-btn--icon-only"
            onClick={onClose}
            aria-label="Cerrar cobertura"
          >
            <IconClose size={18} />
          </button>
        </div>

        {/* Pestañas fijas fuera del área desplazable */}
        <div className="coverage-modal__tabs" role="group" aria-label="Vistas de cobertura">
          <button
            type="button"
            className="planning-btn planning-btn--secondary"
            aria-pressed={activeTab === 'EVALUATION'}
            onClick={() => setActiveTab('EVALUATION')}
          >
            <IconCheck size={15} />
            <span>Evaluación</span>
          </button>
          <button
            type="button"
            className="planning-btn planning-btn--secondary"
            aria-pressed={activeTab === 'REQUIREMENTS'}
            onClick={() => setActiveTab('REQUIREMENTS')}
          >
            <IconCalendar size={15} />
            <span>Requisitos de dotación</span>
            {!isRequirementsLoading && !requirementsError && (
              <span className="coverage-modal__count">{requirementsList.length}</span>
            )}
          </button>
        </div>

        {/* Área única de desplazamiento vertical */}
        <div className="planning-modal__body coverage-modal__body">
          {activeTab === 'EVALUATION' && (
            <>
              <div className="coverage-modal__filters">
                <div className="planning-form-group">
                  <label className="planning-form-label" htmlFor="coverage-filter-source">Fuente</label>
                  <select
                    id="coverage-filter-source"
                    className="planning-form-input"
                    value={selectedSource}
                    disabled={noScheduleAvailable}
                    onChange={(e) => setSelectedSource(e.target.value as CoverageSource)}
                  >
                    <option value="DRAFT" disabled={!activeDraftId}>
                      Borrador activo {activeDraftId ? '' : '(No existe)'}
                    </option>
                    <option value="PUBLISHED" disabled={!hasPublishedSchedule}>
                      {hasPublishedSchedule ? 'Horario publicado' : 'Sin publicación'}
                    </option>
                  </select>
                </div>

                <div className="planning-form-group">
                  <label className="planning-form-label" htmlFor="coverage-filter-day">Día</label>
                  <select
                    id="coverage-filter-day"
                    className="planning-form-input"
                    value={selectedDateFilter}
                    onChange={(e) => setSelectedDateFilter(e.target.value)}
                  >
                    <option value="">Toda la semana</option>
                    {weekDays.map((d) => (
                      <option key={d.dateStr} value={d.dateStr}>
                        {d.label}
                      </option>
                    ))}
                  </select>
                </div>

                <div className="planning-form-group">
                  <label className="planning-form-label" htmlFor="coverage-filter-position">Puesto</label>
                  <select
                    id="coverage-filter-position"
                    className="planning-form-input"
                    value={selectedPositionFilter}
                    onChange={(e) => setSelectedPositionFilter(e.target.value)}
                  >
                    <option value="">Todos los puestos</option>
                    {positions.map((p) => (
                      <option key={p.id} value={p.id}>
                        {p.name} ({p.code})
                      </option>
                    ))}
                  </select>
                </div>

                <div className="coverage-modal__refresh">
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    onClick={() => void loadCoverage()}
                    disabled={isCoverageLoading}
                  >
                    <IconRefresh size={14} />
                    <span>Actualizar</span>
                  </button>
                </div>
              </div>

              {isEvaluationStale && (
                <div className="coverage-stale-banner" role="status">
                  <span>Los requisitos cambiaron y la evaluación actual puede estar desactualizada.</span>
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    onClick={() => void loadCoverage()}
                  >
                    <IconRefresh size={14} />
                    <span>Actualizar evaluación</span>
                  </button>
                </div>
              )}

              {coverageError && (
                <div className="planning-alert planning-alert--error" role="alert">
                  <div className="planning-alert__icon">
                    <IconAlertTriangle size={18} />
                  </div>
                  <div className="planning-alert__content">
                    <div>{coverageError}</div>
                  </div>
                </div>
              )}

              {isCoverageLoading ? (
                <div className="coverage-loading-state">Evaluando cobertura…</div>
              ) : noScheduleAvailable && requirementsList.length > 0 ? (
                <div className="coverage-modal__empty">
                  <span className="coverage-modal__icon"><IconCalendar size={20} /></span>
                  <h3>Semana sin publicación ni borrador activo</h3>
                  <p>Crea un borrador o publica la semana para evaluar la cobertura frente a los requisitos.</p>
                </div>
              ) : coverageReport && coverageReport.status === 'NO_CONFIGURADA' ? (
                <div className="coverage-modal__empty">
                  <span className="coverage-modal__icon"><IconUsers size={20} /></span>
                  <h3>{requirementsList.length > 0 ? 'Sin requisitos para estos filtros' : 'Aún no hay requisitos de dotación'}</h3>
                  <p>
                    {requirementsList.length > 0
                      ? 'Cambia el día o el puesto para evaluar otros requisitos configurados.'
                      : 'Define el personal mínimo por puesto y horario para evaluar la cobertura de la semana.'}
                  </p>
                  {requirementsList.length > 0 ? (
                    <button
                      type="button"
                      className="planning-btn planning-btn--secondary"
                      onClick={() => {
                        setSelectedDateFilter('');
                        setSelectedPositionFilter('');
                      }}
                    >
                      Limpiar filtros
                    </button>
                  ) : (
                    <button
                      type="button"
                      className="planning-btn planning-btn--primary"
                      onClick={(e) => {
                        handleOpenCreate(e.currentTarget);
                        setActiveTab('REQUIREMENTS');
                      }}
                    >
                      <IconPlus size={15} />
                      <span>Configurar requisitos</span>
                    </button>
                  )}
                </div>
              ) : coverageReport ? (
                <div className="coverage-eval-content">
                  {/* Contexto explícito de fuente y alcance */}
                  <div className="coverage-scope-bar">
                    <span>
                      Evaluado contra: <strong>{coverageReport.sourceDescription}</strong>
                    </span>
                    <span className="coverage-scope-bar__filter">{scopeText}</span>
                  </div>

                  {/* Tarjeta de resumen consolidado */}
                  {(() => {
                    const pct = coverageReport.summary.coveragePercentage ?? 0;
                    return (
                      <div className="coverage-summary-card">
                        <div className="coverage-summary-pct">
                          <div className="coverage-summary-pct__top">
                            <span className="coverage-summary-label">Cobertura global</span>
                            <strong className="coverage-summary-pct__value">
                              {coverageReport.summary.coveragePercentage !== null ? `${pct.toFixed(1)}%` : '0%'}
                            </strong>
                          </div>
                          <div className="coverage-progress-track" aria-hidden="true">
                            <div
                              className="coverage-progress-fill"
                              style={{ width: `${Math.min(100, Math.max(0, pct))}%` }}
                            />
                          </div>
                          <div className="coverage-summary-submetrics">
                            <span>
                              <strong>{coverageReport.summary.fullyCoveredCount}</strong> de{' '}
                              {coverageReport.summary.requirementsCount} requisitos completos
                            </span>
                            <span>
                              <strong>{segmentStats.covered}</strong> de {segmentStats.total} tramos cubiertos
                            </span>
                          </div>
                        </div>

                        <div className="coverage-summary-hours">
                          <div className="coverage-metric-pill">
                            <span className="coverage-summary-label">Requeridas</span>
                            <strong>{formatDurationReadable(coverageReport.summary.totalRequiredSeconds)}</strong>
                          </div>
                          <div className="coverage-metric-pill coverage-metric-pill--ok">
                            <span className="coverage-summary-label">Cubiertas</span>
                            <strong>{formatDurationReadable(coverageReport.summary.totalCoveredSeconds)}</strong>
                          </div>
                          <div
                            className={`coverage-metric-pill ${
                              coverageReport.summary.totalDeficitSeconds > 0
                                ? 'coverage-metric-pill--deficit'
                                : 'coverage-metric-pill--ok'
                            }`}
                          >
                            <span className="coverage-summary-label">Déficit</span>
                            <strong>{formatDurationReadable(coverageReport.summary.totalDeficitSeconds)}</strong>
                          </div>
                        </div>
                      </div>
                    );
                  })()}

                  {/* Barra de listado + filtro rápido Todos / Con déficit */}
                  <div className="coverage-list-toolbar">
                    <h4 className="coverage-list-toolbar__title">Requisitos evaluados</h4>
                    <div className="coverage-list-toolbar__controls">
                      <span className="coverage-quick-filter__label">Filtrar listado</span>
                      <div className="coverage-quick-filter" role="group" aria-label="Filtrar listado de requisitos">
                        <button
                          type="button"
                          className={`coverage-quick-filter__btn ${quickFilter === 'ALL' ? 'coverage-quick-filter__btn--active' : ''}`}
                          aria-pressed={quickFilter === 'ALL'}
                          onClick={() => setQuickFilter('ALL')}
                        >
                          Todos ({coverageReport.items.length})
                        </button>
                        <button
                          type="button"
                          className={`coverage-quick-filter__btn ${quickFilter === 'DEFICIT' ? 'coverage-quick-filter__btn--active' : ''}`}
                          aria-pressed={quickFilter === 'DEFICIT'}
                          onClick={() => setQuickFilter('DEFICIT')}
                        >
                          Con déficit ({deficitItemsCount})
                        </button>
                      </div>
                    </div>
                  </div>

                  {sortedAndFilteredItems.length === 0 ? (
                    <div className="coverage-modal__list-empty">
                      <IconCheck size={17} />
                      <span>
                        {quickFilter === 'DEFICIT'
                          ? 'Sin déficits en esta selección'
                          : 'No hay requisitos evaluados para esta selección.'}
                      </span>
                    </div>
                  ) : (
                    <div className="coverage-items-list">
                      {sortedAndFilteredItems.map((item, idx) => {
                        const req = item.requirement;
                        const itemKey = req.id || String(idx);
                        const isFull = !hasRequirementDeficit(item);
                        const isExpanded = expandedItems.has(itemKey);
                        const deficitSegments = item.segments.filter((s) => s.status !== 'CUBIERTO' || s.deficit > 0);
                        const firstDeficit = deficitSegments[0];
                        const dayLabel = weekDays.find((d) => d.dateStr === req.requirementDate)?.label ?? req.requirementDate;

                        return (
                          <article
                            key={itemKey}
                            className={`coverage-item-card ${isFull ? 'coverage-item-card--ok' : 'coverage-item-card--deficit'} ${isExpanded ? 'coverage-item-card--expanded' : ''}`}
                          >
                            <button
                              type="button"
                              className="coverage-item-card__trigger"
                              aria-expanded={isExpanded}
                              aria-controls={`coverage-segments-${itemKey}`}
                              onClick={() => toggleItemExpanded(itemKey)}
                            >
                              <div className="coverage-item-card__main">
                                <div className="coverage-item-card__top">
                                  <span className={`coverage-status-pill ${isFull ? 'coverage-status-pill--ok' : 'coverage-status-pill--deficit'}`}>
                                    {isFull ? 'Cubierto' : 'Déficit'}
                                  </span>
                                  <strong className="coverage-item-card__position">
                                    {req.positionName} <span>({req.positionCode})</span>
                                  </strong>
                                </div>
                                <div className="coverage-item-card__meta">
                                  <span>{dayLabel}</span>
                                  <span aria-hidden="true">·</span>
                                  <span className="coverage-tabular">
                                    {req.startTime.slice(0, 5)}–{req.endTime.slice(0, 5)}
                                  </span>
                                  <span aria-hidden="true">·</span>
                                  <span>Mín. {req.minEmployees} {req.minEmployees === 1 ? 'persona' : 'personas'}</span>
                                </div>
                                {!isFull && firstDeficit && (
                                  <p className="coverage-item-card__highlight">
                                    {formatDeficitHighlight(firstDeficit, timeZone, deficitSegments.length)}
                                  </p>
                                )}
                              </div>

                              <div className="coverage-item-card__aside">
                                <span className="coverage-item-card__pct coverage-tabular">
                                  {item.coveragePercentage !== null ? `${item.coveragePercentage.toFixed(0)}%` : '0%'}
                                </span>
                                <IconChevronDown
                                  size={16}
                                  className={`coverage-item-card__chevron ${isExpanded ? 'coverage-item-card__chevron--open' : ''}`}
                                />
                              </div>
                            </button>

                            {isExpanded && (
                              <div id={`coverage-segments-${itemKey}`} className="coverage-segments-panel">
                                <div className="coverage-segments-list">
                                  {item.segments.map((seg, sIdx) => {
                                    const pres = getSegmentCoveragePresentation(seg);
                                    const range = formatSegmentRange(seg, timeZone);
                                    const durationSec = getSegmentDurationSeconds(seg);
                                    const durationStr = formatDurationReadable(durationSec);
                                    return (
                                      <div
                                        key={sIdx}
                                        className={`coverage-segment-row ${pres.rowClass}`}
                                      >
                                        <div className="coverage-segment-row__time">
                                          <strong className="coverage-tabular">
                                            {range.label}
                                            {range.isOvernight ? ' (+1 d)' : ''}
                                          </strong>
                                          <span>{durationStr}</span>
                                        </div>
                                        <div className="coverage-segment-row__counts">
                                          <span className={`coverage-status-pill ${pres.pillClass}`}>
                                            {pres.pillLabel}
                                          </span>
                                          <span className="coverage-segment-row__ratio coverage-tabular">
                                            Presentes <strong>{seg.plannedCount}</strong> / {seg.requiredCount}
                                          </span>
                                        </div>
                                        <div className="coverage-segment-row__staff">
                                          {seg.employeeNames && seg.employeeNames.length > 0 ? (
                                            seg.employeeNames.map((empName, eIdx) => (
                                              <span key={eIdx} className="coverage-staff-chip">
                                                {empName}
                                              </span>
                                            ))
                                          ) : (
                                            <span className="coverage-staff-empty">Sin personal asignado</span>
                                          )}
                                        </div>
                                      </div>
                                    );
                                  })}
                                </div>
                              </div>
                            )}
                          </article>
                        );
                      })}
                    </div>
                  )}
                </div>
              ) : null}
            </>
          )}

          {activeTab === 'REQUIREMENTS' && (
            <div className="coverage-modal__requirements">
              {isEvaluationStale && (
                <div className="coverage-stale-banner" role="status">
                  <span>La evaluación quedó desactualizada tras los cambios.</span>
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    onClick={() => {
                      setActiveTab('EVALUATION');
                      void loadCoverage();
                    }}
                  >
                    <IconRefresh size={14} />
                    <span>Actualizar evaluación</span>
                  </button>
                </div>
              )}

              {reqMovedFeedback && (
                <div className="coverage-req-feedback-banner" role="status">
                  <span>
                    Requisito guardado en <strong>{reqMovedFeedback.targetLabel}</strong>. Como el listado está
                    filtrado por {reqMovedFeedback.activeFilterLabel}, no aparece aquí.
                  </span>
                  <div className="coverage-req-feedback-banner__actions">
                    <button
                      type="button"
                      className="planning-btn planning-btn--secondary"
                      onClick={() => {
                        setReqDayFilter(reqMovedFeedback.targetDate);
                        setReqMovedFeedback(null);
                      }}
                    >
                      Ver {reqMovedFeedback.targetLabel}
                    </button>
                    <button
                      type="button"
                      className="planning-btn planning-btn--secondary planning-btn--icon-only"
                      onClick={() => setReqMovedFeedback(null)}
                      aria-label="Cerrar aviso"
                    >
                      <IconClose size={14} />
                    </button>
                  </div>
                </div>
              )}

              {/* Listado separado de la acción Nuevo requisito */}
              <section className="coverage-req-list-section" aria-labelledby="coverage-weekly-requirements">
                <div className="coverage-req-list-header">
                  <div className="coverage-req-list-title-group">
                    <h3 id="coverage-weekly-requirements" className="coverage-modal__section-title">
                      Requisitos de esta semana
                    </h3>
                    <span className="coverage-modal__count" aria-label="Cantidad de requisitos">
                      {reqDayFilter ? `${filteredRequirements.length} de ${requirementsList.length}` : requirementsList.length}
                    </span>
                  </div>
                  <div className="coverage-req-list-controls">
                    <select
                      ref={reqDayFilterRef}
                      aria-label="Filtrar requisitos por día"
                      className="planning-form-input coverage-req-day-filter"
                      value={reqDayFilter}
                      onChange={(e) => {
                        setReqDayFilter(e.target.value);
                        setReqMovedFeedback(null);
                      }}
                    >
                      <option value="">Todos los días</option>
                      {weekDays.map((d) => (
                        <option key={d.dateStr} value={d.dateStr}>
                          {d.dayName}
                        </option>
                      ))}
                    </select>
                    <button
                      type="button"
                      className="planning-btn planning-btn--primary"
                      onClick={(e) => handleOpenCreate(e.currentTarget)}
                    >
                      <IconPlus size={15} />
                      <span>Nuevo requisito</span>
                    </button>
                  </div>
                </div>

                {requirementsError && (
                  <div className="planning-alert planning-alert--error" role="alert">
                    <div className="planning-alert__icon">
                      <IconAlertTriangle size={18} />
                    </div>
                    <div className="planning-alert__content">
                      <div>{requirementsError}</div>
                    </div>
                  </div>
                )}

                {isRequirementsLoading ? (
                  <div className="coverage-loading-state">Cargando requisitos…</div>
                ) : requirementsList.length === 0 ? (
                  <div className="coverage-modal__list-empty">
                    <IconCalendar size={18} />
                    <span>Aún no hay requisitos para esta semana.</span>
                  </div>
                ) : filteredRequirements.length === 0 ? (
                  <div className="coverage-modal__list-empty">
                    <IconCalendar size={18} />
                    <span>No hay requisitos para el día seleccionado.</span>
                  </div>
                ) : (
                  <div className="coverage-req-groups">
                    {groupedRequirements.map((group) => (
                      <section key={group.dateStr} className="coverage-req-day-group" aria-label={group.label}>
                        <header className="coverage-req-day-group__header">
                          <h4 className="coverage-req-day-group__title">{group.label}</h4>
                          <span className="coverage-req-day-group__count">
                            {group.items.length} {group.items.length === 1 ? 'requisito' : 'requisitos'}
                          </span>
                        </header>
                        <div className="coverage-req-rows">
                          {group.items.map((req) => {
                            const isMenuOpen = openMenuReqId === req.id;
                            return (
                              <article key={req.id} className="coverage-modal__requirement">
                                <div className="coverage-modal__requirement-name">
                                  <strong>{req.positionName}</strong>
                                  <span>{req.positionCode}</span>
                                </div>
                                <div className="coverage-modal__requirement-slot">
                                  <strong className="coverage-tabular">
                                    {req.startTime.slice(0, 5)}–{req.endTime.slice(0, 5)}
                                  </strong>
                                </div>
                                <span className="coverage-req-min-pill">
                                  Mín. {req.minEmployees} {req.minEmployees === 1 ? 'persona' : 'personas'}
                                </span>
                                <div className="coverage-modal__requirement-actions">
                                  <button
                                    type="button"
                                    className="planning-btn planning-btn--secondary"
                                    onClick={(e) => handleStartEdit(req, e.currentTarget)}
                                    aria-label={`Editar requisito ${req.positionName}`}
                                  >
                                    <IconEdit size={14} />
                                    <span>Editar</span>
                                  </button>
                                  <div className="coverage-req-menu-wrap" data-req-action-menu>
                                    <button
                                      type="button"
                                      className="planning-btn planning-btn--secondary planning-btn--icon-only coverage-req-menu-trigger"
                                      aria-haspopup="menu"
                                      aria-expanded={isMenuOpen}
                                      aria-label={`Más acciones para ${req.positionName}`}
                                      onClick={() => setOpenMenuReqId(isMenuOpen ? null : req.id)}
                                    >
                                      <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                                        <circle cx="12" cy="5" r="2" />
                                        <circle cx="12" cy="12" r="2" />
                                        <circle cx="12" cy="19" r="2" />
                                      </svg>
                                    </button>
                                    {isMenuOpen && (
                                      <div className="coverage-req-action-menu" role="menu">
                                        <button
                                          type="button"
                                          role="menuitem"
                                          className="coverage-req-action-menu__item coverage-req-action-menu__item--danger"
                                          onClick={() => {
                                            setOpenMenuReqId(null);
                                            void handleDeleteRequirement(req);
                                          }}
                                        >
                                          <IconClose size={14} />
                                          <span>Eliminar</span>
                                        </button>
                                      </div>
                                    )}
                                  </div>
                                </div>
                              </article>
                            );
                          })}
                        </div>
                      </section>
                    ))}
                  </div>
                )}
              </section>
            </div>
          )}
        </div>
      </div>
    </ModalBackdrop>

    {isFormOpen && (
      <ModalBackdrop
        tone="violet"
        restoreFocus={false}
        className="planning-modal-backdrop coverage-form-backdrop"
        onClose={closeFormDialog}
        onClick={(e) => {
          if (e.target === e.currentTarget) closeFormDialog();
        }}
      >
        <div
          className="planning-modal coverage-form-dialog"
          role="dialog"
          aria-modal="true"
          aria-labelledby="coverage-form-dialog-title"
        >
          <div className="planning-modal__header coverage-form-dialog__header">
            <div className="modal-header__heading">
              <ModalHeaderIcon>
                <IconCalendar size={18} />
              </ModalHeaderIcon>
              <div className="coverage-modal__title-block">
                <h2 id="coverage-form-dialog-title" className="planning-modal__title">
                  {editingRequirement ? 'Editar requisito de dotación' : 'Nuevo requisito de dotación'}
                </h2>
                <p className="coverage-modal__muted">Zona horaria: {timeZone}</p>
              </div>
            </div>
            <button
              type="button"
              className="planning-btn planning-btn--secondary planning-btn--icon-only"
              onClick={closeFormDialog}
              disabled={isSubmittingForm}
              aria-label="Cerrar formulario de requisito"
            >
              <IconClose size={18} />
            </button>
          </div>

          <div className="coverage-form-dialog__body">
            {formError && (
              <div className="planning-alert planning-alert--error" style={{ marginBottom: '12px' }} role="alert">
                <div className="planning-alert__icon">
                  <IconAlertTriangle size={18} />
                </div>
                <div className="planning-alert__content">
                  <div>{formError}</div>
                </div>
              </div>
            )}

            <form className="coverage-modal__form" onSubmit={handleSaveRequirement} noValidate>
              <div className="coverage-form-row-2col">
                <div className="planning-form-group">
                  <label className="planning-form-label" htmlFor="coverage-requirement-position">Puesto</label>
                  <select
                    id="coverage-requirement-position"
                    className="planning-form-input"
                    value={formPositionId}
                    onChange={(e) => {
                      setFormPositionId(e.target.value);
                      if (formPositionError) setFormPositionError(null);
                    }}
                    disabled={isSubmittingForm}
                    required
                  >
                    <option value="">Selecciona un puesto</option>
                    {positions.map((p) => (
                      <option key={p.id} value={p.id}>
                        {p.name} ({p.code})
                      </option>
                    ))}
                  </select>
                  {formPositionError && <span className="coverage-field-error">{formPositionError}</span>}
                </div>

                <div className="planning-form-group">
                  <label className="planning-form-label" htmlFor="coverage-requirement-date">Día</label>
                  <select
                    id="coverage-requirement-date"
                    className="planning-form-input"
                    value={formDate}
                    onChange={(e) => setFormDate(e.target.value)}
                    disabled={isSubmittingForm}
                    required
                  >
                    {weekDays.map((d) => (
                      <option key={d.dateStr} value={d.dateStr}>
                        {d.label}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="coverage-form-row-3col">
                <div className="planning-form-group">
                  <span className="planning-form-label">Inicio</span>
                  <CoverageTimePicker
                    label="inicio"
                    value={formStartTime}
                    onChange={(val) => {
                      setFormStartTime(val);
                      if (formTimeError) setFormTimeError(null);
                    }}
                    disabled={isSubmittingForm}
                  />
                </div>

                <div className="planning-form-group">
                  <span className="planning-form-label">Fin</span>
                  <CoverageTimePicker
                    label="fin"
                    value={formEndTime}
                    onChange={(val) => {
                      setFormEndTime(val);
                      if (formTimeError) setFormTimeError(null);
                    }}
                    disabled={isSubmittingForm}
                  />
                </div>

                <div className="planning-form-group coverage-req-min-field">
                  <label className="planning-form-label" htmlFor="coverage-requirement-minimum">Personas mín.</label>
                  <input
                    id="coverage-requirement-minimum"
                    type="number"
                    min={1}
                    max={99}
                    className="planning-form-input coverage-req-min-input"
                    value={formMinEmployees}
                    onChange={(e) => {
                      setFormMinEmployees(parseInt(e.target.value, 10) || 1);
                      if (formMinError) setFormMinError(null);
                    }}
                    disabled={isSubmittingForm}
                    required
                  />
                  {formMinError && <span className="coverage-field-error">{formMinError}</span>}
                </div>
              </div>
              {formTimeError && <span className="coverage-field-error">{formTimeError}</span>}

              <div className="coverage-modal__form-actions">
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary"
                  onClick={closeFormDialog}
                  disabled={isSubmittingForm}
                >
                  Cancelar
                </button>
                <button
                  type="submit"
                  className="planning-btn planning-btn--primary"
                  disabled={isSubmittingForm}
                >
                  {isSubmittingForm
                    ? 'Guardando…'
                    : editingRequirement
                    ? 'Actualizar requisito'
                    : 'Guardar requisito'}
                </button>
              </div>
            </form>
          </div>
        </div>
      </ModalBackdrop>
    )}
    </>
  );
}
