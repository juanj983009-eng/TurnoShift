import { SuccessNotice } from '../../components/common/SuccessNotice';
import { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import { useAuth } from '../../context/AuthContext';
import { openShiftApi } from '../../api/openShiftApi';
import { shiftDropApi } from '../../api/shiftDropApi';
import { employeeApi } from '../../api/employeeApi';
import { ApiProblemError } from '../../types/api';
import type {
  OpenShiftResponse,
  OpenShiftClaimResponse,
  OpenShiftStatus,
  AdjudicationResultResponse
} from '../../types/openShift';
import type {
  ShiftDropResponse,
  ShiftDropClaimResponse
} from '../../types/shiftDrop';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  getCollaboratorShiftAction,
  applyAdjudicationToState,
  formatOpenShiftDateTime,
  formatOpenShiftTimeOnly,
  formatOpenShiftDateSummary,
  formatCompactOpenShiftDate,
  getCandidateInitials,
  type IdempotentRequestState
} from '../../utils/openShiftUtils';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange, formatDurationMinutes } from '../../utils/dateUtils';
import { buildPositionToneMap, getPositionTone } from '../planning/positionColors';
import {
  IconClock,
  IconBriefcase,
  IconRefresh,
  IconPlus,
  IconAlertTriangle,
  IconUsers,
  IconClose,
  IconChevronDown
} from '../../components/common/Icons';
import { CreateOpenShiftModal } from './CreateOpenShiftModal';
import { AdjudicateOpenShiftModal } from './AdjudicateOpenShiftModal';
import { RejectOpenShiftClaimModal } from './RejectOpenShiftClaimModal';
import { CancelOpenShiftClaimModal } from './CancelOpenShiftClaimModal';
import { ApplyCoverageModal } from './ApplyCoverageModal';
import openShiftsArt from '../../assets/illustrations/headers-3d/open-shifts.png';
import './OpenShifts.css';

export default function OpenShiftsPage() {
  const { session } = useAuth();
  const role = session?.user?.role;
  const timeZone = session?.organization?.timeZone || 'UTC';

  const isCollaborator = role === 'COLABORADOR';
  const isSupervisorOrAdmin = role === 'ADMINISTRADOR' || role === 'SUPERVISOR';

  // ── Estados generales ───────────────────────────────────────────────────
  const [openShifts, setOpenShifts] = useState<OpenShiftResponse[]>([]);
  const [isLoadingShifts, setIsLoadingShifts] = useState<boolean>(true);
  const [shiftsError, setShiftsError] = useState<string | null>(null);

  // Éxito / Feedback
  const [feedbackBanner, setFeedbackBanner] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);

  // ── Estados para Colaborador ────────────────────────────────────────────
  const [collaboratorTab, setCollaboratorTab] = useState<'available' | 'coverage-pool' | 'my-claims'>('available');
  const [myClaims, setMyClaims] = useState<OpenShiftClaimResponse[]>([]);
  const [isLoadingMyClaims, setIsLoadingMyClaims] = useState<boolean>(false);
  const [isApplyingShiftId, setIsApplyingShiftId] = useState<string | null>(null);
  const pendingApplyRef = useRef<IdempotentRequestState | null>(null);

  // Estados para Bolsa de Cobertura (Bloque 5 / V41)
  const [coveragePool, setCoveragePool] = useState<ShiftDropResponse[]>([]);
  const [isLoadingCoverage, setIsLoadingCoverage] = useState<boolean>(false);
  const [coverageError, setCoverageError] = useState<string | null>(null);
  const [myCoverageClaims, setMyCoverageClaims] = useState<ShiftDropClaimResponse[]>([]);
  const [isLoadingCoverageClaims, setIsLoadingCoverageClaims] = useState<boolean>(false);
  const [selectedDropForApply, setSelectedDropForApply] = useState<ShiftDropResponse | null>(null);
  const [cancellingCoverageClaimId, setCancellingCoverageClaimId] = useState<string | null>(null);
  const cancelCoveragePendingRef = useRef<{ dropId: string; claimId: string; key: string } | null>(null);

  // ── Estados para Administrador / Supervisor ─────────────────────────────
  const [statusFilter, setStatusFilter] = useState<OpenShiftStatus | 'ALL'>('ALL');
  const [employees, setEmployees] = useState<Map<string, string>>(new Map());
  const [activeOfferPopover, setActiveOfferPopover] = useState<{
    shiftId: string;
    kind: 'claims' | 'details';
    placement: 'bottom' | 'top';
    alignRight: boolean;
  } | null>(null);
  const [shiftClaimsMap, setShiftClaimsMap] = useState<Record<string, OpenShiftClaimResponse[]>>({});
  const [loadingClaimsIds, setLoadingClaimsIds] = useState<Set<string>>(() => new Set());
  const claimsTriggerRefs = useRef<Map<string, HTMLButtonElement>>(new Map());
  const detailsTriggerRefs = useRef<Map<string, HTMLButtonElement>>(new Map());
  const activePopoverRef = useRef<HTMLDivElement | null>(null);

  // Modales
  const [isCreateModalOpen, setIsCreateModalOpen] = useState<boolean>(false);
  const [adjudicateTarget, setAdjudicateTarget] = useState<{
    shift: OpenShiftResponse;
    claim: OpenShiftClaimResponse;
    candidateName: string;
  } | null>(null);
  const [rejectTarget, setRejectTarget] = useState<{
    claim: OpenShiftClaimResponse;
    candidateName: string;
  } | null>(null);
  const [cancelTarget, setCancelTarget] = useState<OpenShiftClaimResponse | null>(null);

  // ── Cargar colaboradores (para nombres en supervisión) ───────────────────
  useEffect(() => {
    if (isSupervisorOrAdmin) {
      employeeApi.getEmployees()
        .then((list) => {
          const map = new Map<string, string>();
          list.forEach((e) => {
            const name = e.displayName || e.code;
            map.set(e.id, name);
          });
          setEmployees(map);
        })
        .catch(() => {
          // Ignorar fallback a IDs
        });
    }
  }, [isSupervisorOrAdmin]);

  // ── Cargar ofertas de turnos abiertos ────────────────────────────────────
  const fetchOpenShifts = useCallback(async () => {
    setIsLoadingShifts(true);
    setShiftsError(null);
    try {
      const data = await openShiftApi.getOpenShifts();
      setOpenShifts(data);

      if (isSupervisorOrAdmin && data.length > 0) {
        const results = await Promise.allSettled(
          data.map(async (shift) => ({
            shiftId: shift.id,
            claims: await openShiftApi.getOpenShiftClaims(shift.id)
          }))
        );
        setShiftClaimsMap((prev) => {
          const next = { ...prev };
          results.forEach((res) => {
            if (res.status === 'fulfilled') {
              next[res.value.shiftId] = res.value.claims;
            }
          });
          return next;
        });
      }
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setShiftsError(err.detail || 'Error al cargar las ofertas.');
      } else {
        setShiftsError('Error de red al consultar las ofertas.');
      }
      setOpenShifts([]);
    } finally {
      setIsLoadingShifts(false);
    }
  }, [isSupervisorOrAdmin]);

  // Mapa de tonos por puesto coherente con Planificación
  const positionToneMap = useMemo(
    () => buildPositionToneMap(openShifts.map((s) => ({ id: s.positionId }))),
    [openShifts]
  );

  // Contadores reales por estado para el supervisor/admin
  const counts = useMemo(() => {
    return {
      ALL: openShifts.length,
      DISPONIBLE: openShifts.filter((s) => s.status === 'DISPONIBLE').length,
      ADJUDICADO: openShifts.filter((s) => s.status === 'ADJUDICADO').length,
      CANCELADO: openShifts.filter((s) => s.status === 'CANCELADO').length
    };
  }, [openShifts]);

  // Filtrado reactivo en memoria para el supervisor/admin
  const filteredShifts = useMemo(() => {
    if (statusFilter === 'ALL') {
      return openShifts;
    }
    return openShifts.filter((s) => s.status === statusFilter);
  }, [openShifts, statusFilter]);

  // ── Cargar postulaciones personales (Colaborador) ────────────────────────
  const fetchMyClaims = useCallback(async () => {
    if (!isCollaborator) return;
    setIsLoadingMyClaims(true);
    try {
      const data = await openShiftApi.getMyClaims();
      setMyClaims(data);
    } catch {
      setMyClaims([]);
    } finally {
      setIsLoadingMyClaims(false);
    }
  }, [isCollaborator]);

  const fetchCoveragePool = useCallback(async () => {
    if (!isCollaborator) return;
    setIsLoadingCoverage(true);
    setCoverageError(null);
    try {
      const data = await shiftDropApi.getCoveragePool();
      setCoveragePool(data);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setCoverageError(err.detail || 'Error al consultar la bolsa de cobertura.');
      } else {
        setCoverageError('Error de red al consultar la bolsa de cobertura.');
      }
      setCoveragePool([]);
    } finally {
      setIsLoadingCoverage(false);
    }
  }, [isCollaborator]);

  const fetchMyCoverageClaims = useCallback(async () => {
    if (!isCollaborator) return;
    setIsLoadingCoverageClaims(true);
    try {
      const data = await shiftDropApi.getMyClaims();
      setMyCoverageClaims(data);
    } catch {
      setMyCoverageClaims([]);
    } finally {
      setIsLoadingCoverageClaims(false);
    }
  }, [isCollaborator]);

  const handleCancelCoverageClaim = async (dropId: string, claimId: string) => {
    if (!window.confirm('¿Deseas retirar tu postulación para cubrir este turno?')) {
      return;
    }

    const pending = cancelCoveragePendingRef.current;
    const key =
      pending && pending.dropId === dropId && pending.claimId === claimId
        ? pending.key
        : generateIdempotencyKey();
    cancelCoveragePendingRef.current = { dropId, claimId, key };

    setCancellingCoverageClaimId(claimId);
    try {
      await shiftDropApi.cancelClaim(dropId, claimId, key);
      cancelCoveragePendingRef.current = null;
      await fetchMyCoverageClaims();
      await fetchCoveragePool();
      setFeedbackBanner({
        type: 'success',
        message: 'Has retirado tu postulación a la cobertura exitosamente.'
      });
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setFeedbackBanner({
          type: 'error',
          message: err.detail || err.title || 'Error al retirar la postulación.'
        });
      } else {
        setFeedbackBanner({
          type: 'error',
          message: 'Error de red al retirar la postulación.'
        });
      }
    } finally {
      setCancellingCoverageClaimId(null);
    }
  };

  useEffect(() => {
    fetchOpenShifts();
    if (isCollaborator) {
      fetchMyClaims();
      fetchCoveragePool();
      fetchMyCoverageClaims();
    }
  }, [fetchOpenShifts, fetchMyClaims, fetchCoveragePool, fetchMyCoverageClaims, isCollaborator]);

  // Mapa de postulaciones personales por openShiftId para acceso O(1)
  const myClaimsByShiftId = useMemo(() => {
    const map = new Map<string, OpenShiftClaimResponse>();
    myClaims.forEach((c) => {
      map.set(c.openShiftId, c);
    });
    return map;
  }, [myClaims]);

  // ── Popovers superpuestos de Postulantes y Detalles (Supervisor) ─────────
  const closeOfferPopover = useCallback(
    (restoreFocus: boolean = false) => {
      const target = activeOfferPopover;
      setActiveOfferPopover(null);
      if (restoreFocus && target) {
        requestAnimationFrame(() => {
          const refMap = target.kind === 'claims' ? claimsTriggerRefs.current : detailsTriggerRefs.current;
          refMap.get(target.shiftId)?.focus();
        });
      }
    },
    [activeOfferPopover]
  );

  useEffect(() => {
    if (!activeOfferPopover) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !adjudicateTarget && !rejectTarget) {
        e.preventDefault();
        closeOfferPopover(true);
      }
    };

    const handlePointerDown = (e: MouseEvent) => {
      if (adjudicateTarget || rejectTarget) return;
      const target = e.target as Node | null;
      if (!target) return;
      if (activePopoverRef.current?.contains(target)) return;
      const refMap =
        activeOfferPopover.kind === 'claims' ? claimsTriggerRefs.current : detailsTriggerRefs.current;
      const triggerEl = refMap.get(activeOfferPopover.shiftId);
      if (triggerEl?.contains(target)) return;
      closeOfferPopover(false);
    };

    window.addEventListener('keydown', handleKeyDown);
    document.addEventListener('mousedown', handlePointerDown);
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      document.removeEventListener('mousedown', handlePointerDown);
    };
  }, [activeOfferPopover, adjudicateTarget, rejectTarget, closeOfferPopover]);

  const computePopoverPosition = (
    triggerEl: HTMLButtonElement | null | undefined,
    preferRight: boolean
  ): { placement: 'bottom' | 'top'; alignRight: boolean } => {
    let placement: 'bottom' | 'top' = 'bottom';
    let alignRight = preferRight;
    if (triggerEl) {
      const rect = triggerEl.getBoundingClientRect();
      const spaceBelow = window.innerHeight - rect.bottom;
      const spaceAbove = rect.top;
      if (spaceBelow < 280 && spaceAbove > spaceBelow) {
        placement = 'top';
      }
      if (preferRight) {
        if (rect.right < 350 && window.innerWidth - rect.left >= 350) {
          alignRight = false;
        }
      } else if (rect.left + 380 > window.innerWidth - 16 && rect.right >= 380) {
        alignRight = true;
      }
    }
    return { placement, alignRight };
  };

  const toggleShiftClaims = async (shiftId: string, triggerEl?: HTMLButtonElement | null) => {
    if (activeOfferPopover?.shiftId === shiftId && activeOfferPopover.kind === 'claims') {
      closeOfferPopover(false);
      return;
    }

    const { placement, alignRight } = computePopoverPosition(triggerEl, false);
    setActiveOfferPopover({ shiftId, kind: 'claims', placement, alignRight });

    if (!shiftClaimsMap[shiftId]) {
      setLoadingClaimsIds((prev) => new Set(prev).add(shiftId));
      try {
        const claims = await openShiftApi.getOpenShiftClaims(shiftId);
        setShiftClaimsMap((prev) => ({ ...prev, [shiftId]: claims }));
      } catch {
        setShiftClaimsMap((prev) => ({ ...prev, [shiftId]: [] }));
      } finally {
        setLoadingClaimsIds((prev) => {
          const next = new Set(prev);
          next.delete(shiftId);
          return next;
        });
      }
    }
  };

  const toggleShiftDetails = (shiftId: string, triggerEl?: HTMLButtonElement | null) => {
    if (activeOfferPopover?.shiftId === shiftId && activeOfferPopover.kind === 'details') {
      closeOfferPopover(false);
      return;
    }

    const { placement, alignRight } = computePopoverPosition(triggerEl, true);
    setActiveOfferPopover({ shiftId, kind: 'details', placement, alignRight });
  };

  const refreshShiftClaims = async (shiftId: string) => {
    try {
      const claims = await openShiftApi.getOpenShiftClaims(shiftId);
      setShiftClaimsMap((prev) => ({ ...prev, [shiftId]: claims }));
    } catch {
      // Ignorar
    }
  };

  const handledOfferParamRef = useRef<string | null>(null);

  useEffect(() => {
    if (!isSupervisorOrAdmin || isLoadingShifts || openShifts.length === 0) return;
    const params = new URLSearchParams(window.location.search);
    const targetId = params.get('offerId') || params.get('openShiftId') || params.get('claimId');
    if (!targetId || handledOfferParamRef.current === targetId) return;

    let cancelled = false;

    const openTargetOffer = async () => {
      const directShift = openShifts.find((s) => s.id === targetId);
      if (directShift) {
        handledOfferParamRef.current = targetId;
        const trigger = claimsTriggerRefs.current.get(directShift.id);
        trigger?.scrollIntoView({ behavior: 'smooth', block: 'center' });
        await toggleShiftClaims(directShift.id, trigger ?? null);
        return;
      }

      // Si referenceId corresponde a una postulación (claim.id), localizar su oferta
      const candidateShifts = openShifts.filter((s) => s.status === 'DISPONIBLE');
      for (const shift of candidateShifts) {
        if (cancelled) return;
        try {
          const claims = shiftClaimsMap[shift.id] ?? (await openShiftApi.getOpenShiftClaims(shift.id));
          if (cancelled) return;
          setShiftClaimsMap((prev) => (prev[shift.id] ? prev : { ...prev, [shift.id]: claims }));
          if (claims.some((c) => c.id === targetId)) {
            handledOfferParamRef.current = targetId;
            const trigger = claimsTriggerRefs.current.get(shift.id);
            trigger?.scrollIntoView({ behavior: 'smooth', block: 'center' });
            const { placement, alignRight } = computePopoverPosition(trigger ?? null, false);
            setActiveOfferPopover({ shiftId: shift.id, kind: 'claims', placement, alignRight });
            return;
          }
        } catch {
          // Ignorar errores al inspeccionar ofertas individuales
        }
      }
      handledOfferParamRef.current = targetId;
    };

    void openTargetOffer();
    return () => {
      cancelled = true;
    };
  }, [isSupervisorOrAdmin, isLoadingShifts, openShifts]);

  // ── Postularse (Colaborador) ─────────────────────────────────────────────
  const handleApply = async (shift: OpenShiftResponse) => {
    if (isApplyingShiftId) return;
    setIsApplyingShiftId(shift.id);
    setFeedbackBanner(null);

    const signature = `apply:${shift.id}`;
    const { state, key } = resolveIdempotencyKey(pendingApplyRef.current, signature);
    pendingApplyRef.current = state;

    try {
      const newClaim = await openShiftApi.applyToOpenShift(shift.id, key);
      pendingApplyRef.current = null;
      setMyClaims((prev) => [newClaim, ...prev.filter((c) => c.id !== newClaim.id)]);
      setFeedbackBanner({
        type: 'success',
        message: '¡Te has postulado exitosamente al turno! Tu solicitud está en revisión de supervisión.'
      });
    } catch (err) {
      pendingApplyRef.current = handleIdempotencyError(pendingApplyRef.current, err);
      if (err instanceof ApiProblemError) {
        setFeedbackBanner({
          type: 'error',
          message: err.detail || `Error al postularse (${err.code}).`
        });
      } else {
        setFeedbackBanner({
          type: 'error',
          message: 'Error de conexión al procesar la postulación.'
        });
      }
    } finally {
      setIsApplyingShiftId(null);
    }
  };

  // ── Callback al adjudicar (Supervisor) ──────────────────────────────────
  const handleAdjudicated = (res: AdjudicationResultResponse) => {
    // 1. Actualizar turnos abiertos en memoria
    setOpenShifts((prev) => applyAdjudicationToState(prev, [], res).updatedShifts);

    // 2. Actualizar postulantes del turno abierto adjudicado
    setShiftClaimsMap((prev) => {
      const list = prev[res.openShiftId];
      if (!list) return prev;
      const { updatedClaims } = applyAdjudicationToState([], list, res);
      return { ...prev, [res.openShiftId]: updatedClaims };
    });

    setFeedbackBanner({
      type: 'success',
      message: `¡Turno adjudicado exitosamente! Se ha generado la publicación oficial v${res.publicationNumber} del horario.`
    });
  };

  // ── Badges de estado ─────────────────────────────────────────────────────
  const getOpenShiftBadge = (status: OpenShiftStatus) => {
    switch (status) {
      case 'DISPONIBLE':
        return <span className="open-shift-badge open-shift-badge--available">Disponible</span>;
      case 'ADJUDICADO':
        return <span className="open-shift-badge open-shift-badge--adjudicated">Adjudicado</span>;
      case 'CANCELADO':
        return <span className="open-shift-badge open-shift-badge--cancelled">Cancelado</span>;
      default:
        return <span className="open-shift-badge">{status}</span>;
    }
  };

  const getClaimBadge = (status: string) => {
    switch (status) {
      case 'PENDIENTE':
        return <span className="open-shift-badge open-shift-badge--claim-pending">Pendiente</span>;
      case 'APROBADA':
        return <span className="open-shift-badge open-shift-badge--claim-approved">Adjudicada</span>;
      case 'RECHAZADA':
        return <span className="open-shift-badge open-shift-badge--claim-rejected">Rechazada</span>;
      case 'DESESTIMADA':
        return <span className="open-shift-badge open-shift-badge--claim-dismissed">Desestimada</span>;
      case 'CANCELADA':
        return <span className="open-shift-badge open-shift-badge--cancelled">Retirada</span>;
      default:
        return <span className="open-shift-badge">{status}</span>;
    }
  };

  return (
    <div className="open-shifts-page">
      {/* Cabecera */}
      <header className="open-shifts__header">
        <img
          className="open-shifts-header-art page-header-art"
          src={openShiftsArt}
          alt=""
          aria-hidden="true"
        />
        <div className="open-shifts__header-content">
          <span className="open-shifts__eyebrow">
            {isCollaborator ? 'OPERACIONES • TURNOS ABIERTOS' : 'OPERACIONES • SUPERVISIÓN Y PLANIFICACIÓN'}
          </span>
          <h1 className="open-shifts__title">Turnos Abiertos</h1>
          <p className="open-shifts__subtitle">
            {isCollaborator
              ? `Consulta ofertas sin asignar afines a tu puesto y postúlate para cubrirlas. Horarios en ${timeZone}.`
              : `Publica turnos sin asignar sobre semanas vigentes y adjudica solicitudes evaluando descansos. Horarios en ${timeZone}.`}
          </p>
        </div>

        <div className="open-shifts__header-actions">
          {isSupervisorOrAdmin && (
            <button
              type="button"
              className="open-shift-btn open-shift-btn--primary"
              onClick={() => setIsCreateModalOpen(true)}
            >
              <IconPlus size={16} />
              Ofrecer turno abierto
            </button>
          )}

          <button
            type="button"
            className="open-shift-btn open-shift-btn--secondary"
            onClick={() => {
              fetchOpenShifts();
              if (isCollaborator) {
                fetchMyClaims();
                fetchCoveragePool();
                fetchMyCoverageClaims();
              }
            }}
            disabled={isLoadingShifts}
          >
            <IconRefresh size={16} />
            Actualizar
          </button>
        </div>
      </header>

      {/* Banner de retroalimentación */}
      {feedbackBanner?.type === 'success' ? (
        <SuccessNotice message={feedbackBanner.message} onDismiss={() => setFeedbackBanner(null)} />
      ) : feedbackBanner && (
        <div
          className="open-shifts__banner open-shifts__banner--error"
          role="alert"
        >
          <IconAlertTriangle size={18} />
          <span>{feedbackBanner.message}</span>
          <button
            type="button"
            onClick={() => setFeedbackBanner(null)}
            style={{ marginLeft: 'auto', background: 'transparent', border: 'none', cursor: 'pointer' }}
            aria-label="Cerrar aviso"
          >
            <IconClose size={16} />
          </button>
        </div>
      )}

      {/* ───────────────────────────────────────────────────────────────────
          VISTA COLABORADOR
          ─────────────────────────────────────────────────────────────────── */}
      {isCollaborator && (
        <>
          <nav className="open-shifts__filters-bar" aria-label="Pestañas de turnos abiertos">
            <button
              type="button"
              className={`open-shifts__filter-btn ${
                collaboratorTab === 'available' ? 'open-shifts__filter-btn--active' : ''
              }`}
              onClick={() => setCollaboratorTab('available')}
              aria-pressed={collaboratorTab === 'available'}
            >
              <span>Turnos abiertos</span>
              <span className="open-shifts__filter-count open-shifts__tab-count open-shifts__filter-count--available">{openShifts.length}</span>
            </button>
            <button
              type="button"
              className={`open-shifts__filter-btn ${
                collaboratorTab === 'coverage-pool' ? 'open-shifts__filter-btn--active' : ''
              }`}
              onClick={() => setCollaboratorTab('coverage-pool')}
              aria-pressed={collaboratorTab === 'coverage-pool'}
            >
              <span>Bolsa de cobertura</span>
              <span className="open-shifts__filter-count open-shifts__tab-count" style={{ background: '#fef3c7', color: '#92400e' }}>
                {coveragePool.length}
              </span>
            </button>
            <button
              type="button"
              className={`open-shifts__filter-btn ${
                collaboratorTab === 'my-claims' ? 'open-shifts__filter-btn--active' : ''
              }`}
              onClick={() => setCollaboratorTab('my-claims')}
              aria-pressed={collaboratorTab === 'my-claims'}
            >
              <span>Mis postulaciones</span>
              <span className="open-shifts__filter-count open-shifts__tab-count open-shifts__filter-count--claims">
                {myClaims.length + myCoverageClaims.length}
              </span>
            </button>
          </nav>

          {collaboratorTab === 'available' && (
            /* Lista de Ofertas Disponibles */
            isLoadingShifts ? (
              <div className="open-shifts__empty" aria-busy="true">
                <div className="open-shifts__empty-icon">
                  <IconClock size={24} />
                </div>
                <h3 className="open-shifts__empty-title">Cargando ofertas disponibles...</h3>
                <p className="open-shifts__empty-desc">
                  Consultando ofertas disponibles afines a tu puesto principal.
                </p>
              </div>
            ) : shiftsError ? (
              <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                <IconAlertTriangle size={18} />
                <span>{shiftsError}</span>
              </div>
            ) : openShifts.length === 0 ? (
              <div className="open-shifts__empty">
                <div className="open-shifts__empty-icon">
                  <IconClock size={24} />
                </div>
                <h3 className="open-shifts__empty-title">Sin turnos abiertos disponibles</h3>
                <p className="open-shifts__empty-desc">
                  No hay ofertas disponibles que coincidan con tu puesto principal en este momento.
                  Vuelve a consultar periódicamente.
                </p>
              </div>
            ) : (
              <div className="open-shifts__grid">
                {openShifts.map((shift) => {
                  const existingClaim = myClaimsByShiftId.get(shift.id);
                  const isApplying = isApplyingShiftId === shift.id;
                  const positionTone = getPositionTone(shift.positionId, shift.positionName, positionToneMap);
                  const cardStyle = {
                    '--position-accent': positionTone.dotColor,
                    '--position-tint': positionTone.stripBackground
                  } as React.CSSProperties;

                  return (
                    <article key={shift.id} className="open-shift-card" style={cardStyle}>
                      <div className="open-shift-card__header">
                        <div className="open-shift-card__position">
                          <span className="open-shift-card__position-icon" aria-hidden="true">
                            <IconBriefcase size={15} />
                          </span>
                          <span className="open-shift-card__position-name">
                            {shift.positionName || 'Puesto'}
                          </span>
                        </div>
                        {getOpenShiftBadge(shift.status)}
                      </div>

                      <div className="open-shift-card__body">
                        <div className="open-shift-card__time-hero">
                          {formatOpenShiftTimeOnly(shift.startsAt, shift.endsAt, timeZone)}
                        </div>
                        <div className="open-shift-card__subline">
                          <span>{formatOpenShiftDateSummary(shift.startsAt, shift.endsAt, timeZone)}</span>
                          <span aria-hidden="true">·</span>
                          <span>{shift.siteName || 'Sede principal'}</span>
                          {shift.durationMinutes ? (
                            <>
                              <span aria-hidden="true">·</span>
                              <span>{formatDurationMinutes(shift.durationMinutes)}</span>
                            </>
                          ) : null}
                        </div>
                      </div>

                      {/* Estado de la postulación del colaborador */}
                      <div className="open-shift-card__actions">
                        {(() => {
                          const action = getCollaboratorShiftAction(shift.status, existingClaim?.status);
                          switch (action) {
                            case 'CANCEL':
                              return (
                                <>
                                  <span className="open-shift-badge open-shift-badge--claim-pending">
                                    Postulación Pendiente
                                  </span>
                                  {existingClaim && (
                                    <button
                                      type="button"
                                      className="open-shift-btn open-shift-btn--danger"
                                      onClick={() => setCancelTarget(existingClaim)}
                                    >
                                      Retirar postulación
                                    </button>
                                  )}
                                </>
                              );
                            case 'REAPPLY':
                              return (
                                <>
                                  <span className="open-shift-badge open-shift-badge--cancelled">
                                    Retirado previamente
                                  </span>
                                  <button
                                    type="button"
                                    className="open-shift-btn open-shift-btn--primary"
                                    onClick={() => handleApply(shift)}
                                    disabled={isApplying}
                                  >
                                    {isApplying ? 'Postulando...' : 'Volver a postularme'}
                                  </button>
                                </>
                              );
                            case 'REJECTED_FINAL':
                              return (
                                <span className="open-shift-badge open-shift-badge--claim-rejected">
                                  Rechazado por supervisión
                                </span>
                              );
                            case 'ALREADY_ADJUDICATED':
                              return (
                                <span className="open-shift-badge open-shift-badge--claim-approved">
                                  ✓ Adjudicado a ti
                                </span>
                              );
                            case 'APPLY':
                              return (
                                <button
                                  type="button"
                                  className="open-shift-btn open-shift-btn--primary"
                                  onClick={() => handleApply(shift)}
                                  disabled={isApplying}
                                >
                                  {isApplying ? 'Postulando...' : 'Postularme a este turno'}
                                </button>
                              );
                            default:
                              return (
                                <span className="open-shift-badge open-shift-badge--claim-dismissed">
                                  No disponible
                                </span>
                              );
                          }
                        })()}
                      </div>
                    </article>
                  );
                })}
              </div>
            )
          )}

          {collaboratorTab === 'coverage-pool' && (
            /* Lista de Turnos en Bolsa de Cobertura */
            isLoadingCoverage ? (
              <div className="open-shifts__empty" aria-busy="true">
                <div className="open-shifts__empty-icon">
                  <IconClock size={24} />
                </div>
                <h3 className="open-shifts__empty-title">Cargando bolsa de cobertura...</h3>
                <p className="open-shifts__empty-desc">
                  Consultando turnos en cesión disponibles en tus sedes autorizadas.
                </p>
              </div>
            ) : coverageError ? (
              <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                <IconAlertTriangle size={18} />
                <span>{coverageError}</span>
              </div>
            ) : coveragePool.length === 0 ? (
              <div className="open-shifts__empty">
                <div className="open-shifts__empty-icon">
                  <IconClock size={24} />
                </div>
                <h3 className="open-shifts__empty-title">Sin turnos en bolsa de cobertura</h3>
                <p className="open-shifts__empty-desc">
                  No hay solicitudes de cesión activas en tus sedes autorizadas en este momento.
                </p>
              </div>
            ) : (
              <div className="open-shifts__grid">
                {coveragePool.map((drop) => {
                  const existingClaim = myCoverageClaims.find(
                    (c) => c.shiftDropId === drop.id && (c.status === 'PENDIENTE' || c.status === 'APROBADA')
                  );

                  return (
                    <article key={drop.id} className="open-shift-card" style={{ borderLeftColor: '#f59e0b' }}>
                      <div className="open-shift-card__header">
                        <div className="open-shift-card__position">
                          <IconBriefcase size={16} />
                          <span>{drop.positionName || 'Puesto'}</span>
                        </div>
                        <span className="shift-drop-badge shift-drop-badge--active">
                          🤝 Bolsa de Cobertura
                        </span>
                      </div>

                      <div className="open-shift-card__body">
                        {drop.titularEmployeeName && (
                          <div style={{ fontSize: 'var(--text-xs)', color: 'var(--text-main)', fontWeight: 600 }}>
                            👤 Cedido por: {drop.titularEmployeeName}
                          </div>
                        )}
                        <div className="open-shift-card__time">
                          <IconClock size={16} />
                          <span>
                            {formatDateReadable(drop.startsAt, timeZone)} ·{' '}
                            {formatTimeRange(drop.startsAt, drop.endsAt, timeZone)}
                          </span>
                        </div>
                        {drop.plannedBreaksCount > 0 && (
                          <span className="open-shift-card__duration">
                            ☕ {drop.plannedBreaksCount} {drop.plannedBreaksCount === 1 ? 'pausa prevista' : 'pausas previstas'}
                          </span>
                        )}
                        {drop.reasonNote && (
                          <span className="open-shift-card__note">«{drop.reasonNote}»</span>
                        )}
                      </div>

                      <div className="open-shift-card__actions">
                        {existingClaim ? (
                          <div style={{ display: 'flex', flexDirection: 'column', gap: '4px', width: '100%' }}>
                            <span className="open-shift-badge open-shift-badge--claim-pending" style={{ alignSelf: 'flex-start' }}>
                              ✓ Postulación enviada (En revisión)
                            </span>
                            {existingClaim.status === 'PENDIENTE' && (
                              <button
                                type="button"
                                className="open-shift-btn open-shift-btn--danger"
                                style={{ alignSelf: 'flex-end', fontSize: 'var(--text-xs)' }}
                                onClick={() => handleCancelCoverageClaim(drop.id, existingClaim.id)}
                                disabled={cancellingCoverageClaimId === existingClaim.id}
                              >
                                {cancellingCoverageClaimId === existingClaim.id ? 'Retirando...' : 'Retirar mi postulación'}
                              </button>
                            )}
                          </div>
                        ) : (
                          <button
                            type="button"
                            className="open-shift-btn open-shift-btn--primary"
                            style={{ background: 'var(--color-primary, #0284c7)', borderColor: 'var(--color-primary, #0284c7)' }}
                            onClick={() => setSelectedDropForApply(drop)}
                          >
                            Postular a cobertura
                          </button>
                        )}
                      </div>
                    </article>
                  );
                })}
              </div>
            )
          )}

          {collaboratorTab === 'my-claims' && (
            /* Historial de Mis Postulaciones */
            <div className="open-shifts__claims-sections">
              {/* Sección 1: Postulaciones a Bolsa de Cobertura */}
              <section className="open-shifts__claims-section" aria-labelledby="coverage-claims-title">
                <div className="open-shifts__claims-heading">
                  <span className="open-shifts__claims-icon" aria-hidden="true"><IconUsers size={19} /></span>
                  <h3 id="coverage-claims-title">Bolsa de cobertura</h3>
                  <span className="open-shifts__claims-count">{isLoadingCoverageClaims ? '—' : myCoverageClaims.length}</span>
                </div>
                {isLoadingCoverageClaims ? (
                  <p className="open-shifts__empty-desc">Cargando tus postulaciones a coberturas...</p>
                ) : myCoverageClaims.length === 0 ? (
                  <div className="open-shifts__claims-empty">
                    <p>Aún no tienes postulaciones a coberturas.</p>
                    <button type="button" onClick={() => setCollaboratorTab('coverage-pool')}>Ver bolsa de cobertura <span aria-hidden="true">→</span></button>
                  </div>
                ) : (
                  <div className="open-shifts__grid">
                    {myCoverageClaims.map((claim) => (
                      <article key={claim.id} className="open-shift-card" style={{ borderLeftColor: '#f59e0b' }}>
                        <div className="open-shift-card__header">
                          <span style={{ fontSize: 'var(--text-xs)', fontWeight: 600 }}>Postulación de Cobertura</span>
                          <span className={`open-shift-badge ${
                            claim.status === 'APROBADA'
                              ? 'open-shift-badge--claim-approved'
                              : claim.status === 'PENDIENTE'
                              ? 'open-shift-badge--claim-pending'
                              : 'open-shift-badge--claim-rejected'
                          }`}>
                            {claim.status === 'APROBADA'
                              ? 'Aprobada'
                              : claim.status === 'PENDIENTE'
                              ? 'En Revisión'
                              : claim.status === 'RECHAZADA'
                              ? 'Rechazada'
                              : claim.status === 'CANCELADA'
                              ? 'Retirada'
                              : 'Descartada'}
                          </span>
                        </div>

                        <div className="open-shift-card__body">
                          {claim.candidateNote && (
                            <span className="open-shift-card__note">"{claim.candidateNote}"</span>
                          )}
                          {claim.rejectionReason && (
                            <span style={{ fontSize: 'var(--text-xs)', color: '#dc2626' }}>
                              <strong>Motivo de rechazo:</strong> {claim.rejectionReason}
                            </span>
                          )}
                          <span className="open-shift-card__meta">
                            Postulado el {formatDateReadable(claim.createdAt, timeZone)}
                          </span>
                        </div>

                        <div className="open-shift-card__actions">
                          {claim.status === 'PENDIENTE' && (
                            <button
                              type="button"
                              className="open-shift-btn open-shift-btn--danger"
                              onClick={() => handleCancelCoverageClaim(claim.shiftDropId, claim.id)}
                              disabled={cancellingCoverageClaimId === claim.id}
                            >
                              {cancellingCoverageClaimId === claim.id ? 'Retirando...' : 'Retirar postulación'}
                            </button>
                          )}
                          {claim.status === 'APROBADA' && (
                            <span style={{ fontSize: 'var(--text-xs)', color: '#065f46', fontWeight: 600 }}>
                              ✓ Cobertura asignada a tu cuadrante
                            </span>
                          )}
                        </div>
                      </article>
                    ))}
                  </div>
                )}
              </section>

              {/* Sección 2: Postulaciones a Turnos Abiertos */}
              <section className="open-shifts__claims-section" aria-labelledby="open-claims-title">
                <div className="open-shifts__claims-heading">
                  <span className="open-shifts__claims-icon" aria-hidden="true"><IconClock size={19} /></span>
                  <h3 id="open-claims-title">Turnos abiertos</h3>
                  <span className="open-shifts__claims-count">{isLoadingMyClaims ? '—' : myClaims.length}</span>
                </div>
                {isLoadingMyClaims ? (
                  <p className="open-shifts__empty-desc">Cargando tus postulaciones a turnos abiertos...</p>
                ) : myClaims.length === 0 ? (
                  <div className="open-shifts__claims-empty">
                    <p>Aún no tienes postulaciones a turnos abiertos.</p>
                    <button type="button" onClick={() => setCollaboratorTab('available')}>Ver turnos abiertos <span aria-hidden="true">→</span></button>
                  </div>
                ) : (
                  <div className="open-shifts__grid">
                    {myClaims.map((claim) => (
                      <article key={claim.id} className="open-shift-card">
                        <div className="open-shift-card__header">
                          <div className="open-shift-card__position">
                            <IconBriefcase size={16} />
                            <span>{claim.positionName || 'Puesto'}</span>
                          </div>
                          {getClaimBadge(claim.status)}
                        </div>

                        <div className="open-shift-card__body">
                          {claim.siteName && (
                            <span className="open-shift-card__site">Sede: {claim.siteName}</span>
                          )}
                          {claim.startsAt && claim.endsAt && (
                            <div className="open-shift-card__time">
                              <IconClock size={16} />
                              <span>
                                {formatDateReadable(claim.startsAt, timeZone)} ·{' '}
                                {formatTimeRange(claim.startsAt, claim.endsAt, timeZone)}
                              </span>
                            </div>
                          )}
                          {claim.shiftNote && (
                            <span className="open-shift-card__note">"{claim.shiftNote}"</span>
                          )}
                          {claim.cancellationReason && (
                            <span style={{ fontSize: 'var(--text-xs)', color: '#6b7280' }}>
                              <strong>Motivo de retiro:</strong> {claim.cancellationReason}
                            </span>
                          )}
                          {claim.rejectionReason && (
                            <span style={{ fontSize: 'var(--text-xs)', color: '#dc2626' }}>
                              <strong>Motivo de rechazo:</strong> {claim.rejectionReason}
                            </span>
                          )}
                          <span className="open-shift-card__meta">
                            Postulado el {formatDateReadable(claim.createdAt, timeZone)}
                          </span>
                        </div>

                        <div className="open-shift-card__actions">
                          {claim.status === 'PENDIENTE' && (
                            <button
                              type="button"
                              className="open-shift-btn open-shift-btn--danger"
                              onClick={() => setCancelTarget(claim)}
                            >
                              Retirar postulación
                            </button>
                          )}
                          {claim.status === 'APROBADA' && (
                            <span style={{ fontSize: 'var(--text-xs)', color: '#065f46', fontWeight: 600 }}>
                              ✓ Asignado a tu horario oficial
                            </span>
                          )}
                        </div>
                      </article>
                    ))}
                  </div>
                )}
              </section>
            </div>
          )}
        </>
      )}

      {/* ───────────────────────────────────────────────────────────────────
          VISTA ADMINISTRADOR / SUPERVISOR
          ─────────────────────────────────────────────────────────────────── */}
      {isSupervisorOrAdmin && (
        <>
          {/* Filtro por estado */}
          <nav className="open-shifts__filters-bar" aria-label="Filtro de ofertas">
            <button
              type="button"
              className={`open-shifts__filter-btn ${statusFilter === 'ALL' ? 'open-shifts__filter-btn--active' : ''}`}
              onClick={() => setStatusFilter('ALL')}
              aria-pressed={statusFilter === 'ALL'}
            >
              <span>Todas</span>
              <span className="open-shifts__filter-count open-shifts__filter-count--all">{counts.ALL}</span>
            </button>
            <button
              type="button"
              className={`open-shifts__filter-btn ${statusFilter === 'DISPONIBLE' ? 'open-shifts__filter-btn--active' : ''}`}
              onClick={() => setStatusFilter('DISPONIBLE')}
              aria-pressed={statusFilter === 'DISPONIBLE'}
            >
              <span>Disponibles</span>
              <span className="open-shifts__filter-count open-shifts__filter-count--available">{counts.DISPONIBLE}</span>
            </button>
            <button
              type="button"
              className={`open-shifts__filter-btn ${statusFilter === 'ADJUDICADO' ? 'open-shifts__filter-btn--active' : ''}`}
              onClick={() => setStatusFilter('ADJUDICADO')}
              aria-pressed={statusFilter === 'ADJUDICADO'}
            >
              <span>Adjudicadas</span>
              <span className="open-shifts__filter-count open-shifts__filter-count--adjudicated">{counts.ADJUDICADO}</span>
            </button>
            <button
              type="button"
              className={`open-shifts__filter-btn ${statusFilter === 'CANCELADO' ? 'open-shifts__filter-btn--active' : ''}`}
              onClick={() => setStatusFilter('CANCELADO')}
              aria-pressed={statusFilter === 'CANCELADO'}
            >
              <span>Canceladas</span>
              <span className="open-shifts__filter-count open-shifts__filter-count--cancelled">{counts.CANCELADO}</span>
            </button>
          </nav>

          {/* Grid de Ofertas */}
          {isLoadingShifts ? (
            <div className="open-shifts__empty" aria-busy="true">
              <div className="open-shifts__empty-icon">
                <IconClock size={24} />
              </div>
              <h3 className="open-shifts__empty-title">Cargando ofertas de turnos abiertos...</h3>
              <p className="open-shifts__empty-desc">
                Consultando el registro de ofertas y postulantes según el filtro seleccionado.
              </p>
            </div>
          ) : shiftsError ? (
            <div className="open-shifts__banner open-shifts__banner--error" role="alert">
              <IconAlertTriangle size={18} />
              <span>{shiftsError}</span>
            </div>
          ) : filteredShifts.length === 0 ? (
            <div className="open-shifts__empty">
              <div className="open-shifts__empty-icon">
                <IconClock size={24} />
              </div>
              <h3 className="open-shifts__empty-title">
                {openShifts.length === 0 ? 'Sin ofertas registradas' : 'Sin ofertas en este filtro'}
              </h3>
              <p className="open-shifts__empty-desc">
                {openShifts.length === 0
                  ? 'No hay ofertas de turnos abiertas en la organización. Haz clic en "Ofrecer turno abierto" para publicar una nueva vacante.'
                  : 'No hay ofertas de turnos abiertos que coincidan con el filtro seleccionado.'}
              </p>
            </div>
          ) : (
            <div className="open-shifts__grid">
              {filteredShifts.map((shift) => {
                const isThisCardOpen = activeOfferPopover?.shiftId === shift.id;
                const isClaimsOpen = isThisCardOpen && activeOfferPopover?.kind === 'claims';
                const isDetailsOpen = isThisCardOpen && activeOfferPopover?.kind === 'details';
                const popoverPlacement = isThisCardOpen ? activeOfferPopover.placement : 'bottom';
                const popoverAlignRight = isThisCardOpen ? activeOfferPopover.alignRight : false;
                const loadedClaims = shiftClaimsMap[shift.id];
                const isClaimsLoaded = loadedClaims !== undefined;
                const claims = loadedClaims || [];
                const isLoadingShiftClaims = loadingClaimsIds.has(shift.id);
                const pendingClaimsCount = claims.filter((c) => c.status === 'PENDIENTE').length;
                const positionTone = getPositionTone(shift.positionId, shift.positionName, positionToneMap);
                const cardStyle = {
                  '--position-accent': positionTone.dotColor,
                  '--position-tint': positionTone.stripBackground
                } as React.CSSProperties;
                const noteText = shift.note?.trim() || '';
                const claimsCountLabel = !isClaimsLoaded
                  ? 'Postulantes'
                  : claims.length === 1
                  ? '1 postulante'
                  : `${claims.length} postulantes`;
                const claimsTriggerLabel = !isClaimsLoaded
                  ? 'Ver postulantes'
                  : isClaimsOpen
                  ? claimsCountLabel
                  : claims.length === 1
                  ? 'Ver 1 postulante'
                  : `Ver ${claims.length} postulantes`;

                return (
                  <article
                    key={shift.id}
                    className={`open-shift-card ${isThisCardOpen ? 'open-shift-card--popover-open' : ''}`}
                    style={cardStyle}
                  >
                    <div className="open-shift-card__header">
                      <div className="open-shift-card__position">
                        <span className="open-shift-card__position-icon" aria-hidden="true">
                          <IconBriefcase size={15} />
                        </span>
                        <span className="open-shift-card__position-name">
                          {shift.positionName || 'Puesto'}
                        </span>
                      </div>
                      {getOpenShiftBadge(shift.status)}
                    </div>

                    <div className="open-shift-card__body">
                      <div className="open-shift-card__time-hero">
                        {formatOpenShiftTimeOnly(shift.startsAt, shift.endsAt, timeZone)}
                      </div>
                      <div className="open-shift-card__subline">
                        <span>{formatOpenShiftDateSummary(shift.startsAt, shift.endsAt, timeZone)}</span>
                        <span aria-hidden="true">·</span>
                        <span>{shift.siteName || 'Sede operativa'}</span>
                        {shift.durationMinutes ? (
                          <>
                            <span aria-hidden="true">·</span>
                            <span>{formatDurationMinutes(shift.durationMinutes)}</span>
                          </>
                        ) : null}
                      </div>
                    </div>

                    {/* Pie compacto: Postulantes a la izquierda + Detalles a la derecha */}
                    <div className="open-shift-card__footer">
                      <div className="claims-accordion">
                        {isClaimsLoaded && claims.length === 0 ? (
                          <div className="claims-accordion__empty-inline">
                            <IconUsers size={14} aria-hidden="true" />
                            <span>Sin postulantes</span>
                          </div>
                        ) : (
                          <button
                            ref={(el) => {
                              if (el) {
                                claimsTriggerRefs.current.set(shift.id, el);
                              } else {
                                claimsTriggerRefs.current.delete(shift.id);
                              }
                            }}
                            type="button"
                            className="claims-accordion__trigger"
                            aria-expanded={isClaimsOpen}
                            aria-haspopup="dialog"
                            onClick={(e) => toggleShiftClaims(shift.id, e.currentTarget)}
                          >
                            <span className="claims-accordion__trigger-left">
                              <IconUsers size={14} aria-hidden="true" />
                              <span>{claimsTriggerLabel}</span>
                              {pendingClaimsCount > 0 && shift.status === 'DISPONIBLE' && (
                                <span className="claims-accordion__pending-pill">
                                  {pendingClaimsCount} pend.
                                </span>
                              )}
                            </span>
                            <IconChevronDown
                              size={14}
                              className={`open-shift-card__chevron ${
                                isClaimsOpen ? 'open-shift-card__chevron--open' : ''
                              }`}
                            />
                          </button>
                        )}
                      </div>

                      <button
                        ref={(el) => {
                          if (el) {
                            detailsTriggerRefs.current.set(shift.id, el);
                          } else {
                            detailsTriggerRefs.current.delete(shift.id);
                          }
                        }}
                        type="button"
                        className="open-shift-card__details-trigger"
                        aria-expanded={isDetailsOpen}
                        aria-haspopup="dialog"
                        aria-label="Detalles de la oferta"
                        onClick={(e) => toggleShiftDetails(shift.id, e.currentTarget)}
                      >
                        <span>Detalles</span>
                        <IconChevronDown
                          size={13}
                          className={`open-shift-card__chevron ${
                            isDetailsOpen ? 'open-shift-card__chevron--open' : ''
                          }`}
                        />
                      </button>

                      {isClaimsOpen && (
                        <>
                          <div
                            className="claims-popover__backdrop"
                            aria-hidden="true"
                            onClick={() => closeOfferPopover(true)}
                          />
                          <div
                            ref={activePopoverRef}
                            className={`claims-popover claims-popover--${popoverPlacement} ${
                              popoverAlignRight ? 'claims-popover--align-right' : ''
                            }`}
                            role="dialog"
                            aria-label={`Postulantes de ${shift.positionName || 'oferta'}`}
                          >
                            <div className="claims-popover__header">
                              <div className="claims-popover__heading">
                                <span className="claims-popover__title">{claimsCountLabel}</span>
                                <span className="claims-popover__subtitle">
                                  {shift.positionName || 'Puesto'} · {formatOpenShiftDateTime(shift.startsAt, shift.endsAt, timeZone)}
                                </span>
                              </div>
                              <button
                                type="button"
                                className="claims-popover__close"
                                aria-label="Cerrar lista de postulantes"
                                onClick={() => closeOfferPopover(true)}
                              >
                                <IconClose size={15} />
                              </button>
                            </div>

                            {isLoadingShiftClaims && !isClaimsLoaded ? (
                              <div className="claims-popover__empty">Cargando solicitudes...</div>
                            ) : claims.length === 0 ? (
                              <div className="claims-popover__empty">Sin postulantes</div>
                            ) : (
                              <div className="claims-popover__list">
                                {claims.map((claim) => {
                                  const candidateName =
                                    employees.get(claim.employeeId) || `Colaborador (${claim.employeeId.slice(0, 8)}...)`;
                                  const initials = getCandidateInitials(candidateName);

                                  return (
                                    <div key={claim.id} className="claim-row">
                                      <div className="claim-row__top">
                                        <div className="claim-row__identity">
                                          <span className="claim-row__avatar" aria-hidden="true">
                                            {initials}
                                          </span>
                                          <div className="claim-row__info">
                                            <span className="claim-row__candidate">{candidateName}</span>
                                            <span className="claim-row__date">
                                              Postulado el {formatCompactOpenShiftDate(claim.createdAt, timeZone)}
                                            </span>
                                          </div>
                                        </div>

                                        {getClaimBadge(claim.status)}
                                      </div>

                                      {claim.cancellationReason && (
                                        <span className="claim-row__reason">
                                          Motivo de retiro: {claim.cancellationReason}
                                        </span>
                                      )}
                                      {claim.rejectionReason && (
                                        <span className="claim-row__reason claim-row__reason--error">
                                          Motivo de rechazo: {claim.rejectionReason}
                                        </span>
                                      )}

                                      {/* Acciones de supervisión para postulaciones pendientes */}
                                      {shift.status === 'DISPONIBLE' && claim.status === 'PENDIENTE' && (
                                        <div className="claim-row__actions">
                                          <button
                                            type="button"
                                            className="open-shift-btn open-shift-btn--reject-soft claim-row__btn"
                                            onClick={() => {
                                              setActiveOfferPopover(null);
                                              setRejectTarget({
                                                claim,
                                                candidateName
                                              });
                                            }}
                                          >
                                            Rechazar
                                          </button>
                                          <button
                                            type="button"
                                            className="open-shift-btn open-shift-btn--primary claim-row__btn"
                                            onClick={() => {
                                              setActiveOfferPopover(null);
                                              setAdjudicateTarget({
                                                shift,
                                                claim,
                                                candidateName
                                              });
                                            }}
                                          >
                                            Revisar y adjudicar
                                          </button>
                                        </div>
                                      )}
                                    </div>
                                  );
                                })}
                              </div>
                            )}
                          </div>
                        </>
                      )}

                      {isDetailsOpen && (
                        <>
                          <div
                            className="claims-popover__backdrop"
                            aria-hidden="true"
                            onClick={() => closeOfferPopover(true)}
                          />
                          <div
                            ref={activePopoverRef}
                            className={`claims-popover details-popover claims-popover--${popoverPlacement} ${
                              popoverAlignRight ? 'claims-popover--align-right' : ''
                            }`}
                            role="dialog"
                            aria-label={`Detalles de la oferta de ${shift.positionName || 'puesto'}`}
                          >
                            <div className="claims-popover__header details-popover__header">
                              <div className="claims-popover__heading">
                                <span className="claims-popover__title">Detalles de la oferta</span>
                              </div>
                              <button
                                type="button"
                                className="claims-popover__close"
                                aria-label="Cerrar detalles de la oferta"
                                onClick={() => closeOfferPopover(true)}
                              >
                                <IconClose size={15} />
                              </button>
                            </div>

                            <div className="details-popover__body">
                              {noteText ? (
                                <p className="details-popover__note">{noteText}</p>
                              ) : (
                                <p className="details-popover__empty-note">Sin nota</p>
                              )}
                            </div>

                            <div className="details-popover__footer">
                              <span>
                                Creado por <strong>{shift.createdByUserName || 'Supervisor'}</strong>
                              </span>
                              <span aria-hidden="true">·</span>
                              <span>Versión v{shift.lockVersion}</span>
                            </div>
                          </div>
                        </>
                      )}
                    </div>
                  </article>
                );
              })}
            </div>
          )}
        </>
      )}

      {/* ───────────────────────────────────────────────────────────────────
          MODALES OPERATIVOS
          ─────────────────────────────────────────────────────────────────── */}

      {/* 1. Modal para crear oferta (Admin/Supervisor) */}
      {isCreateModalOpen && (
        <CreateOpenShiftModal
          isOpen={isCreateModalOpen}
          onClose={() => setIsCreateModalOpen(false)}
          timeZone={timeZone}
          onOpenShiftCreated={(created) => {
            setOpenShifts((prev) => [created, ...prev]);
            setShiftClaimsMap((prev) => ({ ...prev, [created.id]: [] }));
            setFeedbackBanner({
              type: 'success',
              message: 'Oferta de turno abierta publicada exitosamente.'
            });
          }}
        />
      )}

      {/* 2. Modal de Adjudicación (Supervisor/Admin) */}
      {adjudicateTarget && (
        <AdjudicateOpenShiftModal
          isOpen={true}
          onClose={() => setAdjudicateTarget(null)}
          openShift={adjudicateTarget.shift}
          claim={adjudicateTarget.claim}
          candidateName={adjudicateTarget.candidateName}
          timeZone={timeZone}
          onAdjudicated={handleAdjudicated}
        />
      )}

      {/* 3. Modal de Rechazo (Supervisor/Admin) */}
      {rejectTarget && (
        <RejectOpenShiftClaimModal
          isOpen={true}
          onClose={() => setRejectTarget(null)}
          claim={rejectTarget.claim}
          candidateName={rejectTarget.candidateName}
          onClaimRejected={(updatedClaim) => {
            refreshShiftClaims(updatedClaim.openShiftId);
            setFeedbackBanner({
              type: 'success',
              message: 'La postulación ha sido rechazada definitivamente.'
            });
          }}
        />
      )}

      {/* 4. Modal de Retiro de Postulación (Colaborador) */}
      {cancelTarget && (
        <CancelOpenShiftClaimModal
          isOpen={true}
          onClose={() => setCancelTarget(null)}
          claim={cancelTarget}
          onClaimCancelled={(cancelledClaim) => {
            setMyClaims((prev) =>
              prev.map((c) => (c.id === cancelledClaim.id ? cancelledClaim : c))
            );
            setFeedbackBanner({
              type: 'success',
              message: 'Has retirado tu postulación exitosamente.'
            });
          }}
        />
      )}

      {/* 5. Modal de Postulación a Bolsa de Cobertura (Colaborador) */}
      {selectedDropForApply && (
        <ApplyCoverageModal
          isOpen={true}
          onClose={() => setSelectedDropForApply(null)}
          drop={selectedDropForApply}
          timeZone={timeZone}
          onClaimApplied={() => {
            fetchCoveragePool();
            fetchMyCoverageClaims();
            setFeedbackBanner({
              type: 'success',
              message: '¡Te has postulado exitosamente para cubrir el turno! El supervisor revisará tu solicitud.'
            });
          }}
        />
      )}
    </div>
  );
}
