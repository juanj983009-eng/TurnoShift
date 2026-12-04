import { SuccessNotice } from '../../components/common/SuccessNotice';
import { createElement, useState, useEffect, useCallback, useMemo, useRef, type CSSProperties } from 'react';
import planningHeaderArt from '../../assets/illustrations/headers-3d/planning.png';
import { useAuth } from '../../context/AuthContext';
import { useRouter } from '../../components/routing/Router';
import { scheduleApi } from '../../api/scheduleApi';
import { employeeApi } from '../../api/employeeApi';
import { positionApi } from '../../api/positionApi';
import { organizationApi } from '../../api/organizationApi';
import { ApiProblemError } from '../../types/api';
import { generateIdempotencyKey } from '../../utils/idempotency';
import type {
  WeeklyScheduleStateResponse,
  ScheduleDraftDetailResponse,
  DraftAssignmentItemResponse,
  PublishedShiftItemResponse,
  PublicationPreviewResponse,
  PlannedBreakDto
} from '../../types/schedule';
import type { EmployeeResponse } from '../../types/employee';
import type { PositionResponse } from '../../types/position';
import type { AccessibleSiteDto } from '../../types/organization';
import {
  getMonday,
  addDays,
  getWeekDays,
  formatTimeRange,
  formatDurationMinutes,
  formatWeekRangeReadable,
  formatRestMinutesReadable,
  isoToLocalDateTimeParts,
  getLocalMonthString,
  addMonths
} from '../../utils/dateUtils';
import {
  IconCalendar,
  IconPlus,
  IconEdit,
  IconClose,
  IconAlertTriangle,
  IconCheck,
  IconRefresh,
  IconSearch,
  IconUsers,
  IconDownload,
  IconBookmark,
  IconSparkles
} from '../../components/common/Icons';
import { CreateDraftModal, type CreateDraftOptions } from './CreateDraftModal';
import { DiscardDraftModal } from './DiscardDraftModal';
import { SaveTemplateModal } from './SaveTemplateModal';
import { DraftAssignmentModal } from './DraftAssignmentModal';
import { PublicationPreviewModal } from './PublicationPreviewModal';
import { RotationProjectionModal } from './RotationProjectionModal';
import { AssistedAssignmentModal } from './AssistedAssignmentModal';
import { StaffingCoverageModal } from './StaffingCoverageModal';
import { PendingRegularizationsModal } from './PendingRegularizationsModal';
import {
  PublishedShiftDetailModal,
  type PublishedShiftDetailView
} from './PublishedShiftDetailModal';
import { PlanningSiteSelector } from './PlanningSiteSelector';
import { DatePicker } from '../../components/common/DatePicker';
import { PlanningTimeline } from './PlanningTimeline';
import { buildPositionToneMap, getPositionTone } from './positionColors';
import { PlanningMonthView } from './PlanningMonthView';
import { fetchPlanningWeekData } from '../../utils/weekDataLoader';
import { fetchPlanningMonthData, type PlanningMonthDataResult } from '../../utils/monthDataLoader';
import { certificationApi } from '../../api/certificationApi';
import type { PendingRegularizationsResponse, AffectedPublishedShiftDetail } from '../../types/certification';
import './PlanningPage.css';

export type ScheduleWorkflowState =
  | 'EMPTY'
  | 'INITIAL_DRAFT'
  | 'PUBLISHED'
  | 'REVISION_DRAFT';

interface AlertState {
  type: 'info' | 'error' | 'warning' | 'success';
  title?: string;
  text: string;
}

type PendingPlanningIntent =
  | {
      operation: 'createDraft';
      key: string;
      siteId: string;
      weekStart: string;
      initializeFromCurrentPublication: boolean;
      copyFromPreviousWeek?: boolean;
      expectedSourcePublicationId?: string;
      templateId?: string;
    }
  | {
      operation: 'discardDraft';
      key: string;
      draftId: string;
      expectedDraftLockVersion: number;
    }
  | {
      operation: 'addAssignment';
      key: string;
      draftId: string;
      employeeId: string;
      positionId: string;
      startsAt: string;
      endsAt: string;
      expectedDraftLockVersion: number;
    }
  | {
      operation: 'updateAssignment';
      key: string;
      draftId: string;
      assignmentId: string;
      employeeId: string;
      positionId: string;
      startsAt: string;
      endsAt: string;
      expectedDraftLockVersion: number;
    }
  | {
      operation: 'removeAssignment';
      key: string;
      draftId: string;
      assignmentId: string;
      expectedDraftLockVersion: number;
    }
  | {
      operation: 'publish';
      key: string;
      draftId: string;
      expectedDraftLockVersion: number;
      validationFingerprint: string;
      confirmEmptySchedule: boolean;
      acknowledgedWarningFingerprints: string[];
      changeReason: string | null;
    };

export default function PlanningPage() {
  const { session } = useAuth();
  const { currentPath } = useRouter();
  const timeZone = session?.organization?.timeZone || 'UTC';

  // ── Gestión de Idempotencia y Reintentos tras Fallo de Red ─────────────────
  const pendingIntentRef = useRef<PendingPlanningIntent | null>(null);

  // ── Escala de planificación y navegación ─────────────────────────────────
  const [viewScope, setViewScope] = useState<'week' | 'month'>('week');
  const [currentWeekStart, setCurrentWeekStart] = useState<string>(() => {
    const searchParams = new URLSearchParams(window.location.search);
    const queryWeek = searchParams.get('week') || searchParams.get('weekStart');
    if (queryWeek) {
      return getMonday(queryWeek, session?.organization?.timeZone || 'UTC');
    }
    return getMonday(undefined, session?.organization?.timeZone || 'UTC');
  });
  const [currentMonth, setCurrentMonth] = useState<string>(() =>
    getLocalMonthString(undefined, session?.organization?.timeZone || 'UTC')
  );

  // Sincronizar semana y mes inicial cuando la zona horaria esté disponible
  const initialTzAppliedRef = useRef<boolean>(false);
  useEffect(() => {
    if (session?.organization?.timeZone && !initialTzAppliedRef.current) {
      initialTzAppliedRef.current = true;
      const searchParams = new URLSearchParams(window.location.search);
      const queryWeek = searchParams.get('week') || searchParams.get('weekStart');
      if (queryWeek) {
        setCurrentWeekStart(getMonday(queryWeek, session.organization.timeZone));
      } else {
        setCurrentWeekStart(getMonday(undefined, session.organization.timeZone));
      }
      setCurrentMonth(getLocalMonthString(undefined, session.organization.timeZone));
    }
  }, [session?.organization?.timeZone]);

  const [scheduleState, setScheduleState] = useState<WeeklyScheduleStateResponse | null>(null);
  const [draftDetail, setDraftDetail] = useState<ScheduleDraftDetailResponse | null>(null);
  const [monthData, setMonthData] = useState<PlanningMonthDataResult | null>(null);
  const [employees, setEmployees] = useState<EmployeeResponse[]>([]);
  const [positions, setPositions] = useState<PositionResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [isMonthLoading, setIsMonthLoading] = useState<boolean>(false);
  const [isExporting, setIsExporting] = useState<boolean>(false);
  const [alert, setAlert] = useState<AlertState | null>(null);

  // ── Compromisos pendientes de regularización (Bloque 2) ─────────────────
  const [pendingRegularizations, setPendingRegularizations] = useState<PendingRegularizationsResponse | null>(null);
  const [isPendingRegsModalOpen, setIsPendingRegsModalOpen] = useState<boolean>(false);
  const [pendingTargetShift, setPendingTargetShift] = useState<AffectedPublishedShiftDetail | null>(null);
  const [highlightedAssignmentId, setHighlightedAssignmentId] = useState<string | null>(null);
  const [publishedShiftDetail, setPublishedShiftDetail] = useState<PublishedShiftDetailView | null>(null);
  const gridWrapperRef = useRef<HTMLDivElement | null>(null);

  const fetchPendingRegularizations = useCallback(async () => {
    try {
      const data = await certificationApi.getPendingRegularizations();
      setPendingRegularizations(data);
    } catch {
      // Endpoint opcional o usuario sin permisos
    }
  }, []);

  const resolveShiftWeekStart = useCallback(
    (shift: AffectedPublishedShiftDetail) => {
      if (shift.shiftStartsAt) {
        const parsed = new Date(shift.shiftStartsAt);
        if (!Number.isNaN(parsed.getTime())) {
          return getMonday(parsed, timeZone);
        }
      }
      return shift.weekStart;
    },
    [timeZone]
  );

  const handleNavigateToRegularization = (shift: AffectedPublishedShiftDetail) => {
    const targetWeekStart = resolveShiftWeekStart(shift);
    const targetEmp = allEmployees.find((emp) => emp.id === shift.employeeId);

    if (selectedPositionFilter !== 'ALL' && (!targetEmp || targetEmp.positionId !== selectedPositionFilter)) {
      setSelectedPositionFilter('ALL');
    }
    if (searchQuery.trim().length > 0) {
      const q = searchQuery.trim().toLowerCase();
      const matchesEmp = targetEmp
        ? targetEmp.displayName.toLowerCase().includes(q) ||
          (targetEmp.code ? targetEmp.code.toLowerCase().includes(q) : false)
        : shift.employeeName.toLowerCase().includes(q);
      if (!matchesEmp) {
        setSearchQuery('');
      }
    }

    setSelectedSiteId(shift.siteId);
    setCurrentWeekStart(targetWeekStart);
    setViewScope('week');
    setPlanningView('grid');
    setPendingTargetShift(shift);
    setIsPendingRegsModalOpen(false);
  };

  // ── Sedes accesibles y selección explícita (Bloque 1 - Multisede) ─────────
  const [accessibleSites, setAccessibleSites] = useState<AccessibleSiteDto[]>([]);
  const [selectedSiteId, setSelectedSiteId] = useState<string | null>(null);
  const [isSitesLoading, setIsSitesLoading] = useState<boolean>(true);

  // Carga inicial de sedes accesibles para el usuario autenticado
  useEffect(() => {
    let isCancelled = false;
    setIsSitesLoading(true);

    organizationApi
      .listAccessibleSites()
      .then((sites) => {
        if (isCancelled) return;
        setAccessibleSites(sites);
        setIsSitesLoading(false);
        if (sites.length > 0) {
          const searchParams = new URLSearchParams(window.location.search);
          const querySiteId = searchParams.get('siteId');
          if (querySiteId && sites.some((s) => s.id === querySiteId)) {
            setSelectedSiteId(querySiteId);
          } else {
            if (querySiteId) {
              setAlert({
                type: 'warning',
                title: 'Sede fuera de alcance',
                text: 'La sede solicitada en el enlace no está dentro de tu ámbito de supervisión o no está activa.'
              });
            }
            const primarySite = sites.find((s) => s.isPrimary) ?? sites[0];
            setSelectedSiteId(primarySite.id);
          }
        }
      })
      .catch((err: unknown) => {
        if (isCancelled) return;
        setIsSitesLoading(false);
        setAlert({
          type: 'error',
          title: 'Error de acceso a sedes',
          text:
            err instanceof ApiProblemError
              ? err.detail || err.title
              : 'No se pudieron consultar las sedes accesibles para tu cuenta.'
        });
      });

    return () => {
      isCancelled = true;
    };
  }, []);

  // Sincronizar parámetros de navegación en URL (?siteId=...&week=...)
  useEffect(() => {
    if (accessibleSites.length === 0) return;

    const searchParams = new URLSearchParams(window.location.search);
    const querySiteId = searchParams.get('siteId');
    const queryWeek = searchParams.get('week') || searchParams.get('weekStart');

    if (queryWeek) {
      const calculatedMonday = getMonday(queryWeek, timeZone);
      setCurrentWeekStart((prev) => (prev !== calculatedMonday ? calculatedMonday : prev));
      setViewScope('week');
    }

    if (querySiteId) {
      const isAccessible = accessibleSites.some((s) => s.id === querySiteId);
      if (isAccessible) {
        setSelectedSiteId((prev) => (prev !== querySiteId ? querySiteId : prev));
      } else {
        setAlert({
          type: 'warning',
          title: 'Sede fuera de alcance',
          text: 'La sede solicitada no está dentro de tu ámbito de supervisión o no está activa.'
        });
      }
    }
  }, [currentPath, accessibleSites, timeZone]);

  const selectedSite = useMemo(
    () => accessibleSites.find((s) => s.id === selectedSiteId) ?? null,
    [accessibleSites, selectedSiteId]
  );

  // ── Filtros de búsqueda local y puesto ────────────────────────────────────
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [planningView, setPlanningView] = useState<'grid' | 'timeline'>('grid');
  const [selectedPositionFilter, setSelectedPositionFilter] = useState<string>('ALL');

  // ── Modales ───────────────────────────────────────────────────────────────
  const [isCreateModalOpen, setIsCreateModalOpen] = useState<boolean>(false);
  const [isDiscardModalOpen, setIsDiscardModalOpen] = useState<boolean>(false);
  const [isSaveTemplateModalOpen, setIsSaveTemplateModalOpen] = useState<boolean>(false);
  const [isAssignmentModalOpen, setIsAssignmentModalOpen] = useState<boolean>(false);
  const [isCoverageModalOpen, setIsCoverageModalOpen] = useState<boolean>(false);
  const [assignmentToEdit, setAssignmentToEdit] = useState<DraftAssignmentItemResponse | null>(null);
  const [assignmentCellDefault, setAssignmentCellDefault] = useState<{
    employeeId: string | null;
    date: string | null;
  }>({ employeeId: null, date: null });

  const [isPreviewModalOpen, setIsPreviewModalOpen] = useState<boolean>(false);
  const [isRotationProjModalOpen, setIsRotationProjModalOpen] = useState<boolean>(false);
  const [isAssistedModalOpen, setIsAssistedModalOpen] = useState<boolean>(false);
  const [previewData, setPreviewData] = useState<PublicationPreviewResponse | null>(null);
  const [isPreviewLoading, setIsPreviewLoading] = useState<boolean>(false);
  const [previewError, setPreviewError] = useState<string | null>(null);

  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);

  // Identificador secuencial único por solicitud para descartar respuestas desfasadas
  const requestIdRef = useRef<number>(0);
  const monthRequestIdRef = useRef<number>(0);

  // ── Carga del estado semanal y catálogos ──────────────────────────────────
  const loadWeekData = useCallback(async (weekStart: string, siteId?: string) => {
    const targetSiteId = siteId ?? selectedSiteId;
    if (!targetSiteId) {
      setIsLoading(false);
      return;
    }

    const requestId = ++requestIdRef.current;
    setIsLoading(true);
    setAlert(null);
    setScheduleState(null);
    setDraftDetail(null);

    try {
      const result = await fetchPlanningWeekData(
        weekStart,
        requestId,
        (id) => id === requestIdRef.current,
        {
          getWeeklySchedule: (ws) => scheduleApi.getWeeklySchedule(ws, targetSiteId),
          getScheduleDraft: (id) => scheduleApi.getScheduleDraft(id),
          getEmployees: () => employeeApi.getEmployees(true),
          getPositions: () => positionApi.getPositions(true)
        }
      );

      if (requestId !== requestIdRef.current || !result) {
        return;
      }

      setScheduleState(result.scheduleState);
      setDraftDetail(result.draftDetail);
      setEmployees(result.employees);
      setPositions(result.positions);
    } catch (err: unknown) {
      if (requestId !== requestIdRef.current) {
        return;
      }
      setScheduleState(null);
      setDraftDetail(null);
      if (err instanceof ApiProblemError) {
        setAlert({
          type: 'error',
          title: err.title,
          text: err.detail || 'Error al cargar la información de planificación.'
        });
      } else {
        setAlert({
          type: 'error',
          title: 'Error de conexión',
          text: 'No se pudo conectar con el servidor. Revisa tu red.'
        });
      }
    } finally {
      if (requestId === requestIdRef.current) {
        setIsLoading(false);
        fetchPendingRegularizations();
      }
    }
  }, [selectedSiteId, fetchPendingRegularizations]);

  // ── Carga del estado mensual consolidado ───────────────────────────────────
  const loadMonthData = useCallback(async (yearMonth: string, siteId?: string) => {
    const targetSiteId = siteId ?? selectedSiteId;
    if (!targetSiteId) {
      setIsMonthLoading(false);
      return;
    }

    const reqId = ++monthRequestIdRef.current;
    setIsMonthLoading(true);
    setAlert(null);

    try {
      const result = await fetchPlanningMonthData(
        yearMonth,
        timeZone,
        reqId,
        (id) => id === monthRequestIdRef.current,
        {
          getWeeklySchedule: (ws) => scheduleApi.getWeeklySchedule(ws, targetSiteId),
          getScheduleDraft: (id) => scheduleApi.getScheduleDraft(id),
          getEmployees: () => employeeApi.getEmployees(true),
          getPositions: () => positionApi.getPositions(true)
        }
      );

      if (reqId !== monthRequestIdRef.current || !result) {
        return;
      }

      setMonthData(result);
      setEmployees(result.employees);
      setPositions(result.positions);
    } catch (err: unknown) {
      if (reqId !== monthRequestIdRef.current) {
        return;
      }
      setMonthData(null);
      if (err instanceof ApiProblemError) {
        setAlert({
          type: 'error',
          title: err.title,
          text: err.detail || 'Error al cargar la información de planificación mensual.'
        });
      } else {
        setAlert({
          type: 'error',
          title: 'Error de conexión',
          text: 'No se pudo conectar con el servidor para consultar el mes.'
        });
      }
    } finally {
      if (reqId === monthRequestIdRef.current) {
        setIsMonthLoading(false);
      }
    }
  }, [selectedSiteId, timeZone]);

  useEffect(() => {
    if (!highlightedAssignmentId) return;
    const timer = window.setTimeout(() => {
      setHighlightedAssignmentId(null);
    }, 3200);
    return () => window.clearTimeout(timer);
  }, [highlightedAssignmentId]);

  useEffect(() => {
    if (viewScope === 'week' && selectedSiteId) {
      loadWeekData(currentWeekStart, selectedSiteId);
    }
  }, [viewScope, currentWeekStart, selectedSiteId, loadWeekData]);

  useEffect(() => {
    if (viewScope === 'month' && selectedSiteId) {
      loadMonthData(currentMonth, selectedSiteId);
    }
  }, [viewScope, currentMonth, selectedSiteId, loadMonthData]);

  // Limpiar modales y previsualizaciones al cambiar de semana o sede
  useEffect(() => {
    setIsAssistedModalOpen(false);
    setIsRotationProjModalOpen(false);
  }, [currentWeekStart, selectedSiteId]);

  // Cambio reactivo de sede seleccionada
  const handleSiteChange = (newSiteId: string) => {
    if (newSiteId === selectedSiteId) return;

    // Descartar peticiones en vuelo previas
    requestIdRef.current++;
    monthRequestIdRef.current++;
    pendingIntentRef.current = null;

    // Limpiar contexto previo
    setScheduleState(null);
    setDraftDetail(null);
    setMonthData(null);
    setAlert(null);

    setSelectedSiteId(newSiteId);
  };

  // ── Navegación de semanas y meses ─────────────────────────────────────────
  const handlePrevWeek = () => setCurrentWeekStart((prev) => addDays(prev, -7));
  const handleNextWeek = () => setCurrentWeekStart((prev) => addDays(prev, 7));
  const handleCurrentWeek = () => setCurrentWeekStart(getMonday(undefined, timeZone));
  const handlePrevMonth = () => setCurrentMonth((prev) => addMonths(prev, -1));
  const handleNextMonth = () => setCurrentMonth((prev) => addMonths(prev, 1));
  const handleCurrentMonth = () => setCurrentMonth(getLocalMonthString(undefined, timeZone));

  const handleSelectWeekFromMonth = (weekStart: string) => {
    setCurrentWeekStart(weekStart);
    setViewScope('week');
    loadWeekData(weekStart);
  };

  const institutionalTodayMonth = useMemo(() => {
    return getLocalMonthString(undefined, timeZone);
  }, [timeZone]);
  const isCurrentMonth = currentMonth === institutionalTodayMonth;

  const weekDays = useMemo(() => getWeekDays(currentWeekStart), [currentWeekStart]);
  const weekEndStr = addDays(currentWeekStart, 6);

  // ── Mapas rápidos para nombres ───────────────────────────────────────────
  const positionsMap = useMemo(() => {
    const map = new Map<string, PositionResponse>();
    positions.forEach((p) => map.set(p.id, p));
    return map;
  }, [positions]);
  const positionTonesMap = useMemo(() => buildPositionToneMap(positions), [positions]);

  // Lista combinada de colaboradores (activos + con turnos en esta semana)
  const allEmployees = useMemo(() => {
    const map = new Map<
      string,
      {
        id: string;
        code?: string;
        displayName: string;
        positionId?: string;
        positionName?: string;
      }
    >();

    employees.forEach((emp) => {
      const pos = positionsMap.get(emp.positionId);
      map.set(emp.id, {
        id: emp.id,
        code: emp.code,
        displayName: emp.displayName,
        positionId: emp.positionId,
        positionName: pos?.name
      });
    });

    if (draftDetail) {
      draftDetail.assignments.forEach((a) => {
        if (!map.has(a.employeeId)) {
          const emp = employees.find((e) => e.id === a.employeeId);
          const pos = positionsMap.get(a.positionId);
          map.set(a.employeeId, {
            id: a.employeeId,
            code: emp?.code,
            displayName: emp?.displayName || `Colaborador (${a.employeeId.slice(0, 8)})`,
            positionId: emp?.positionId || a.positionId,
            positionName: pos?.name
          });
        }
      });
    } else if (scheduleState?.publishedShifts) {
      scheduleState.publishedShifts.forEach((s) => {
        if (!map.has(s.employeeId)) {
          const emp = employees.find((e) => e.id === s.employeeId);
          map.set(s.employeeId, {
            id: s.employeeId,
            code: emp?.code,
            displayName: s.employeeNameSnapshot || emp?.displayName || `Colaborador (${s.employeeId.slice(0, 8)})`,
            positionId: emp?.positionId || s.positionId,
            positionName: s.positionNameSnapshot
          });
        }
      });
    }

    return Array.from(map.values()).sort((a, b) => a.displayName.localeCompare(b.displayName));
  }, [employees, positionsMap, draftDetail, scheduleState]);

  // Filtrado local reactivo por búsqueda (nombre o código) y puesto operativo
  const filteredEmployees = useMemo(() => {
    const query = searchQuery.trim().toLowerCase();
    return allEmployees.filter((emp) => {
      if (selectedPositionFilter !== 'ALL' && emp.positionId !== selectedPositionFilter) {
        return false;
      }
      if (query.length > 0) {
        const matchesName = emp.displayName.toLowerCase().includes(query);
        const matchesCode = emp.code ? emp.code.toLowerCase().includes(query) : false;
        if (!matchesName && !matchesCode) {
          return false;
        }
      }
      return true;
    });
  }, [allEmployees, searchQuery, selectedPositionFilter]);

  // ── Operaciones de Borrador ───────────────────────────────────────────────

  // 1. Crear borrador
  const handleCreateDraft = async (options: CreateDraftOptions | boolean) => {
    if (!selectedSiteId || isSubmitting) return;

    if (selectedSite?.isPlanningLocked) {
      setAlert({
        type: 'warning',
        title: 'Planificación bloqueada',
        text: 'La planificación en sedes secundarias está bloqueada hasta la Entrega 1.4.'
      });
      return;
    }

    setIsSubmitting(true);
    setAlert(null);

    const initFromPub = typeof options === 'boolean'
      ? options
      : options.initializeFromCurrentPublication;
    const copyFromPrev = typeof options === 'boolean'
      ? false
      : options.copyFromPreviousWeek;
    const expectedSourcePubId = typeof options === 'boolean'
      ? undefined
      : options.expectedSourcePublicationId;
    const templateId = typeof options === 'boolean'
      ? undefined
      : options.templateId;

    const pending = pendingIntentRef.current;
    let idempotencyKey: string;
    if (
      pending &&
      pending.operation === 'createDraft' &&
      pending.siteId === selectedSiteId &&
      pending.weekStart === currentWeekStart &&
      pending.initializeFromCurrentPublication === initFromPub &&
      pending.copyFromPreviousWeek === copyFromPrev &&
      pending.expectedSourcePublicationId === expectedSourcePubId &&
      pending.templateId === templateId
    ) {
      idempotencyKey = pending.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntentRef.current = {
        operation: 'createDraft',
        key: idempotencyKey,
        siteId: selectedSiteId,
        weekStart: currentWeekStart,
        initializeFromCurrentPublication: initFromPub,
        copyFromPreviousWeek: copyFromPrev,
        expectedSourcePublicationId: expectedSourcePubId,
        templateId
      };
    }

    try {
      await scheduleApi.createScheduleDraft({
        siteId: selectedSiteId,
        weekStart: currentWeekStart,
        initializeFromCurrentPublication: initFromPub,
        copyFromPreviousWeek: copyFromPrev,
        expectedSourcePublicationId: expectedSourcePubId,
        templateId
      }, idempotencyKey);

      pendingIntentRef.current = null;
      setIsCreateModalOpen(false);
      setAlert({
        type: 'success',
        text: templateId
          ? 'Borrador creado exitosamente a partir de la plantilla. Revisa los turnos y la validación antes de publicar.'
          : copyFromPrev
          ? 'Borrador creado exitosamente con los turnos de la semana anterior. Revisa los turnos y la validación antes de publicar.'
          : 'Borrador de planificación creado exitosamente.'
      });
      await loadWeekData(currentWeekStart);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError && err.isNetworkError) {
        setAlert({
          type: 'warning',
          title: 'Fallo de red — Resultado incierto',
          text: 'No se pudo confirmar la creación del borrador con el servidor. Al reintentar la operación se evitarán duplicados automáticamente.'
        });
      } else {
        pendingIntentRef.current = null;
        if (err instanceof ApiProblemError) {
          if (err.code === 'PREVIOUS_WEEK_NOT_PUBLISHED') {
            setAlert({
              type: 'error',
              title: 'Semana anterior no publicada',
              text: err.detail || 'La semana anterior no cuenta con una publicación oficial vigente para copiar.'
            });
          } else if (err.code === 'PUBLICATION_CHANGED') {
            setAlert({
              type: 'warning',
              title: 'Publicación modificada',
              text: err.detail || 'La publicación oficial de la semana anterior ha cambiado. Actualiza la pantalla antes de copiar.'
            });
          } else if (err.code === 'TIMEZONE_TRANSITION_CONFLICT') {
            setAlert({
              type: 'error',
              title: 'Conflicto por cambio de horario de verano',
              text: err.detail || 'Uno de los turnos copiados coincide con una hora inexistente o ambigua en la zona horaria.'
            });
          } else if (err.code === 'TEMPLATE_NOT_FOUND') {
            setAlert({
              type: 'error',
              title: 'Plantilla no encontrada',
              text: err.detail || 'La plantilla seleccionada ya no existe en el sistema.'
            });
          } else if (err.code === 'SCHEDULE_ALREADY_PUBLISHED') {
            setAlert({
              type: 'error',
              title: 'Semana ya publicada',
              text: err.detail || 'No se puede aplicar una plantilla sobre una semana que ya tiene una publicación vigente.'
            });
          } else {
            setAlert({
              type: 'error',
              title: err.title,
              text: err.detail || 'No se pudo crear el borrador.'
            });
          }
        }
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // 2. Descartar borrador
  const handleDiscardDraft = async () => {
    if (!draftDetail || isSubmitting) return;
    setIsSubmitting(true);
    setAlert(null);

    const pending = pendingIntentRef.current;
    let idempotencyKey: string;
    if (
      pending &&
      pending.operation === 'discardDraft' &&
      pending.draftId === draftDetail.id &&
      pending.expectedDraftLockVersion === draftDetail.lockVersion
    ) {
      idempotencyKey = pending.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntentRef.current = {
        operation: 'discardDraft',
        key: idempotencyKey,
        draftId: draftDetail.id,
        expectedDraftLockVersion: draftDetail.lockVersion
      };
    }

    try {
      await scheduleApi.discardScheduleDraft(draftDetail.id, {
        expectedDraftLockVersion: draftDetail.lockVersion
      }, idempotencyKey);

      pendingIntentRef.current = null;
      setIsDiscardModalOpen(false);
      setAlert({
        type: 'info',
        text: 'El borrador fue descartado exitosamente.'
      });
      await loadWeekData(currentWeekStart);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError && err.isNetworkError) {
        setAlert({
          type: 'warning',
          title: 'Fallo de red — Resultado incierto',
          text: 'No se pudo confirmar el descarte del borrador. Al reintentar la operación se evitarán duplicados automáticamente.'
        });
      } else {
        pendingIntentRef.current = null;
        if (err instanceof ApiProblemError) {
          setAlert({
            type: 'error',
            title: err.title,
            text: err.detail || 'No se pudo descartar el borrador.'
          });
        }
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // 3. Añadir o editar asignación
  const handleSaveAssignment = async (data: {
    employeeId: string;
    positionId: string;
    startsAt: string;
    endsAt: string;
    plannedBreaks?: PlannedBreakDto[];
  }) => {
    if (!draftDetail || isSubmitting) return;
    setIsSubmitting(true);

    const pending = pendingIntentRef.current;
    let idempotencyKey: string;

    if (assignmentToEdit) {
      if (
        pending &&
        pending.operation === 'updateAssignment' &&
        pending.draftId === draftDetail.id &&
        pending.assignmentId === assignmentToEdit.id &&
        pending.employeeId === data.employeeId &&
        pending.positionId === data.positionId &&
        pending.startsAt === data.startsAt &&
        pending.endsAt === data.endsAt &&
        pending.expectedDraftLockVersion === draftDetail.lockVersion
      ) {
        idempotencyKey = pending.key;
      } else {
        idempotencyKey = generateIdempotencyKey();
        pendingIntentRef.current = {
          operation: 'updateAssignment',
          key: idempotencyKey,
          draftId: draftDetail.id,
          assignmentId: assignmentToEdit.id,
          employeeId: data.employeeId,
          positionId: data.positionId,
          startsAt: data.startsAt,
          endsAt: data.endsAt,
          expectedDraftLockVersion: draftDetail.lockVersion
        };
      }
    } else {
      if (
        pending &&
        pending.operation === 'addAssignment' &&
        pending.draftId === draftDetail.id &&
        pending.employeeId === data.employeeId &&
        pending.positionId === data.positionId &&
        pending.startsAt === data.startsAt &&
        pending.endsAt === data.endsAt &&
        pending.expectedDraftLockVersion === draftDetail.lockVersion
      ) {
        idempotencyKey = pending.key;
      } else {
        idempotencyKey = generateIdempotencyKey();
        pendingIntentRef.current = {
          operation: 'addAssignment',
          key: idempotencyKey,
          draftId: draftDetail.id,
          employeeId: data.employeeId,
          positionId: data.positionId,
          startsAt: data.startsAt,
          endsAt: data.endsAt,
          expectedDraftLockVersion: draftDetail.lockVersion
        };
      }
    }

    try {
      if (assignmentToEdit) {
        const updated = await scheduleApi.updateDraftAssignment(
          draftDetail.id,
          assignmentToEdit.id,
          {
            ...data,
            expectedDraftLockVersion: draftDetail.lockVersion
          },
          idempotencyKey
        );
        pendingIntentRef.current = null;
        setDraftDetail(updated);
      } else {
        const updated = await scheduleApi.addDraftAssignment(
          draftDetail.id,
          {
            ...data,
            expectedDraftLockVersion: draftDetail.lockVersion
          },
          idempotencyKey
        );
        pendingIntentRef.current = null;
        setDraftDetail(updated);
      }
      setIsAssignmentModalOpen(false);
      setAssignmentToEdit(null);
      setAlert({
        type: 'success',
        text: assignmentToEdit ? 'Turno modificado exitosamente.' : 'Turno añadido al borrador.'
      });
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          throw new Error('Fallo de red: no se pudo guardar el turno. Puedes reintentar conservando la clave segura.');
        }
        pendingIntentRef.current = null;
        if (err.code === 'CONCURRENT_MODIFICATION') {
          setAlert({
            type: 'warning',
            title: 'Modificación concurrente',
            text: 'El borrador fue modificado por otro usuario. Se recargaron los datos más recientes.'
          });
          await loadWeekData(currentWeekStart);
        }
      } else {
        pendingIntentRef.current = null;
      }
      throw err;
    } finally {
      setIsSubmitting(false);
    }
  };

  // 4. Eliminar asignación
  const handleRemoveAssignment = async (assignmentId: string) => {
    if (!draftDetail || isSubmitting) return;
    if (!window.confirm('¿Deseas eliminar este turno del borrador?')) return;

    setAlert(null);
    setIsSubmitting(true);

    const pending = pendingIntentRef.current;
    let idempotencyKey: string;
    if (
      pending &&
      pending.operation === 'removeAssignment' &&
      pending.draftId === draftDetail.id &&
      pending.assignmentId === assignmentId &&
      pending.expectedDraftLockVersion === draftDetail.lockVersion
    ) {
      idempotencyKey = pending.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntentRef.current = {
        operation: 'removeAssignment',
        key: idempotencyKey,
        draftId: draftDetail.id,
        assignmentId,
        expectedDraftLockVersion: draftDetail.lockVersion
      };
    }

    try {
      const updated = await scheduleApi.removeDraftAssignment(
        draftDetail.id,
        assignmentId,
        { expectedDraftLockVersion: draftDetail.lockVersion },
        idempotencyKey
      );
      pendingIntentRef.current = null;
      setDraftDetail(updated);
      setAlert({
        type: 'info',
        text: 'Turno removido del borrador.'
      });
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setAlert({
            type: 'warning',
            title: 'Fallo de red — Resultado incierto',
            text: 'No se pudo confirmar la eliminación del turno. Al reintentar la operación se evitarán duplicados automáticamente.'
          });
        } else {
          pendingIntentRef.current = null;
          if (err.code === 'CONCURRENT_MODIFICATION') {
            setAlert({
              type: 'warning',
              title: 'Cambios concurrentes detectados',
              text: 'Otro usuario o proceso modificó el borrador. Se han recargado los datos más recientes.'
            });
            await loadWeekData(currentWeekStart);
          } else {
            setAlert({
              type: 'error',
              title: err.title,
              text: err.detail || 'No se pudo eliminar el turno.'
            });
          }
        }
      } else {
        pendingIntentRef.current = null;
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // 5. Previsualización y validación de reglas
  const handleOpenPreview = async () => {
    if (!draftDetail) return;
    setIsPreviewModalOpen(true);
    setIsPreviewLoading(true);
    setPreviewError(null);
    try {
      const data = await scheduleApi.previewSchedulePublication(draftDetail.id);
      setPreviewData(data);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setPreviewError(err.detail || err.title);
      } else {
        setPreviewError('Error de red al consultar la previsualización.');
      }
    } finally {
      setIsPreviewLoading(false);
    }
  };

  const handleRefreshPreview = async () => {
    if (!draftDetail) return;
    setIsPreviewLoading(true);
    setPreviewError(null);
    try {
      const data = await scheduleApi.previewSchedulePublication(draftDetail.id);
      setPreviewData(data);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setPreviewError(err.detail || err.title);
      }
    } finally {
      setIsPreviewLoading(false);
    }
  };

  // 6. Publicación del horario
  const handlePublish = async (payload: {
    validationFingerprint: string;
    confirmEmptySchedule: boolean;
    acknowledgedWarningFingerprints: string[];
    changeReason: string | null;
  }) => {
    if (!draftDetail || isSubmitting) return;
    setIsSubmitting(true);
    setPreviewError(null);

    const sortedFps = [...payload.acknowledgedWarningFingerprints].sort();
    const pending = pendingIntentRef.current;
    let idempotencyKey: string;
    if (
      pending &&
      pending.operation === 'publish' &&
      pending.draftId === draftDetail.id &&
      pending.expectedDraftLockVersion === draftDetail.lockVersion &&
      pending.validationFingerprint === payload.validationFingerprint &&
      pending.confirmEmptySchedule === payload.confirmEmptySchedule &&
      (pending.changeReason || null) === (payload.changeReason || null) &&
      pending.acknowledgedWarningFingerprints.length === sortedFps.length &&
      pending.acknowledgedWarningFingerprints.every((f, i) => f === sortedFps[i])
    ) {
      idempotencyKey = pending.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntentRef.current = {
        operation: 'publish',
        key: idempotencyKey,
        draftId: draftDetail.id,
        expectedDraftLockVersion: draftDetail.lockVersion,
        validationFingerprint: payload.validationFingerprint,
        confirmEmptySchedule: payload.confirmEmptySchedule,
        acknowledgedWarningFingerprints: sortedFps,
        changeReason: payload.changeReason || null
      };
    }

    try {
      const pubResult = await scheduleApi.publishScheduleDraft(
        draftDetail.id,
        {
          expectedDraftLockVersion: draftDetail.lockVersion,
          validationFingerprint: payload.validationFingerprint,
          confirmEmptySchedule: payload.confirmEmptySchedule,
          acknowledgedWarningFingerprints: payload.acknowledgedWarningFingerprints,
          changeReason: payload.changeReason
        },
        idempotencyKey
      );

      pendingIntentRef.current = null;
      setIsPreviewModalOpen(false);
      setAlert({
        type: 'success',
        title: 'Horario publicado exitosamente',
        text: `El horario de la semana (Versión ${pubResult.publicationNumber}) ya está publicado y disponible para el equipo con ${pubResult.assignmentCount} turnos aprobados.`
      });
      await loadWeekData(currentWeekStart);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setPreviewError(
            'Error de conexión al intentar publicar. Al reintentar la operación se evitará una publicación duplicada.'
          );
        } else {
          pendingIntentRef.current = null;
          if (err.code === 'VALIDATION_FINGERPRINT_MISMATCH') {
            setPreviewError('El borrador sufrió cambios mientras se validaba. Vuelve a previsualizar antes de publicar.');
            await handleRefreshPreview();
          } else if (err.code === 'CONCURRENT_MODIFICATION') {
            setPreviewError('El borrador fue modificado por otro usuario. Cierra el modal para ver los cambios actualizados.');
            await loadWeekData(currentWeekStart);
          } else if (err.code === 'DRAFT_OUTDATED') {
            setPreviewError('El borrador ha quedado desactualizado debido a una publicación posterior.');
          } else {
            setPreviewError(err.detail || err.title);
          }
        }
      } else {
        pendingIntentRef.current = null;
        setPreviewError('Error inesperado al intentar publicar.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // ── Exportación a Excel (.xlsx) de la publicación oficial ────────────────
  const handleExportExcel = async () => {
    if (isExporting || !scheduleState?.currentPublication || !selectedSiteId) return;
    setIsExporting(true);
    setAlert(null);
    try {
      await scheduleApi.exportWeeklySchedule(
        currentWeekStart,
        selectedSiteId,
        scheduleState.currentPublication.id
      );
      setAlert({
        type: 'success',
        title: 'Horario exportado',
        text: 'El archivo Excel (.xlsx) de la publicación oficial se ha descargado exitosamente.'
      });
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.code === 'PUBLICATION_CHANGED') {
          setAlert({
            type: 'warning',
            title: 'Publicación modificada',
            text: err.detail || 'La publicación oficial del horario ha cambiado en el servidor. Actualiza la pantalla antes de exportar.'
          });
        } else if (err.code === 'NO_PUBLISHED_SCHEDULE') {
          setAlert({
            type: 'error',
            title: 'Sin publicación oficial',
            text: err.detail || 'No existe una publicación oficial vigente para la semana seleccionada.'
          });
        } else {
          setAlert({
            type: 'error',
            title: err.title || 'Error al exportar',
            text: err.detail || 'Ocurrió un error al generar la exportación en Excel.'
          });
        }
      } else {
        setAlert({
          type: 'error',
          title: 'Error de red',
          text: 'No se pudo conectar con el servidor para descargar el archivo Excel.'
        });
      }
    } finally {
      setIsExporting(false);
    }
  };

  // ── Helper para turnos por celda y estado del flujo ─────────────────────
  const hasActiveDraft = draftDetail !== null && draftDetail.status === 'BORRADOR';
  const isDraftOutdated = scheduleState?.isDraftOutdated || draftDetail?.isOutdated || false;

  useEffect(() => {
    if (!pendingTargetShift || isLoading || viewScope !== 'week' || planningView !== 'grid') {
      return;
    }

    const expectedWeekStart = resolveShiftWeekStart(pendingTargetShift);
    if (
      selectedSiteId !== pendingTargetShift.siteId ||
      currentWeekStart !== expectedWeekStart ||
      !scheduleState ||
      (scheduleState.schedule &&
        (scheduleState.schedule.siteId !== pendingTargetShift.siteId ||
          scheduleState.schedule.weekStart !== expectedWeekStart))
    ) {
      return;
    }

    const loadedShifts =
      hasActiveDraft && draftDetail
        ? draftDetail.assignments
        : (scheduleState.publishedShifts ?? []);

    const exists = loadedShifts.some((s) => s.assignmentId === pendingTargetShift.assignmentId);
    if (!exists) {
      setAlert({
        type: 'warning',
        title: 'Turno no disponible',
        text: `El turno de ${pendingTargetShift.employeeName} ya no se encuentra disponible en el cuadrante publicado de esta semana.`
      });
      setPendingTargetShift(null);
      return;
    }

    const frameId = window.requestAnimationFrame(() => {
      const container = gridWrapperRef.current;
      const targetEl = container?.querySelector<HTMLElement>(
        `[data-assignment-id="${pendingTargetShift.assignmentId}"]`
      );
      if (targetEl) {
        targetEl.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'center' });
        setHighlightedAssignmentId(pendingTargetShift.assignmentId);
        setPublishedShiftDetail({
          assignmentId: pendingTargetShift.assignmentId,
          employeeName: pendingTargetShift.employeeName,
          positionName: pendingTargetShift.positionName,
          siteName: pendingTargetShift.siteName,
          startsAt: pendingTargetShift.shiftStartsAt,
          endsAt: pendingTargetShift.shiftEndsAt,
          incident: pendingTargetShift
        });
        setPendingTargetShift(null);
      }
    });

    return () => window.cancelAnimationFrame(frameId);
  }, [
    pendingTargetShift,
    isLoading,
    viewScope,
    planningView,
    selectedSiteId,
    currentWeekStart,
    scheduleState,
    hasActiveDraft,
    draftDetail,
    filteredEmployees,
    resolveShiftWeekStart
  ]);

  const workflowState: ScheduleWorkflowState = useMemo(() => {
    if (hasActiveDraft) {
      if (draftDetail?.basePublicationId || scheduleState?.currentPublication) {
        return 'REVISION_DRAFT';
      }
      return 'INITIAL_DRAFT';
    }
    if (scheduleState?.currentPublication) {
      return 'PUBLISHED';
    }
    return 'EMPTY';
  }, [hasActiveDraft, draftDetail, scheduleState]);

  const getShiftsForCell = (empId: string, dayDate: string) => {
    if (hasActiveDraft && draftDetail) {
      return draftDetail.assignments.filter((a) => {
        if (a.employeeId !== empId) return false;
        const localParts = isoToLocalDateTimeParts(a.startsAt, timeZone);
        return localParts.date === dayDate;
      });
    }

    if (scheduleState?.publishedShifts) {
      return scheduleState.publishedShifts.filter((s) => {
        if (s.employeeId !== empId) return false;
        const localParts = isoToLocalDateTimeParts(s.startsAt, timeZone);
        return localParts.date === dayDate;
      });
    }

    return [];
  };

  // Cálculo de minutos planificados semanales por colaborador
  const getPlannedMinutesForEmployee = (empId: string): number => {
    if (hasActiveDraft && draftDetail) {
      return draftDetail.assignments
        .filter((a) => a.employeeId === empId)
        .reduce((sum, a) => {
          const diffMs = new Date(a.endsAt).getTime() - new Date(a.startsAt).getTime();
          return sum + Math.round(diffMs / 60000);
        }, 0);
    }

    if (scheduleState?.publishedShifts) {
      return scheduleState.publishedShifts
        .filter((s) => s.employeeId === empId)
        .reduce((sum, s) => {
          const diffMs = new Date(s.endsAt).getTime() - new Date(s.startsAt).getTime();
          return sum + Math.round(diffMs / 60000);
        }, 0);
    }

    return 0;
  };

  const pageRef = useRef<HTMLDivElement | null>(null);
  const [contentViewportHeight, setContentViewportHeight] = useState<number | null>(null);

  useEffect(() => {
    if (viewScope !== 'week') return;
    const pageEl = pageRef.current;
    if (!pageEl) return;
    const contentEl = pageEl.closest('.app-layout__content') as HTMLElement | null;
    if (!contentEl) return;

    const updateHeight = () => {
      const style = window.getComputedStyle(contentEl);
      const paddingTop = Number.parseFloat(style.paddingTop) || 0;
      const paddingBottom = Number.parseFloat(style.paddingBottom) || 0;
      const available = Math.max(240, Math.floor(contentEl.clientHeight - paddingTop - paddingBottom));
      setContentViewportHeight((prev) => (prev === available ? prev : available));
    };

    updateHeight();
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', updateHeight);
      return () => window.removeEventListener('resize', updateHeight);
    }
    const observer = new ResizeObserver(updateHeight);
    observer.observe(contentEl);
    return () => observer.disconnect();
  }, [viewScope]);

  const institutionalTodayMonday = useMemo(() => {
    return getMonday(undefined, timeZone);
  }, [timeZone]);
  const isCurrentWeek = currentWeekStart === institutionalTodayMonday;
  const todayParts = isoToLocalDateTimeParts(new Date().toISOString(), timeZone);
  const todayDate = todayParts.date;

  return (
    <div
      ref={pageRef}
      className={viewScope === 'month' ? 'planning-page planning-page--month' : 'planning-page planning-page--week'}
      style={
        viewScope === 'week' && contentViewportHeight
          ? ({ '--planning-grid-max-height': `${contentViewportHeight}px` } as CSSProperties)
          : undefined
      }
    >
      {/* Cabecera compacta */}
      <header className="planning-header">
        <img className="page-header-art" src={planningHeaderArt} alt="" aria-hidden="true" />
        <div className="planning-header__content">
          <span className="planning-header__eyebrow">Operaciones de Turnos</span>
          <h1 className="planning-header__title">
            {viewScope === 'month' ? 'Planificación Mensual' : 'Planificación Semanal'}
          </h1>
          <p className="planning-header__subtitle">
            {viewScope === 'month'
              ? 'Consulta los turnos por día y el estado de cada semana.'
              : 'Organiza los turnos de tu equipo y publica el horario semanal.'}
          </p>

          {/* Selector de sede compacto */}
          <div className="planning-header__site-control">
            {isSitesLoading ? (
              <span className="planning-site-badge">Cargando sedes...</span>
            ) : accessibleSites.length >= 1 ? (
              <PlanningSiteSelector
                sites={accessibleSites}
                selectedSiteId={selectedSiteId}
                disabled={isLoading || isSubmitting}
                onChange={handleSiteChange}
              />
            ) : (
              <span className="planning-badge planning-badge--outdated">
                <span className="planning-badge__dot" aria-hidden="true" />
                Sin sedes autorizadas
              </span>
            )}

            {selectedSite?.isPlanningLocked && (
              <span
                className="planning-badge planning-badge--locked"
                title="Planificación en sedes secundarias bloqueada hasta la Entrega 1.4"
              >
                <span className="planning-badge__dot" aria-hidden="true" />
                ⚠️ Planificación bloqueada en esta sede hasta la Entrega 1.4
              </span>
            )}
          </div>
        </div>
        {viewScope === 'week' && (
          <div className="planning-header__actions" role="group" aria-label="Acciones de planificación">
              {scheduleState?.currentPublication && (
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary"
                  onClick={handleExportExcel}
                  disabled={isLoading || isExporting}
                  title="Descargar horario oficial publicado en formato Excel (.xlsx)"
                >
                  <IconDownload size={16} />
                  {isExporting ? 'Exportando...' : 'Exportar Excel'}
                </button>
              )}
              <button
                type="button"
                className="planning-btn planning-btn--secondary"
                onClick={() => setIsCoverageModalOpen(true)}
                disabled={isLoading || !scheduleState}
                title="Consultar y gestionar la cobertura operativa de personal"
              >
                <IconUsers size={16} />
                Cobertura
              </button>
              {hasActiveDraft ? (
                <>
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    onClick={() => {
                      setAssignmentToEdit(null);
                      setAssignmentCellDefault({ employeeId: null, date: currentWeekStart });
                      setIsAssignmentModalOpen(true);
                    }}
                    disabled={Boolean(selectedSite?.isPlanningLocked)}
                  >
                    <IconPlus size={16} />
                    Añadir turno
                  </button>
                  <details className="planning-draft-tools" onClick={(event) => {
                    if (event.target instanceof Element && event.target.closest('.planning-draft-tools__menu button:not(:disabled)')) {
                      event.currentTarget.open = false;
                      event.currentTarget.querySelector('summary')?.focus();
                    }
                  }} onKeyDown={(event) => {
                    if (event.key === 'Escape' && event.currentTarget.open) {
                      event.preventDefault();
                      event.currentTarget.open = false;
                      event.currentTarget.querySelector('summary')?.focus();
                    }
                  }}>
                    <summary className="planning-btn planning-btn--secondary">Herramientas</summary>
                    <div className="planning-draft-tools__menu">
                      <button
                        type="button"
                        className="planning-btn planning-btn--secondary"
                        onClick={() => setIsRotationProjModalOpen(true)}
                        disabled={Boolean(selectedSite?.isPlanningLocked)}
                        title="Proyectar ciclos rotativos activos sobre este borrador"
                      >
                        <IconRefresh size={16} />
                        Proyectar rotación
                      </button>
                      {(session?.user?.role === 'ADMINISTRADOR' || session?.user?.role === 'SUPERVISOR') && (
                        <button
                          type="button"
                          className="planning-btn planning-btn--secondary"
                          onClick={() => setIsAssistedModalOpen(true)}
                          disabled={Boolean(selectedSite?.isPlanningLocked)}
                          title="Calcular y previsualizar asignaciones asistidas basadas en la cobertura requerida"
                        >
                          <IconSparkles size={16} />
                          Asignación asistida
                        </button>
                      )}
                      <button
                        type="button"
                        className="planning-btn planning-btn--danger"
                        onClick={() => setIsDiscardModalOpen(true)}
                      >
                        Descartar borrador
                      </button>
                    </div>
                  </details>
                  <button
                    type="button"
                    className="planning-btn planning-btn--primary"
                    onClick={handleOpenPreview}
                    disabled={Boolean(selectedSite?.isPlanningLocked)}
                  >
                    <IconCheck size={16} />
                    Previsualizar y publicar
                  </button>
                </>
              ) : (
                <div style={{ display: 'inline-flex', gap: '8px', flexWrap: 'wrap' }}>
                  {scheduleState?.currentPublication && (
                    <button
                      type="button"
                      className="planning-btn planning-btn--secondary"
                      onClick={() => setIsSaveTemplateModalOpen(true)}
                      disabled={isLoading || !scheduleState || Boolean(selectedSite?.isPlanningLocked)}
                    >
                      <IconBookmark size={16} />
                      Guardar como plantilla
                    </button>
                  )}
                  <button
                    type="button"
                    className="planning-btn planning-btn--primary"
                    onClick={() => setIsCreateModalOpen(true)}
                    disabled={isLoading || !scheduleState || Boolean(selectedSite?.isPlanningLocked)}
                    title={selectedSite?.isPlanningLocked ? 'Planificación bloqueada en esta sede hasta la Entrega 1.4' : undefined}
                  >
                    <IconPlus size={16} />
                    {scheduleState?.currentPublication ? 'Modificar horario (Crear borrador)' : 'Crear borrador'}
                  </button>
                </div>
              )}
          </div>
        )}
      </header>

      {/* Alerta de Estado / Feedback */}
      {alert?.type === 'success' ? (
        <SuccessNotice message={alert.title ? `${alert.title}: ${alert.text}` : alert.text} onDismiss={() => setAlert(null)} />
      ) : alert && (
        <div className={`planning-alert planning-alert--${alert.type}`} role="alert">
          <div className="planning-alert__icon">
            {alert.type === 'error' && <IconAlertTriangle size={20} />}
            {alert.type === 'warning' && <IconAlertTriangle size={20} />}
            {alert.type === 'info' && <IconCalendar size={20} />}
          </div>
          <div className="planning-alert__content">
            {alert.title && <div className="planning-alert__title">{alert.title}</div>}
            <div>{alert.text}</div>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={() => setAlert(null)}
            aria-label="Cerrar alerta"
          >
            <IconClose size={16} />
          </button>
        </div>
      )}

      {/* Aviso de borrador desactualizado (solo en vista semanal) */}
      {viewScope === 'week' && isDraftOutdated && (
        <div className="planning-alert planning-alert--error" role="alert">
          <div className="planning-alert__icon">
            <IconAlertTriangle size={20} />
          </div>
          <div className="planning-alert__content">
            <div className="planning-alert__title">Borrador desactualizado</div>
            Se publicó otra versión mientras se editaba este borrador. Para evitar sobreescribir cambios,
            debes descartar este borrador y crear uno nuevo.
          </div>
        </div>
      )}

      {/* Aviso de compromisos publicados con incidencias de acreditación */}
      {pendingRegularizations && pendingRegularizations.totalPending > 0 && (
        <div
          className="planning-alert planning-alert--warning"
          style={{
            marginBottom: 'var(--space-4)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            flexWrap: 'wrap',
            gap: 'var(--space-3)',
            backgroundColor: '#fffbeb',
            borderColor: '#fde68a',
            color: '#92400e'
          }}
          role="alert"
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconAlertTriangle size={20} />
            <div>
              <div className="planning-alert__title" style={{ color: '#92400e' }}>
                Compromisos publicados con incidencias de acreditación
              </div>
              <div style={{ fontSize: '0.8125rem' }}>
                Se detectaron {pendingRegularizations.totalPending} compromiso(s) en sedes autorizadas afectados por vencimientos o revocaciones.
              </div>
            </div>
          </div>
          <button
            type="button"
            className="planning-btn planning-btn--secondary"
            style={{ fontSize: '12px', padding: '5px 12px', background: '#ffffff', color: '#92400e', borderColor: '#fcd34d' }}
            onClick={() => setIsPendingRegsModalOpen(true)}
          >
            Ver compromisos afectados
          </button>
        </div>
      )}

      {/* Barra de navegación de período (semana o mes) y selector de escala */}
      <nav className="planning-toolbar" aria-label="Navegación de período y escala">
        {/* Grupo 1: Selector de escala y navegación */}
        <div className="planning-toolbar__nav-group">
          {/* Selector de escala de planificación: Semanal / Mensual */}
          <div className="planning-scope-toggle" role="group" aria-label="Escala de planificación">
            <button
              type="button"
              aria-pressed={viewScope === 'week'}
              className={`planning-scope-btn ${viewScope === 'week' ? 'planning-scope-btn--active' : ''}`}
              onClick={() => setViewScope('week')}
            >
              Semanal
            </button>
            <button
              type="button"
              aria-pressed={viewScope === 'month'}
              className={`planning-scope-btn ${viewScope === 'month' ? 'planning-scope-btn--active' : ''}`}
              onClick={() => {
                if (!currentMonth) {
                  setCurrentMonth(currentWeekStart.slice(0, 7));
                }
                setViewScope('month');
              }}
            >
              Mensual
            </button>
          </div>

          {viewScope === 'week' ? (
            <>
              <div className="planning-toolbar__nav-buttons">
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary planning-btn--compact"
                  onClick={handlePrevWeek}
                  disabled={isLoading}
                  aria-label="Semana anterior"
                >
                  ← Anterior
                </button>
                <button
                  type="button"
                  className={`planning-btn planning-btn--secondary planning-btn--compact ${isCurrentWeek ? 'planning-btn--today-active' : ''}`}
                  onClick={handleCurrentWeek}
                  disabled={isLoading}
                  aria-pressed={isCurrentWeek}
                  aria-label={isCurrentWeek ? 'Semana actual (hoy seleccionada)' : 'Ir a la semana actual (hoy)'}
                  title={isCurrentWeek ? 'Semana actual seleccionada en la zona horaria institucional' : 'Navegar a la semana actual en la zona horaria institucional'}
                >
                  Hoy
                </button>
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary planning-btn--compact"
                  onClick={handleNextWeek}
                  disabled={isLoading}
                  aria-label="Semana siguiente"
                >
                  Siguiente →
                </button>
              </div>
              <DatePicker
                id="planning-week-date-picker"
                className="planning-date-picker"
                mode="week"
                aria-label="Elegir semana"
                value={currentWeekStart}
                timeZone={timeZone}
                disabled={isLoading}
                onSelectDate={(date) => setCurrentWeekStart(getMonday(date, timeZone))}
              />
            </>
          ) : (
            <>
              <div className="planning-toolbar__nav-buttons">
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary planning-btn--compact"
                  onClick={handlePrevMonth}
                  disabled={isMonthLoading}
                  aria-label="Mes anterior"
                >
                  ← Anterior
                </button>
                <button
                  type="button"
                  className={`planning-btn planning-btn--secondary planning-btn--compact ${isCurrentMonth ? 'planning-btn--today-active' : ''}`}
                  onClick={handleCurrentMonth}
                  disabled={isMonthLoading}
                  aria-pressed={isCurrentMonth}
                  aria-label={isCurrentMonth ? 'Mes actual (hoy seleccionado)' : 'Ir al mes actual'}
                  title={isCurrentMonth ? 'Mes actual seleccionado en la zona horaria institucional' : 'Navegar al mes actual en la zona horaria institucional'}
                >
                  Mes actual
                </button>
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary planning-btn--compact"
                  onClick={handleNextMonth}
                  disabled={isMonthLoading}
                  aria-label="Mes siguiente"
                >
                  Siguiente →
                </button>
              </div>
              <DatePicker
                id="planning-month-date-picker"
                className="planning-date-picker"
                mode="month"
                aria-label="Elegir mes de planificación"
                value={currentMonth}
                timeZone={timeZone}
                disabled={isMonthLoading}
                required
                onSelectDate={setCurrentMonth}
              />
            </>
          )}
        </div>

        {/* Grupo 2: Período seleccionado y metadatos */}
        <div className="planning-toolbar__period-group" aria-live="polite">
          {viewScope === 'week' && (
            <span className="planning-toolbar__period-title">
              {formatWeekRangeReadable(currentWeekStart, weekEndStr)}
            </span>
          )}
          <span className="planning-toolbar__period-meta">
            <span title="Zona horaria institucional">{timeZone}</span>
            {viewScope === 'week' && scheduleState?.currentPolicy && (
              <span className="planning-toolbar__rest">Descanso mín. {formatRestMinutesReadable(scheduleState.currentPolicy.minimumRestMinutes)}</span>
            )}
          </span>
        </div>

        {/* Grupo 3: Estado de publicación y actualizar */}
        <div className="planning-toolbar__status-group">
          {viewScope === 'week' ? (
            <>
              {workflowState === 'EMPTY' && scheduleState && (
                <span className="planning-badge planning-badge--empty">
                  <span className="planning-badge__dot" aria-hidden="true" />
                  Sin publicación
                </span>
              )}
              {workflowState === 'INITIAL_DRAFT' && (
                <span className="planning-badge planning-badge--draft">
                  <span className="planning-badge__dot" aria-hidden="true" />
                  Borrador activo
                </span>
              )}
              {workflowState === 'PUBLISHED' && scheduleState?.currentPublication && (
                <span className="planning-badge planning-badge--published">
                  <span className="planning-badge__dot" aria-hidden="true" />
                  Publicación vigente (v{scheduleState.currentPublication.publicationNumber})
                </span>
              )}
              {workflowState === 'REVISION_DRAFT' && scheduleState?.currentPublication && (
                <span className="planning-badge planning-badge--revision">
                  <span className="planning-badge__dot" aria-hidden="true" />
                  Borrador de revisión (sobre v{scheduleState.currentPublication.publicationNumber})
                </span>
              )}

              {isDraftOutdated && (
                <span className="planning-badge planning-badge--outdated">
                  <span className="planning-badge__dot" aria-hidden="true" />
                  Desactualizado
                </span>
              )}
            </>
          ) : null}

          <button
            type="button"
            className="planning-btn planning-btn--secondary planning-btn--icon-only"
            onClick={() => (viewScope === 'month' ? loadMonthData(currentMonth) : loadWeekData(currentWeekStart))}
            disabled={viewScope === 'month' ? isMonthLoading : isLoading}
            title={
              (viewScope === 'month' ? isMonthLoading : isLoading)
                ? 'Actualizando datos...'
                : 'Actualizar datos de planificación'
            }
            aria-label={
              (viewScope === 'month' ? isMonthLoading : isLoading)
                ? 'Actualizando horario...'
                : 'Actualizar horario y asignaciones'
            }
          >
            <IconRefresh
              size={16}
              className={(viewScope === 'month' ? isMonthLoading : isLoading) ? 'planning-btn__spinner--active' : ''}
            />
          </button>
        </div>
      </nav>

      {/* Visualización según escala: Mensual o Semanal */}
      {viewScope === 'month' ? (
        <section className="planning-grid-card planning-month-card" aria-label="Cuadrícula mensual de planificación">
          <div className="planning-grid-card__header">
            <h2 className="planning-month-card__title">Calendario de turnos</h2>

            {/* Barra de controles: Búsqueda, Filtro de puesto y Contador */}
            <div className="planning-filter-bar">
              <div className="planning-filter-bar__search">
                <span className="planning-filter-bar__search-icon" aria-hidden="true">
                  <IconSearch size={14} />
                </span>
                <input
                  type="search"
                  className="planning-filter-input"
                  placeholder="Nombre o código…"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  aria-label="Buscar colaborador por nombre o código en el mes"
                />
                {searchQuery && (
                  <button
                    type="button"
                    className="planning-filter-clear-btn"
                    onClick={() => setSearchQuery('')}
                    aria-label="Limpiar búsqueda"
                  >
                    <IconClose size={14} />
                  </button>
                )}
              </div>

              <div className="planning-filter-bar__select-group">
                <select
                  id="planning-month-filter-position"
                  className="planning-filter-select"
                  value={selectedPositionFilter}
                  onChange={(e) => setSelectedPositionFilter(e.target.value)}
                  aria-label="Filtrar por puesto en el mes"
                >
                  <button type="button">
                    {createElement('selectedcontent', { 'data-month-position-value': '' })}
                  </button>
                  <option value="ALL">Todos los puestos</option>
                  {positions.map((pos) => (
                    <option key={pos.id} value={pos.id}>
                      {pos.name}
                    </option>
                  ))}
                </select>
              </div>

            </div>
          </div>

          <div className="planning-month-content">
            {isMonthLoading ? (
              <div className="planning-empty-state" aria-busy="true">
                <span className="app-loading-spinner" aria-hidden="true" />
                <div className="planning-empty-state__title">Cargando planificación mensual...</div>
              </div>
            ) : !monthData && alert?.type === 'error' ? (
              <div className="planning-empty-state planning-empty-state--error">
                <div className="planning-empty-state__icon">
                  <IconAlertTriangle size={36} />
                </div>
                <h3 className="planning-empty-state__title">
                  {alert.title || 'Error al cargar la planificación mensual'}
                </h3>
                <p className="planning-empty-state__desc">{alert.text}</p>
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary"
                  onClick={() => loadMonthData(currentMonth)}
                >
                  <IconRefresh size={16} />
                  Reintentar
                </button>
              </div>
            ) : monthData ? (
              <PlanningMonthView
                monthData={monthData}
                selectedMonth={currentMonth}
                timeZone={timeZone}
                searchQuery={searchQuery}
                selectedPositionFilter={selectedPositionFilter}
                onSelectWeek={handleSelectWeekFromMonth}
              />
            ) : null}
          </div>
        </section>
      ) : (
        /* Cuadrícula Semanal */
        <section className="planning-grid-card" aria-label="Cuadrícula semanal de planificación">
        <div className="planning-grid-card__header">
          {/* Título accesible para lectores de pantalla sin duplicar título visible */}
          <h2 className="sr-only">Cuadrícula semanal de planificación</h2>

          {/* Leyenda de turnos compacta */}
          {planningView === 'grid' && workflowState !== 'EMPTY' && allEmployees.length > 0 && (
            <div className="planning-grid-legend" aria-label="Leyenda de la planificación">
              <span className="planning-grid-legend__item">
                <i
                  className={`planning-grid-legend__dot ${hasActiveDraft ? 'planning-grid-legend__dot--draft' : 'planning-grid-legend__dot--published'}`}
                  aria-hidden="true"
                />
                {hasActiveDraft ? 'Borrador' : 'Publicado'}
              </span>
              {hasActiveDraft && (
                <span className="planning-grid-legend__item">
                  <i className="planning-grid-legend__dot planning-grid-legend__dot--assisted" aria-hidden="true" />
                  Turno asistido
                </span>
              )}
              {hasActiveDraft && (
                <span className="planning-grid-legend__item">
                  <i className="planning-grid-legend__empty" aria-hidden="true" />
                  Añadir turno
                </span>
              )}
            </div>
          )}

          {/* Barra de controles: Equipo/Horario, Búsqueda, Filtro de puesto y Contador */}
          {workflowState !== 'EMPTY' && allEmployees.length > 0 && (
            <div className="planning-filter-bar">
              <div className="planning__view-filters" role="group" aria-label="Vista de planificación">
                <button
                  type="button"
                  className={`planning__filter-btn ${planningView === 'grid' ? 'planning__filter-btn--active' : ''}`}
                  aria-pressed={planningView === 'grid'}
                  onClick={() => setPlanningView('grid')}
                >
                  Equipo
                </button>
                <button
                  type="button"
                  className={`planning__filter-btn ${planningView === 'timeline' ? 'planning__filter-btn--active' : ''}`}
                  aria-pressed={planningView === 'timeline'}
                  onClick={() => setPlanningView('timeline')}
                >
                  Horario
                </button>
              </div>

              <div className="planning-filter-bar__search">
                <span className="planning-filter-bar__search-icon" aria-hidden="true">
                  <IconSearch size={14} />
                </span>
                <input
                  type="search"
                  className="planning-filter-input"
                  placeholder="Buscar por nombre o código..."
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  aria-label="Buscar colaborador por nombre o código"
                />
                {searchQuery && (
                  <button
                    type="button"
                    className="planning-filter-clear-btn"
                    onClick={() => setSearchQuery('')}
                    aria-label="Limpiar búsqueda"
                  >
                    <IconClose size={14} />
                  </button>
                )}
              </div>

              <div className="planning-filter-bar__select-group">
                <select
                  id="planning-filter-position"
                  className="planning-filter-select"
                  value={selectedPositionFilter}
                  onChange={(e) => setSelectedPositionFilter(e.target.value)}
                  aria-label="Filtrar por puesto"
                >
                  <button type="button">
                    {createElement('selectedcontent', { 'data-position-value': '' })}
                  </button>
                  <option value="ALL">Todos los puestos</option>
                  {positions.map((pos) => (
                    <option key={pos.id} value={pos.id}>
                      {pos.name}
                    </option>
                  ))}
                </select>
              </div>

              <div className="planning-filter-bar__count" aria-live="polite">
                <IconUsers size={14} aria-hidden="true" />
                <span>
                  {searchQuery.trim().length > 0 || selectedPositionFilter !== 'ALL'
                    ? `${filteredEmployees.length} de ${allEmployees.length} colaboradores`
                    : `${allEmployees.length} colaboradores`}
                </span>
              </div>
            </div>
          )}
        </div>

        {planningView === 'timeline' && workflowState !== 'EMPTY' && allEmployees.length > 0 && (
          <p className="planning-view-hint">
            Vista por horario: consulta los turnos por franja horaria. Los turnos simultáneos o superpuestos se agrupan para mantener la lectura clara.
          </p>
        )}
        <div className="planning-grid-wrapper" ref={gridWrapperRef}>
          {isLoading ? (
            <div className="planning-empty-state" aria-busy="true">
              <span className="app-loading-spinner" aria-hidden="true" />
              <div className="planning-empty-state__title">Cargando horario semanal...</div>
            </div>
          ) : !scheduleState && alert?.type === 'error' ? (
            <div className="planning-empty-state planning-empty-state--error">
              <div className="planning-empty-state__icon">
                <IconAlertTriangle size={36} />
              </div>
              <h3 className="planning-empty-state__title">
                {alert.title || 'Error al cargar la planificación'}
              </h3>
              <p className="planning-empty-state__desc">{alert.text}</p>
              <button
                type="button"
                className="planning-btn planning-btn--secondary"
                onClick={() => loadWeekData(currentWeekStart)}
              >
                <IconRefresh size={16} />
                Reintentar
              </button>
            </div>
          ) : workflowState === 'EMPTY' ? (
            <div className="planning-empty-state">
              <div className="planning-empty-state__icon">
                <IconCalendar size={36} />
              </div>
              <h3 className="planning-empty-state__title">Aún no hay un horario publicado para esta semana</h3>
              <p className="planning-empty-state__desc">
                No se han programado turnos para el periodo seleccionado. Crea un borrador de planificación para comenzar a asignar turnos a los colaboradores.
              </p>
              <button
                type="button"
                className="planning-btn planning-btn--primary"
                onClick={() => setIsCreateModalOpen(true)}
                disabled={isLoading || !scheduleState}
              >
                <IconPlus size={16} />
                Crear borrador
              </button>
            </div>
          ) : allEmployees.length === 0 ? (
            <div className="planning-empty-state">
              <div className="planning-empty-state__icon">
                <IconUsers size={36} />
              </div>
              <h3 className="planning-empty-state__title">No hay colaboradores disponibles</h3>
              <p className="planning-empty-state__desc">
                Registra o activa colaboradores en la sección de Equipo para asignarlos al horario.
              </p>
            </div>
          ) : filteredEmployees.length === 0 ? (
            <div className="planning-empty-state">
              <div className="planning-empty-state__icon">
                <IconSearch size={32} />
              </div>
              <h3 className="planning-empty-state__title">No se encontraron colaboradores</h3>
              <p className="planning-empty-state__desc">
                Ningún colaborador coincide con los criterios de búsqueda o puesto seleccionados.
              </p>
              <button
                type="button"
                className="planning-btn planning-btn--secondary"
                onClick={() => {
                  setSearchQuery('');
                  setSelectedPositionFilter('ALL');
                }}
              >
                Limpiar filtros
              </button>
            </div>
          ) : planningView === 'timeline' ? (
            <PlanningTimeline
              key={`${weekDays[0]?.date ?? ''}-${selectedPositionFilter}-${searchQuery}`}
              days={weekDays}
              shifts={hasActiveDraft && draftDetail ? draftDetail.assignments : (scheduleState?.publishedShifts ?? [])}
              employees={filteredEmployees}
              positionsMap={positionsMap}
              timeZone={timeZone}
              todayDate={todayDate}
              canEdit={hasActiveDraft && !selectedSite?.isPlanningLocked}
              onEditShift={(shift) => {
                setAssignmentToEdit(shift);
                setIsAssignmentModalOpen(true);
              }}
              onDeleteShift={handleRemoveAssignment}
            />
          ) : (
            <table className="planning-table">
              <thead>
                <tr>
                  <th scope="col" className="planning-table__col-employee">Colaborador</th>
                  {weekDays.map((day) => {
                    const isToday = day.date === todayDate;
                    return (
                      <th
                        key={day.date}
                        scope="col"
                        data-weekend={day.dayIndex >= 5 || undefined}
                        className={`planning-table__col-day ${isToday ? 'planning-table__col-day--today' : ''}`}
                      >
                        <div className={`planning-table__day-header ${isToday ? 'planning-table__day-header--today' : ''}`}>
                          <span className="planning-table__day-name">{day.dayShort}</span>
                          <span className="planning-table__day-number">{day.dayNumber}</span>
                        </div>
                      </th>
                    );
                  })}
                  <th scope="col" className="planning-table__col-total">Total Horas</th>
                </tr>
              </thead>
              <tbody>
                {filteredEmployees.map((emp) => {
                  const totalMinutes = getPlannedMinutesForEmployee(emp.id);
                  const warningThreshold = scheduleState?.currentPolicy?.weeklyWarningMinutes ?? 2400;
                  const isExceeded = totalMinutes > warningThreshold;

                  return (
                    <tr key={emp.id}>
                      {/* Columna Colaborador (Sticky izquierda) */}
                      <td className="planning-table__cell-employee">
                        <div className="planning-table__employee-info">
                          <span className="planning-table__employee-name" title={emp.displayName}>
                            {emp.displayName}
                          </span>
                          <div className="planning-table__employee-meta">
                            <span className="planning-table__employee-pos" title={emp.positionName || undefined}>
                              {emp.positionName || 'Sin puesto'}
                            </span>
                            {emp.code && (
                              <>
                                <span className="planning-table__employee-sep" aria-hidden="true">•</span>
                                <span className="planning-table__employee-code">{emp.code}</span>
                              </>
                            )}
                          </div>
                        </div>
                      </td>

                      {/* 7 Columnas de Días */}
                      {weekDays.map((day) => {
                        const cellShifts = getShiftsForCell(emp.id, day.date);
                        const isTodayCell = day.date === todayDate;

                        return (
                          <td
                            key={day.date}
                            className="planning-table__cell"
                            data-weekend={day.dayIndex >= 5 || undefined}
                            data-today={isTodayCell || undefined}
                          >
                            <div className="planning-table__shifts-container">
                              {cellShifts.map((shift) => {
                                const isDraftShift = 'assignmentId' in shift && 'baseRevisionId' in shift;
                                const isAssistedShift = isDraftShift && 'origin' in shift && (shift as DraftAssignmentItemResponse).origin === 'ASSISTED';
                                const position = positionsMap.get(shift.positionId);
                                const posName =
                                  position?.name ||
                                  ('positionNameSnapshot' in shift
                                    ? (shift as PublishedShiftItemResponse).positionNameSnapshot
                                    : 'Turno');
                                const tone = getPositionTone(shift.positionId, posName, positionTonesMap);

                                const openPublishedDetail = () => {
                                  const emp = allEmployees.find((e) => e.id === shift.employeeId);
                                  const pubShift = shift as PublishedShiftItemResponse;
                                  setPublishedShiftDetail({
                                    assignmentId: shift.assignmentId,
                                    employeeName:
                                      emp?.displayName || pubShift.employeeNameSnapshot || 'Colaborador',
                                    positionName: posName,
                                    siteName: selectedSite?.name || 'Sede',
                                    startsAt: shift.startsAt,
                                    endsAt: shift.endsAt,
                                    incident: null
                                  });
                                };

                                return (
                                  <div
                                    key={'id' in shift ? shift.id : shift.assignmentId}
                                    data-assignment-id={shift.assignmentId}
                                    role={!isDraftShift ? 'button' : undefined}
                                    tabIndex={!isDraftShift ? 0 : undefined}
                                    onClick={!isDraftShift ? openPublishedDetail : undefined}
                                    onKeyDown={
                                      !isDraftShift
                                        ? (e) => {
                                            if (e.key === 'Enter' || e.key === ' ') {
                                              e.preventDefault();
                                              openPublishedDetail();
                                            }
                                          }
                                        : undefined
                                    }
                                    aria-label={
                                      !isDraftShift
                                        ? `Ver detalle de turno ${posName} (${formatTimeRange(shift.startsAt, shift.endsAt, timeZone)})`
                                        : undefined
                                    }
                                    className={`planning-shift-pill ${
                                      isAssistedShift
                                        ? 'planning-shift-pill--assisted'
                                        : isDraftShift
                                        ? 'planning-shift-pill--draft'
                                        : 'planning-shift-pill--published'
                                    }${
                                      highlightedAssignmentId === shift.assignmentId
                                        ? ' planning-shift-pill--highlighted'
                                        : ''
                                    }`}
                                    style={
                                      {
                                        '--shift-bg': tone.background,
                                        '--shift-bg-hover': tone.backgroundHover,
                                        '--shift-border': tone.border
                                      } as CSSProperties
                                    }
                                  >
                                    <div className="planning-shift-pill__header">
                                      <span className="planning-shift-pill__time">
                                        {formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}
                                      </span>
                                      {hasActiveDraft && isDraftShift && (
                                        <div className="planning-shift-pill__actions">
                                          <button
                                            type="button"
                                            className="planning-shift-pill__action-btn"
                                            onClick={() => {
                                              setAssignmentToEdit(shift as DraftAssignmentItemResponse);
                                              setIsAssignmentModalOpen(true);
                                            }}
                                            title="Editar asignación"
                                            aria-label="Editar asignación"
                                          >
                                            <IconEdit size={11} />
                                          </button>
                                          <button
                                            type="button"
                                            className="planning-shift-pill__action-btn"
                                            onClick={() => handleRemoveAssignment(shift.id)}
                                            title="Eliminar asignación"
                                            aria-label="Eliminar asignación"
                                          >
                                            <IconClose size={11} />
                                          </button>
                                        </div>
                                      )}
                                    </div>
                                    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '4px' }}>
                                      <span className="planning-shift-pill__position">{posName}</span>
                                      {isAssistedShift && (
                                        <span
                                          className="planning-shift-badge planning-shift-badge--assisted"
                                          title="Turno sugerido automáticamente por el motor de asignación asistida"
                                        >
                                          Asistido
                                        </span>
                                      )}
                                    </div>
                                    {shift.plannedBreaks && shift.plannedBreaks.length > 0 && (
                                      <span
                                        className="planning-shift-pill__breaks"
                                        style={{
                                          display: 'inline-flex',
                                          alignItems: 'center',
                                          gap: '3px',
                                          fontSize: '10px',
                                          marginTop: '3px',
                                          color: 'var(--text-secondary, #4b5563)',
                                          background: 'rgba(0, 0, 0, 0.05)',
                                          padding: '1px 5px',
                                          borderRadius: '4px'
                                        }}
                                        title={shift.plannedBreaks
                                          .map(
                                            (b) =>
                                              `${b.breakType}: ${b.breakStart.slice(11, 16)} - ${b.breakEnd.slice(11, 16)}${
                                                b.isComputable ? ' (Computable)' : ' (No computable)'
                                              }`
                                          )
                                          .join('\n')}
                                      >
                                        ☕ {shift.plannedBreaks.length}{' '}
                                        {shift.plannedBreaks.length === 1 ? 'pausa' : 'pausas'}
                                      </span>
                                    )}
                                  </div>
                                );
                              })}

                              {/* Botón rápido para añadir turno en esta celda */}
                              {hasActiveDraft && !selectedSite?.isPlanningLocked && (
                                <button
                                  type="button"
                                  className={`planning-table__add-btn ${cellShifts.length === 0 ? 'planning-table__add-btn--empty' : 'planning-table__add-btn--has-shifts'}`}
                                  onClick={() => {
                                    setAssignmentToEdit(null);
                                    setAssignmentCellDefault({ employeeId: emp.id, date: day.date });
                                    setIsAssignmentModalOpen(true);
                                  }}
                                  title={`Añadir turno el ${day.dayName} a ${emp.displayName}`}
                                >
                                  <span className="planning-table__add-btn-icon" aria-hidden="true">+</span>
                                  <span className="planning-table__add-btn-label">Turno</span>
                                </button>
                              )}
                            </div>
                          </td>
                        );
                      })}

                      {/* Columna Total Horas */}
                      <td>
                        <div
                          className={`planning-table__total-hours ${isExceeded ? 'planning-table__total-hours--warning' : ''}`}
                          title={isExceeded ? `Supera el umbral semanal de ${formatDurationMinutes(warningThreshold)}` : undefined}
                        >
                          {formatDurationMinutes(totalMinutes)}
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      </section>
      )}

      {/* Modales */}
      {selectedSiteId && (
        <CreateDraftModal
          weekStart={currentWeekStart}
          siteId={selectedSiteId}
          siteName={accessibleSites.find((s) => s.id === selectedSiteId)?.name}
          currentPublication={scheduleState?.currentPublication ?? null}
          timeZone={timeZone}
          isOpen={isCreateModalOpen}
          isSubmitting={isSubmitting}
          onClose={() => setIsCreateModalOpen(false)}
          onConfirm={handleCreateDraft}
        />
      )}

      {selectedSiteId && scheduleState?.currentPublication && (
        <SaveTemplateModal
          isOpen={isSaveTemplateModalOpen}
          siteId={selectedSiteId}
          weekStart={currentWeekStart}
          publicationNumber={scheduleState.currentPublication.publicationNumber}
          assignmentCount={scheduleState.currentPublication.assignmentCount}
          plannedBreaksCount={
            scheduleState.publishedShifts
              ? scheduleState.publishedShifts.reduce((acc, s) => acc + (s.plannedBreaks?.length ?? 0), 0)
              : 0
          }
          timeZone={timeZone}
          onClose={() => setIsSaveTemplateModalOpen(false)}
          onSuccess={(templateName) => {
            setAlert({
              type: 'success',
              title: 'Plantilla guardada',
              text: `La plantilla "${templateName}" ha sido guardada exitosamente. Podrás seleccionarla al crear nuevos borradores.`
            });
          }}
        />
      )}

      <DiscardDraftModal
        isOpen={isDiscardModalOpen}
        isSubmitting={isSubmitting}
        onClose={() => setIsDiscardModalOpen(false)}
        onConfirm={handleDiscardDraft}
      />

      <DraftAssignmentModal
        isOpen={isAssignmentModalOpen}
        isSubmitting={isSubmitting}
        assignmentToEdit={assignmentToEdit}
        defaultEmployeeId={assignmentCellDefault.employeeId}
        defaultDate={assignmentCellDefault.date}
        weekStart={currentWeekStart}
        timeZone={timeZone}
        employees={employees}
        positions={positions}
        onClose={() => {
          setIsAssignmentModalOpen(false);
          setAssignmentToEdit(null);
        }}
        onSave={handleSaveAssignment}
      />

      <PublicationPreviewModal
        isOpen={isPreviewModalOpen}
        isLoading={isPreviewLoading}
        isPublishing={isSubmitting}
        previewData={previewData}
        errorMessage={previewError}
        employees={employees}
        positions={positions}
        assignments={draftDetail?.assignments ?? []}
        timeZone={timeZone}
        onClose={() => setIsPreviewModalOpen(false)}
        onRefreshPreview={handleRefreshPreview}
        onPublish={handlePublish}
      />

      <PendingRegularizationsModal
        isOpen={isPendingRegsModalOpen}
        pendingData={pendingRegularizations}
        timeZone={timeZone}
        onClose={() => setIsPendingRegsModalOpen(false)}
        onNavigateToShift={handleNavigateToRegularization}
      />

      <PublishedShiftDetailModal
        isOpen={publishedShiftDetail !== null}
        shift={publishedShiftDetail}
        timeZone={timeZone}
        onClose={() => {
          setPublishedShiftDetail(null);
          setPendingTargetShift(null);
        }}
      />

      {isRotationProjModalOpen && draftDetail && selectedSiteId && (
        <RotationProjectionModal
          isOpen={isRotationProjModalOpen}
          draftId={draftDetail.id}
          siteId={selectedSiteId}
          weekStart={currentWeekStart}
          timeZone={timeZone}
          employees={employees}
          positions={positions}
          onClose={() => setIsRotationProjModalOpen(false)}
          onApplied={(updatedDraft) => {
            setIsRotationProjModalOpen(false);
            setDraftDetail(updatedDraft);
            setAlert({
              type: 'success',
              title: 'Ciclos rotativos proyectados',
              text: `Se aplicó la proyección de rotación al borrador exitosamente con ${updatedDraft.assignments.length} turnos totales.`
            });
            loadWeekData(currentWeekStart);
          }}
        />
      )}

      {isAssistedModalOpen && draftDetail && selectedSiteId && (
        <AssistedAssignmentModal
          isOpen={isAssistedModalOpen}
          draftId={draftDetail.id}
          siteId={selectedSiteId}
          weekStart={currentWeekStart}
          timeZone={timeZone}
          employees={employees}
          positions={positions}
          onClose={() => setIsAssistedModalOpen(false)}
          onReloadDraft={() => loadWeekData(currentWeekStart)}
          onApplied={(updatedDraft) => {
            setIsAssistedModalOpen(false);
            setDraftDetail(updatedDraft);
            setAlert({
              type: 'success',
              title: 'Asignación asistida aplicada',
              text: `Se aplicaron las asignaciones asistidas al borrador exitosamente con ${updatedDraft.assignments.length} turnos totales.`
            });
            loadWeekData(currentWeekStart);
          }}
        />
      )}

      {selectedSiteId && (
        <StaffingCoverageModal
          isOpen={isCoverageModalOpen}
          siteId={selectedSiteId}
          siteName={accessibleSites.find((s) => s.id === selectedSiteId)?.name}
          onClose={() => setIsCoverageModalOpen(false)}
          weekStart={currentWeekStart}
          timeZone={timeZone}
          activeDraftId={scheduleState?.activeDraft?.id ?? null}
          hasPublishedSchedule={Boolean(scheduleState?.currentPublication)}
          positions={positions}
        />
      )}
    </div>
  );
}
