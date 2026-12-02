import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, useCallback, useRef } from 'react';
import attendanceIllustration from '../../assets/illustrations/headers-3d/attendance.png';
import { useAuth } from '../../context/AuthContext';
import { useRouter } from '../../components/routing/Router';
import { attendanceApi } from '../../api/attendanceApi';
import { employeeApi } from '../../api/employeeApi';
import { ApiProblemError } from '../../types/api';
import type {
  AttendanceRecord,
  AttendanceStatusResponse,
  AttendanceRecordWithEmployee,
  AttendanceRecordStatus,
  AttendanceCorrectionRequest,
  AttendanceCorrectionRequestStatus,
  OpenBreakProblemDetail
} from '../../types/attendance';
import type { EmployeeResponse } from '../../types/employee';
import {
  formatAttendanceDate,
  formatAttendanceTime,
  formatAttendanceDateTime,
  calculateAttendanceDuration,
  isAttendanceOvernight,
  resolveAttendanceIdempotencyKey,
  handleAttendanceIdempotencyError,
  evaluateServerStatusForUncertainAttempt,
  canSafelyInitiateAttendanceAction,
  savePendingAttendanceAttempt,
  loadPendingAttendanceAttempt,
  clearPendingAttendanceAttempt,
  type AttendanceIdempotentState
} from '../../utils/attendanceUtils';
import {
  IconClock,
  IconCalendar,
  IconRefresh,
  IconAlertTriangle,
  IconCheck,
  IconClose,
  IconUsers,
  IconFile,
  IconCoffee,
  IconDownload
} from '../../components/common/Icons';
import { AttendanceComparisonView } from './AttendanceComparisonView';
import { AttendanceHoursReportView } from './AttendanceHoursReportView';
import { RequestCorrectionModal } from './RequestCorrectionModal';
import { ReviewCorrectionModal } from './ReviewCorrectionModal';
import { ApplyCorrectionModal } from './ApplyCorrectionModal';
import { AttendanceHistoryModal } from './AttendanceHistoryModal';
import { StartBreakModal } from './StartBreakModal';
import { OpenBreakExitModal } from './OpenBreakExitModal';
import './AttendancePage.css';

export default function AttendancePage() {
  const { session } = useAuth();
  const { currentPath, navigate } = useRouter();
  const role = session?.user?.role;
  const timeZone = session?.organization?.timeZone || 'UTC';
  const hasEmployeeId = Boolean(session?.user?.employeeId);

  const isSupervisorOrAdmin = role === 'ADMINISTRADOR' || role === 'SUPERVISOR';
  const isCollaborator = role === 'COLABORADOR';

  const getTabFromUrl = useCallback((): 'PERSONAL' | 'ORGANIZATION' | 'CORRECTIONS' | 'COMPARISON' | 'HOURS_REPORT' | null => {
    try {
      const search = currentPath.includes('?') ? currentPath.split('?')[1] : window.location.search;
      const params = new URLSearchParams(search);
      const tab = params.get('tab');
      if (tab === 'horas' || tab === 'HOURS_REPORT' || tab === 'reporte-horas' || tab === 'reporte') {
        return 'HOURS_REPORT';
      }
      if (tab === 'solicitudes' || tab === 'CORRECTIONS' || tab === 'solicitudes-revision') {
        return 'CORRECTIONS';
      }
      if (tab === 'equipo' || tab === 'ORGANIZATION') {
        return 'ORGANIZATION';
      }
      if (tab === 'comparacion' || tab === 'COMPARISON') {
        return 'COMPARISON';
      }
      if (tab === 'personal' || tab === 'PERSONAL' || tab === 'marcaje') {
        return 'PERSONAL';
      }
    } catch {
      // Ignorar errores de parseo
    }
    return null;
  }, [currentPath]);

  // Modo de visualización: 'PERSONAL', 'ORGANIZATION', 'CORRECTIONS', 'COMPARISON' o 'HOURS_REPORT'
  const [activeTab, setActiveTab] = useState<'PERSONAL' | 'ORGANIZATION' | 'CORRECTIONS' | 'COMPARISON' | 'HOURS_REPORT'>(() => {
    const urlTab = getTabFromUrl();
    if (urlTab === 'HOURS_REPORT' && isSupervisorOrAdmin) {
      return 'HOURS_REPORT';
    }
    if (urlTab === 'CORRECTIONS' && isSupervisorOrAdmin) {
      return 'CORRECTIONS';
    }
    if (urlTab === 'ORGANIZATION' && isSupervisorOrAdmin) {
      return 'ORGANIZATION';
    }
    if (urlTab === 'COMPARISON' && isSupervisorOrAdmin) {
      return 'COMPARISON';
    }
    if (urlTab === 'PERSONAL' && (hasEmployeeId || isCollaborator)) {
      return 'PERSONAL';
    }
    return isCollaborator || hasEmployeeId ? 'PERSONAL' : 'ORGANIZATION';
  });

  // ── Estados de Marcación Personal ───────────────────────────────────────
  const [myStatus, setMyStatus] = useState<AttendanceStatusResponse | null>(null);
  const [myRecords, setMyRecords] = useState<AttendanceRecord[]>([]);
  const [isPunching, setIsPunching] = useState<boolean>(false);
  const [isLoadingPersonal, setIsLoadingPersonal] = useState<boolean>(false);

  // Estados de Pausas Intrajornada
  const [isBreakModalOpen, setIsBreakModalOpen] = useState<boolean>(false);
  const [isOpenBreakExitModalOpen, setIsOpenBreakExitModalOpen] = useState<boolean>(false);
  const [exitModalBreakInfo, setExitModalBreakInfo] = useState<{
    breakId: string;
    breakType: string;
    breakInAt: string;
    lockVersion?: number;
  } | null>(null);
  const [currentTimeTick, setCurrentTimeTick] = useState<number>(() => Date.now());

  // Timer para actualizar contador de tiempo transcurrido en pausa activa
  useEffect(() => {
    if (!myStatus?.activeBreak) return;
    const interval = setInterval(() => {
      setCurrentTimeTick(Date.now());
    }, 1000);
    return () => clearInterval(interval);
  }, [myStatus?.activeBreak]);

  // ── Estados de Correcciones de Asistencia ──────────────────────────────
  const [personalSubTab, setPersonalSubTab] = useState<'RECORDS' | 'CORRECTIONS'>(() => {
    const urlTab = getTabFromUrl();
    if (urlTab === 'CORRECTIONS' && !isSupervisorOrAdmin) {
      return 'CORRECTIONS';
    }
    return 'RECORDS';
  });
  const [myCorrectionRequests, setMyCorrectionRequests] = useState<AttendanceCorrectionRequest[]>([]);
  const [isLoadingMyCorrections, setIsLoadingMyCorrections] = useState<boolean>(false);
  const [requestCorrectionTarget, setRequestCorrectionTarget] = useState<AttendanceRecord | null>(null);

  const [orgCorrectionRequests, setOrgCorrectionRequests] = useState<AttendanceCorrectionRequest[]>([]);
  const [isLoadingOrgCorrections, setIsLoadingOrgCorrections] = useState<boolean>(false);
  const [correctionFilterStatus, setCorrectionFilterStatus] = useState<string>('ALL');
  const [correctionFilterEmployeeId, setCorrectionFilterEmployeeId] = useState<string>('');
  const [reviewTarget, setReviewTarget] = useState<AttendanceCorrectionRequest | null>(null);
  const [reviewMode, setReviewMode] = useState<'REVIEW' | 'REJECT'>('REVIEW');
  const [applyCorrectionTarget, setApplyCorrectionTarget] = useState<AttendanceCorrectionRequest | null>(null);
  const [historyTarget, setHistoryTarget] = useState<AttendanceRecord | AttendanceRecordWithEmployee | null>(null);

  // ── Estados Organizacionales (Admin/Supervisor) ──────────────────────────
  const [orgRecords, setOrgRecords] = useState<AttendanceRecordWithEmployee[]>([]);
  const [employees, setEmployees] = useState<EmployeeResponse[]>([]);
  const [isLoadingOrg, setIsLoadingOrg] = useState<boolean>(false);
  const [isExporting, setIsExporting] = useState<boolean>(false);

  // Filtros de organización
  const [filterEmployeeId, setFilterEmployeeId] = useState<string>('');
  const [filterFrom, setFilterFrom] = useState<string>('');
  const [filterTo, setFilterTo] = useState<string>('');
  const [filterStatus, setFilterStatus] = useState<string>('ALL');

  // Alertas / Feedback
  const [feedback, setFeedback] = useState<{
    type: 'success' | 'error' | 'warning';
    message: string;
  } | null>(null);

  // ── Estado de Idempotencia y Reintentos tras Fallo de Red ─────────────────
  const [pendingIdemState, setPendingIdemState] = useState<AttendanceIdempotentState | null>(null);
  const [isUncertainResult, setIsUncertainResult] = useState<boolean>(false);
  const activeRequestIdRef = useRef<string | null>(null);

  // ── Cargar Estado y Registros Personales ─────────────────────────────────
  const fetchPersonalAttendance = useCallback(async () => {
    if (!hasEmployeeId && !isCollaborator) return;
    setIsLoadingPersonal(true);
    try {
      const [statusData, recordsData] = await Promise.all([
        attendanceApi.getMyAttendanceStatus(),
        attendanceApi.getMyAttendanceRecords()
      ]);
      setMyStatus(statusData);
      setMyRecords(recordsData);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `Error (${err.code}): No se pudo cargar el estado de asistencia.`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al conectar con el servidor para consultar asistencia.'
        });
      }
    } finally {
      setIsLoadingPersonal(false);
    }
  }, [hasEmployeeId, isCollaborator]);

  // ── Cargar Registros Organizacionales ───────────────────────────────────
  const fetchOrgAttendance = useCallback(async () => {
    if (!isSupervisorOrAdmin) return;
    setIsLoadingOrg(true);
    try {
      const filters = {
        employeeId: filterEmployeeId || undefined,
        from: filterFrom || undefined,
        to: filterTo || undefined,
        status: filterStatus !== 'ALL' ? (filterStatus as AttendanceRecordStatus) : undefined
      };
      const data = await attendanceApi.getOrganizationAttendanceRecords(filters);
      setOrgRecords(data);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `Error (${err.code}): No se pudieron cargar los registros de la organización.`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al conectar con el servidor para consultar registros de la empresa.'
        });
      }
    } finally {
      setIsLoadingOrg(false);
    }
  }, [isSupervisorOrAdmin, filterEmployeeId, filterFrom, filterTo, filterStatus]);

  // ── Cargar Solicitudes Personales de Corrección ─────────────────────────
  const fetchMyCorrectionRequests = useCallback(async () => {
    if (!hasEmployeeId && !isCollaborator) return;
    setIsLoadingMyCorrections(true);
    try {
      const data = await attendanceApi.getMyCorrectionRequests();
      setMyCorrectionRequests(data);
    } catch {
      // Manejo no intrusivo
    } finally {
      setIsLoadingMyCorrections(false);
    }
  }, [hasEmployeeId, isCollaborator]);

  // ── Cargar Solicitudes Organizacionales de Corrección ───────────────────
  const fetchOrgCorrectionRequests = useCallback(async () => {
    if (!isSupervisorOrAdmin) return;
    setIsLoadingOrgCorrections(true);
    try {
      const filters = {
        status: correctionFilterStatus !== 'ALL' ? (correctionFilterStatus as AttendanceCorrectionRequestStatus) : undefined,
        employeeId: correctionFilterEmployeeId || undefined
      };
      const data = await attendanceApi.getOrganizationCorrectionRequests(filters);
      setOrgCorrectionRequests(data);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `Error (${err.code}): No se pudieron cargar las solicitudes de corrección.`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al conectar con el servidor para consultar solicitudes de corrección.'
        });
      }
    } finally {
      setIsLoadingOrgCorrections(false);
    }
  }, [isSupervisorOrAdmin, correctionFilterStatus, correctionFilterEmployeeId]);

  // Cargar catálogo de colaboradores para el filtro
  useEffect(() => {
    if (isSupervisorOrAdmin) {
      employeeApi.getEmployees(true).then(setEmployees).catch(() => {});
    }
  }, [isSupervisorOrAdmin]);

  // Sincronización de pestaña ante navegación externa (notificaciones, historial)
  const lastProcessedPathRef = useRef<string>(currentPath);

  useEffect(() => {
    if (lastProcessedPathRef.current !== currentPath) {
      lastProcessedPathRef.current = currentPath;
      const urlTab = getTabFromUrl();
      if (urlTab === 'CORRECTIONS') {
        if (isSupervisorOrAdmin) {
          setActiveTab('CORRECTIONS');
        } else {
          setActiveTab('PERSONAL');
          setPersonalSubTab('CORRECTIONS');
        }
      } else if (urlTab === 'ORGANIZATION' && isSupervisorOrAdmin) {
        setActiveTab('ORGANIZATION');
      } else if (urlTab === 'COMPARISON' && isSupervisorOrAdmin) {
        setActiveTab('COMPARISON');
      } else if (urlTab === 'PERSONAL') {
        setActiveTab('PERSONAL');
      }
    }
  }, [currentPath, getTabFromUrl, isSupervisorOrAdmin]);

  // Carga inicial según pestaña
  useEffect(() => {
    if (activeTab === 'PERSONAL') {
      fetchPersonalAttendance();
      fetchMyCorrectionRequests();
    } else if (activeTab === 'ORGANIZATION') {
      fetchOrgAttendance();
    } else if (activeTab === 'CORRECTIONS') {
      fetchOrgCorrectionRequests();
    }
  }, [activeTab, fetchPersonalAttendance, fetchMyCorrectionRequests, fetchOrgAttendance, fetchOrgCorrectionRequests]);

  // Recuperación segura de operación incierta tras recargar la pantalla
  useEffect(() => {
    const stored = loadPendingAttendanceAttempt();
    if (stored) {
      setPendingIdemState(stored);
      setIsUncertainResult(true);
      // Consultar de forma segura en api_operations sin afirmar éxito prematuro
      attendanceApi.getAttendanceOperationStatus(stored.key)
        .then(op => {
          if (op.status === 'COMPLETED' && op.outcome === 'SUCCEEDED' && op.response) {
            clearPendingAttendanceAttempt();
            setPendingIdemState(null);
            setIsUncertainResult(false);
            setFeedback({
              type: 'success',
              message: `Operación recuperada y confirmada oficialmente por el servidor (${stored.action === 'CLOCK_IN' ? 'Entrada' : 'Salida'}).`
            });
            fetchPersonalAttendance();
          }
        })
        .catch(() => {
          // Si no existe (404), la petición no alcanzó el servidor o continúa en tránsito.
          // Se conserva el estado para permitir el reintento seguro.
        });
    }
  }, [fetchPersonalAttendance]);

  // ── Acciones de Entrada y Salida ────────────────────────────────────────
  const currentEmployeeId = session?.user?.employeeId || session?.user?.id || 'self';

  const handleClockIn = async () => {
    if (isPunching) return;
    const safetyCheck = canSafelyInitiateAttendanceAction(pendingIdemState, isUncertainResult, 'CLOCK_IN');
    if (!safetyCheck.allowed) {
      setFeedback({
        type: 'warning',
        message: safetyCheck.warning || 'Acción no permitida mientras haya una marcación en estado incierto.'
      });
      return;
    }

    setIsPunching(true);
    setFeedback(null);

    const { state, key } = resolveAttendanceIdempotencyKey(
      pendingIdemState,
      'CLOCK_IN',
      currentEmployeeId,
      null
    );
    setPendingIdemState(state);
    savePendingAttendanceAttempt(state);
    activeRequestIdRef.current = key;

    try {
      const record = await attendanceApi.clockIn(key);
      if (activeRequestIdRef.current === key) {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        setFeedback({
          type: 'success',
          message: `Entrada registrada y confirmada por el servidor a las ${formatAttendanceTime(record.clockInAt, timeZone)}.`
        });
        await fetchPersonalAttendance();
      }
    } catch (err) {
      if (activeRequestIdRef.current !== key) {
        return; // Respuesta tardía de una solicitud obsoleta
      }
      const { pendingState, isUncertain } = handleAttendanceIdempotencyError(state, err);
      setPendingIdemState(pendingState);
      savePendingAttendanceAttempt(pendingState);
      setIsUncertainResult(isUncertain);

      if (isUncertain) {
        setFeedback({
          type: 'warning',
          message: 'Error de red o conexión interrumpida al registrar entrada. El resultado en el servidor es incierto. Se conserva la clave para reintentar.'
        });
      } else if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `No se pudo registrar la entrada (${err.code}).`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al registrar la entrada.'
        });
      }
    } finally {
      setIsPunching(false);
    }
  };

  const handleClockOut = async () => {
    if (isPunching) return;
    const safetyCheck = canSafelyInitiateAttendanceAction(pendingIdemState, isUncertainResult, 'CLOCK_OUT');
    if (!safetyCheck.allowed) {
      setFeedback({
        type: 'warning',
        message: safetyCheck.warning || 'Acción no permitida mientras haya una marcación en estado incierto.'
      });
      return;
    }

    const targetRecordId = activeRecord?.id || pendingIdemState?.attendanceRecordId;
    if (!targetRecordId) {
      setFeedback({
        type: 'error',
        message: 'No se identificó ninguna jornada abierta activa para registrar la salida.'
      });
      return;
    }

    // Si hay una pausa activa en el estado actual, abrir directamente el modal con las dos opciones
    if (myStatus?.activeBreak) {
      setExitModalBreakInfo({
        breakId: myStatus.activeBreak.id,
        breakType: myStatus.activeBreak.breakType,
        breakInAt: myStatus.activeBreak.breakInAt,
        lockVersion: myStatus.activeBreak.lockVersion
      });
      setIsOpenBreakExitModalOpen(true);
      return;
    }

    setIsPunching(true);
    setFeedback(null);

    const { state, key } = resolveAttendanceIdempotencyKey(
      pendingIdemState,
      'CLOCK_OUT',
      currentEmployeeId,
      targetRecordId
    );
    setPendingIdemState(state);
    savePendingAttendanceAttempt(state);
    activeRequestIdRef.current = key;

    try {
      const record = await attendanceApi.clockOut(targetRecordId, key);
      if (activeRequestIdRef.current === key) {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        setFeedback({
          type: 'success',
          message: `Salida registrada y confirmada por el servidor a las ${formatAttendanceTime(record.clockOutAt, timeZone)}.`
        });
        await fetchPersonalAttendance();
      }
    } catch (err) {
      if (activeRequestIdRef.current !== key) {
        return; // Respuesta tardía de una solicitud obsoleta
      }

      if (err instanceof ApiProblemError && err.code === 'OPEN_BREAK_EXISTS') {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        const prob = err as unknown as OpenBreakProblemDetail;
        setExitModalBreakInfo({
          breakId: prob.openBreakId || myStatus?.activeBreak?.id || '',
          breakType: prob.openBreakType || myStatus?.activeBreak?.breakType || 'Pausa activa',
          breakInAt: prob.openBreakInAt || myStatus?.activeBreak?.breakInAt || new Date().toISOString(),
          lockVersion: prob.openBreakLockVersion ?? myStatus?.activeBreak?.lockVersion
        });
        setIsOpenBreakExitModalOpen(true);
        return;
      }

      const { pendingState, isUncertain } = handleAttendanceIdempotencyError(state, err);
      setPendingIdemState(pendingState);
      savePendingAttendanceAttempt(pendingState);
      setIsUncertainResult(isUncertain);

      if (isUncertain) {
        setFeedback({
          type: 'warning',
          message: 'Error de red o conexión interrumpida al registrar salida. El resultado en el servidor es incierto. Se conserva la clave para reintentar.'
        });
      } else if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `No se pudo registrar la salida (${err.code}).`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al registrar la salida.'
        });
      }
    } finally {
      setIsPunching(false);
    }
  };

  const handleBreakIn = async (breakTypeCode: string) => {
    if (isPunching) return;
    const targetRecordId = activeRecord?.id;
    if (!targetRecordId) {
      setFeedback({
        type: 'error',
        message: 'No se identificó ninguna jornada abierta activa para registrar la pausa.'
      });
      return;
    }

    const safetyCheck = canSafelyInitiateAttendanceAction(pendingIdemState, isUncertainResult, 'BREAK_IN');
    if (!safetyCheck.allowed) {
      setFeedback({
        type: 'warning',
        message: safetyCheck.warning || 'Acción no permitida mientras haya una marcación en estado incierto.'
      });
      return;
    }

    setIsPunching(true);
    setFeedback(null);

    const { state, key } = resolveAttendanceIdempotencyKey(
      pendingIdemState,
      'BREAK_IN',
      currentEmployeeId,
      targetRecordId,
      breakTypeCode
    );
    setPendingIdemState(state);
    savePendingAttendanceAttempt(state);
    activeRequestIdRef.current = key;

    try {
      const breakRecord = await attendanceApi.breakIn(
        { attendanceRecordId: targetRecordId, breakType: breakTypeCode },
        key
      );
      if (activeRequestIdRef.current === key) {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        setIsBreakModalOpen(false);
        setFeedback({
          type: 'success',
          message: `Pausa (${breakRecord.breakType}) iniciada correctamente a las ${formatAttendanceTime(breakRecord.breakInAt, timeZone)}.`
        });
        await fetchPersonalAttendance();
      }
    } catch (err) {
      if (activeRequestIdRef.current !== key) return;
      const { pendingState, isUncertain } = handleAttendanceIdempotencyError(state, err);
      setPendingIdemState(pendingState);
      savePendingAttendanceAttempt(pendingState);
      setIsUncertainResult(isUncertain);

      if (isUncertain) {
        setFeedback({
          type: 'warning',
          message: 'Error de red al iniciar la pausa. El resultado en el servidor es incierto. Se conserva la clave para reintentar.'
        });
      } else if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `No se pudo iniciar la pausa (${err.code}).`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al iniciar la pausa intrajornada.'
        });
      }
    } finally {
      setIsPunching(false);
    }
  };

  const handleBreakOut = async () => {
    if (isPunching) return;
    const targetRecordId = activeRecord?.id;
    const activeBrk = myStatus?.activeBreak;
    if (!targetRecordId || !activeBrk) {
      setFeedback({
        type: 'error',
        message: 'No hay ninguna pausa activa para finalizar.'
      });
      return;
    }

    const safetyCheck = canSafelyInitiateAttendanceAction(pendingIdemState, isUncertainResult, 'BREAK_OUT');
    if (!safetyCheck.allowed) {
      setFeedback({
        type: 'warning',
        message: safetyCheck.warning || 'Acción no permitida mientras haya una marcación en estado incierto.'
      });
      return;
    }

    setIsPunching(true);
    setFeedback(null);

    const { state, key } = resolveAttendanceIdempotencyKey(
      pendingIdemState,
      'BREAK_OUT',
      currentEmployeeId,
      targetRecordId,
      activeBrk.id
    );
    setPendingIdemState(state);
    savePendingAttendanceAttempt(state);
    activeRequestIdRef.current = key;

    try {
      const breakRecord = await attendanceApi.breakOut(
        {
          attendanceRecordId: targetRecordId,
          attendanceBreakId: activeBrk.id,
          expectedBreakLockVersion: activeBrk.lockVersion
        },
        key
      );
      if (activeRequestIdRef.current === key) {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        setIsOpenBreakExitModalOpen(false);
        setExitModalBreakInfo(null);
        setFeedback({
          type: 'success',
          message: `Pausa finalizada a las ${formatAttendanceTime(breakRecord.breakOutAt, timeZone)} (duración: ${breakRecord.durationMinutes ?? 0}m).`
        });
        await fetchPersonalAttendance();
      }
    } catch (err) {
      if (activeRequestIdRef.current !== key) return;
      const { pendingState, isUncertain } = handleAttendanceIdempotencyError(state, err);
      setPendingIdemState(pendingState);
      savePendingAttendanceAttempt(pendingState);
      setIsUncertainResult(isUncertain);

      if (isUncertain) {
        setFeedback({
          type: 'warning',
          message: 'Error de red al finalizar la pausa. El resultado en el servidor es incierto. Se conserva la clave para reintentar.'
        });
      } else if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `No se pudo finalizar la pausa (${err.code}).`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al finalizar la pausa intrajornada.'
        });
      }
    } finally {
      setIsPunching(false);
    }
  };

  const handleCompoundClockOut = async () => {
    if (isPunching) return;
    const targetRecordId = activeRecord?.id;
    const brkInfo = exitModalBreakInfo || myStatus?.activeBreak;
    if (!targetRecordId || !brkInfo) {
      setFeedback({
        type: 'error',
        message: 'No se identificó la jornada o la pausa activa para cerrar conjuntamente.'
      });
      return;
    }

    const breakId = 'breakId' in brkInfo ? brkInfo.breakId : (brkInfo as any).id;
    if (!breakId) {
      setFeedback({
        type: 'error',
        message: 'No se identificó la pausa activa para cerrar conjuntamente.'
      });
      return;
    }

    setIsPunching(true);
    setFeedback(null);

    const { state, key } = resolveAttendanceIdempotencyKey(
      pendingIdemState,
      'CLOCK_OUT',
      currentEmployeeId,
      targetRecordId
    );
    setPendingIdemState(state);
    savePendingAttendanceAttempt(state);
    activeRequestIdRef.current = key;

    try {
      const record = await attendanceApi.clockOut(
        {
          attendanceRecordId: targetRecordId,
          expectedRecordLockVersion: activeRecord?.lockVersion ?? 0,
          closeOpenBreak: true,
          attendanceBreakId: breakId,
          expectedBreakLockVersion: brkInfo.lockVersion ?? 0
        },
        key
      );
      if (activeRequestIdRef.current === key) {
        clearPendingAttendanceAttempt();
        setPendingIdemState(null);
        setIsUncertainResult(false);
        setIsOpenBreakExitModalOpen(false);
        setExitModalBreakInfo(null);
        setFeedback({
          type: 'success',
          message: `Pausa finalizada y salida de jornada registrada con éxito a las ${formatAttendanceTime(record.clockOutAt, timeZone)}.`
        });
        await fetchPersonalAttendance();
      }
    } catch (err) {
      if (activeRequestIdRef.current !== key) return;
      const { pendingState, isUncertain } = handleAttendanceIdempotencyError(state, err);
      setPendingIdemState(pendingState);
      savePendingAttendanceAttempt(pendingState);
      setIsUncertainResult(isUncertain);

      if (isUncertain) {
        setFeedback({
          type: 'warning',
          message: 'Error de red al registrar salida conjunta. El resultado en el servidor es incierto. Se conserva la clave para reintentar.'
        });
      } else if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `No se pudo registrar la salida conjunta (${err.code}).`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error al registrar la salida conjunta.'
        });
      }
    } finally {
      setIsPunching(false);
    }
  };

  const handleVerifyServerStatus = async () => {
    setIsLoadingPersonal(true);
    try {
      const [statusData, recordsData] = await Promise.all([
        attendanceApi.getMyAttendanceStatus(),
        attendanceApi.getMyAttendanceRecords()
      ]);
      setMyStatus(statusData);
      setMyRecords(recordsData);

      if (isUncertainResult && pendingIdemState) {
        // Intenta recuperar confirmación concluyente desde api_operations
        try {
          const op = await attendanceApi.getAttendanceOperationStatus(pendingIdemState.key);
          if (op.status === 'COMPLETED' && op.outcome === 'SUCCEEDED' && op.response) {
            clearPendingAttendanceAttempt();
            setPendingIdemState(null);
            setIsUncertainResult(false);
            setFeedback({
              type: 'success',
              message: `Operación confirmada oficialmente por el servidor (${pendingIdemState.action === 'CLOCK_IN' ? 'Entrada' : 'Salida'} a las ${formatAttendanceTime(op.response.clockOutAt || op.response.clockInAt, timeZone)}).`
            });
            await fetchPersonalAttendance();
            return;
          }
        } catch {
          // Si 404 u otro error: la operación no figura completada en api_operations
        }

        // Evaluación NEUTRAL: no asume éxito de la marcación concreta ni descarta la clave
        const evalResult = evaluateServerStatusForUncertainAttempt(
          pendingIdemState,
          statusData.status
        );
        setFeedback({
          type: 'warning',
          message: evalResult.neutralMessage
        });
        // Conserva isUncertainResult = true y pendingIdemState intactos
      } else {
        setFeedback({
          type: 'success',
          message: 'Estado de asistencia actualizado correctamente desde el servidor.'
        });
      }
    } catch {
      setFeedback({
        type: 'error',
        message: 'No se pudo conectar con el servidor para consultar el estado. Comprueba tu conexión e intenta de nuevo.'
      });
    } finally {
      setIsLoadingPersonal(false);
    }
  };

  const handleClearFilters = () => {
    setFilterEmployeeId('');
    setFilterFrom('');
    setFilterTo('');
    setFilterStatus('ALL');
  };

  const handleExportExcel = async () => {
    if (orgRecords.length === 0) {
      setFeedback({
        type: 'warning',
        message: 'No hay registros de asistencia para exportar con los filtros seleccionados.'
      });
      return;
    }
    setIsExporting(true);
    try {
      const filters = {
        employeeId: filterEmployeeId || undefined,
        from: filterFrom || undefined,
        to: filterTo || undefined,
        status: filterStatus !== 'ALL' ? (filterStatus as AttendanceRecordStatus) : undefined
      };
      await attendanceApi.exportOrganizationAttendance(filters);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setFeedback({
          type: 'error',
          message: err.detail || `Error (${err.code}): No se pudo exportar el archivo de asistencia.`
        });
      } else {
        setFeedback({
          type: 'error',
          message: 'Error de conexión al exportar los registros de asistencia.'
        });
      }
    } finally {
      setIsExporting(false);
    }
  };

  const isOpen = myStatus?.status === 'ABIERTA';
  const activeRecord = myStatus?.activeRecord;
  const lastRecord = myStatus?.lastRecord;

  return (
    <div className="attendance-page">
      {/* ── Encabezado Institucional ── */}
      <header className="attendance__header">
        <img className="attendance__illustration page-header-art" src={attendanceIllustration} alt="" aria-hidden="true" />
        <div className="attendance__header-content">
          <span className="attendance__eyebrow">Control de Jornadas</span>
          <h1 className="attendance__title">Asistencia</h1>
          <p className="attendance__subtitle">
            {activeTab === 'PERSONAL'
              ? 'Registra tu jornada y consulta tu historial de asistencia.'
              : `Registro oficial de entrada y salida y consulta de registros de jornada en la zona horaria institucional (${timeZone}).`}
          </p>
        </div>
      </header>

      {/* ── Banner de Alerta / Feedback ── */}
      {feedback && (
        <div
          className={`attendance-alert attendance-alert--${feedback.type}`}
          role="alert"
          aria-live="polite"
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            {feedback.type === 'error' || feedback.type === 'warning' ? (
              <IconAlertTriangle size={18} />
            ) : (
              <IconCheck size={18} />
            )}
            <span>{feedback.message}</span>
          </div>
          <button
            type="button"
            className="attendance-alert__close"
            onClick={() => setFeedback(null)}
            aria-label="Cerrar notificación"
          >
            <IconClose size={16} />
          </button>
        </div>
      )}

      {/* ── Banner de Resultado Incierto (Fallo de Red en Marcación) ── */}
      {isUncertainResult && pendingIdemState && (
        <div className="attendance-uncertain-banner" role="alert">
          <div className="attendance-uncertain-banner__header">
            <IconAlertTriangle size={20} />
            <span>Resultado de marcación incierto tras error de red</span>
          </div>
          <p className="attendance-uncertain-banner__text">
            Ocurrió una interrupción de red al registrar tu {pendingIdemState.action === 'CLOCK_IN' ? 'entrada' : 'salida'}.
            No se pudo confirmar si el servidor procesó la solicitud. Para evitar marcaciones duplicadas o cerrar una jornada distinta por una respuesta tardía,
            se conserva la clave de idempotencia original.
          </p>
          <div style={{ fontSize: 13, background: 'rgba(255,255,255,0.7)', padding: '8px 12px', borderRadius: 6, color: '#78350f' }}>
            Estado observado en el servidor: <strong>{isOpen ? 'Jornada abierta' : 'Sin jornada activa'}</strong>.
            (Este estado general no confirma el resultado de tu solicitud específica ni permite descartarla con seguridad).
          </div>
          <div className="attendance-uncertain-banner__actions">
            <button
              type="button"
              className="attendance-btn-retry"
              onClick={pendingIdemState.action === 'CLOCK_IN' ? handleClockIn : handleClockOut}
              disabled={isPunching}
            >
              <IconClock size={16} />
              {isPunching
                ? 'Reintentando con la misma clave...'
                : `Reintentar ${pendingIdemState.action === 'CLOCK_IN' ? 'Entrada' : 'Salida'} con su clave`}
            </button>
            <button
              type="button"
              className="attendance-btn-verify"
              onClick={handleVerifyServerStatus}
              disabled={isLoadingPersonal}
            >
              <IconRefresh size={14} />
              Consultar estado del servidor
            </button>
          </div>
        </div>
      )}

      {/* ── Selector de Pestañas (para supervisores y administradores) ── */}
      {isSupervisorOrAdmin && (
        <nav className="attendance-tabs" aria-label="Vistas de asistencia">
          {hasEmployeeId && (
            <button
              type="button"
              className={`attendance-tab attendance-tab--personal ${activeTab === 'PERSONAL' ? 'attendance-tab--active' : ''}`}
              aria-current={activeTab === 'PERSONAL' ? 'page' : undefined}
              onClick={() => {
                setActiveTab('PERSONAL');
                navigate('/app/asistencia?tab=personal', { replace: true });
                setFeedback(null);
              }}
            >
              <IconClock size={16} />
              Mi marcaje
            </button>
          )}
          <button
            type="button"
            className={`attendance-tab attendance-tab--records ${activeTab === 'ORGANIZATION' ? 'attendance-tab--active' : ''}`}
            aria-current={activeTab === 'ORGANIZATION' ? 'page' : undefined}
            onClick={() => {
              setActiveTab('ORGANIZATION');
              navigate('/app/asistencia?tab=equipo', { replace: true });
              setFeedback(null);
            }}
          >
            <IconUsers size={16} />
            Registros del equipo
          </button>
          <button
            type="button"
            className={`attendance-tab attendance-tab--review ${activeTab === 'CORRECTIONS' ? 'attendance-tab--active' : ''}`}
            aria-current={activeTab === 'CORRECTIONS' ? 'page' : undefined}
            onClick={() => {
              setActiveTab('CORRECTIONS');
              navigate('/app/asistencia?tab=solicitudes', { replace: true });
              setFeedback(null);
            }}
          >
            <IconFile size={16} />
            Solicitudes de revisión
          </button>
          <button
            type="button"
            className={`attendance-tab attendance-tab--comparison ${activeTab === 'COMPARISON' ? 'attendance-tab--active' : ''}`}
            aria-current={activeTab === 'COMPARISON' ? 'page' : undefined}
            onClick={() => {
              setActiveTab('COMPARISON');
              navigate('/app/asistencia?tab=comparacion', { replace: true });
              setFeedback(null);
            }}
          >
            <IconCalendar size={16} />
            Comparación con turnos
          </button>
          <button
            type="button"
            className={`attendance-tab attendance-tab--report ${activeTab === 'HOURS_REPORT' ? 'attendance-tab--active' : ''}`}
            aria-current={activeTab === 'HOURS_REPORT' ? 'page' : undefined}
            onClick={() => {
              setActiveTab('HOURS_REPORT');
              navigate('/app/asistencia?tab=horas', { replace: true });
              setFeedback(null);
            }}
          >
            <IconClock size={16} />
            Reporte de horas
          </button>
        </nav>
      )}

      {/* ── VISTA 1: MARCAJE Y REGISTROS PERSONALES ── */}
      {activeTab === 'PERSONAL' && (hasEmployeeId || isCollaborator) && (
        <div className="attendance-personal">
          {/* Tarjeta de Marcación (Clock In / Clock Out) */}
          <section className="attendance-punch-card" aria-label="Terminal de marcación">
            <div className="attendance-punch-card__header">
              <div className="attendance-punch-card__status-wrap">
                {isOpen && myStatus?.activeBreak ? (
                  <span className="attendance-status-badge attendance-status-badge--break">
                    <span className="attendance-status-badge__dot" aria-hidden="true" />
                    EN PAUSA
                  </span>
                ) : (
                  <span
                    className={`attendance-status-badge ${
                      isOpen ? 'attendance-status-badge--open' : 'attendance-status-badge--closed'
                    }`}
                  >
                    <span className="attendance-status-badge__dot" aria-hidden="true" />
                    {isLoadingPersonal && !myStatus ? 'CONSULTANDO ESTADO' : !myStatus ? 'ESTADO NO DISPONIBLE' : isOpen ? 'JORNADA ABIERTA' : 'SIN JORNADA ACTIVA'}
                  </span>
                )}
              </div>
              <span className="attendance-punch-card__timezone">
                Zona horaria: <strong>{timeZone}</strong>
              </span>
            </div>

            <div className="attendance-punch-card__body">
              <div className="attendance-punch-card__info">
                {isUncertainResult && pendingIdemState ? (
                  <>
                    <span className="attendance-punch-card__info-label">Marcación pendiente de confirmación</span>
                    <span className="attendance-punch-card__info-val">
                      {pendingIdemState.action === 'CLOCK_IN' ? 'Entrada en estado incierto' : 'Salida en estado incierto'}
                    </span>
                    <span className="attendance-punch-card__info-sub">
                      Ocurrió un error de red. Usa el botón de reintento para que el servidor confirme el resultado de forma segura con su clave.
                    </span>
                  </>
                ) : !myStatus ? (
                  <>
                    <span className="attendance-punch-card__info-label">Estado de asistencia</span>
                    <span className="attendance-punch-card__info-val">{isLoadingPersonal ? 'Consultando tu jornada…' : 'No se pudo consultar tu jornada'}</span>
                    <span className="attendance-punch-card__info-sub">Actualiza para consultar el estado de tu asistencia.</span>
                  </>
                ) : isOpen && activeRecord ? (
                  myStatus?.activeBreak ? (
                    <>
                      <span className="attendance-punch-card__info-label">Pausa intrajornada activa</span>
                      <span className="attendance-punch-card__info-val">
                        {myStatus.activeBreak.breakType} ({myStatus.activeBreak.isComputable ? 'Computable' : 'No computable según configuración'})
                      </span>
                      <span className="attendance-punch-card__info-sub">
                        Pausa iniciada a las {formatAttendanceTime(myStatus.activeBreak.breakInAt, timeZone)} (tiempo en pausa: {calculateAttendanceDuration(myStatus.activeBreak.breakInAt, new Date(currentTimeTick).toISOString())}) | Jornada iniciada: {formatAttendanceTime(activeRecord.clockInAt, timeZone)}
                      </span>
                    </>
                  ) : (
                    <>
                      <span className="attendance-punch-card__info-label">Entrada registrada</span>
                      <span className="attendance-punch-card__info-val">
                        {formatAttendanceTime(activeRecord.clockInAt, timeZone)}
                      </span>
                      <span className="attendance-punch-card__info-sub">
                        Fecha: {formatAttendanceDate(activeRecord.clockInAt, timeZone)} (
                        {calculateAttendanceDuration(activeRecord.clockInAt, null)})
                      </span>
                    </>
                  )
                ) : lastRecord ? (
                  <>
                    <span className="attendance-punch-card__info-label">Última jornada registrada</span>
                    <span className="attendance-punch-card__info-val">
                      Salida a las {formatAttendanceTime(lastRecord.clockOutAt, timeZone)}
                    </span>
                    <span className="attendance-punch-card__info-sub">
                      Entrada: {formatAttendanceTime(lastRecord.clockInAt, timeZone)} | Duración:{' '}
                      {calculateAttendanceDuration(lastRecord.clockInAt, lastRecord.clockOutAt)}
                    </span>
                  </>
                ) : (
                  <>
                    <span className="attendance-punch-card__info-label">Estado de registro</span>
                    <span className="attendance-punch-card__info-val">No tienes una jornada abierta</span>
                    <span className="attendance-punch-card__info-sub">
                      Presiona el botón para registrar tu entrada oficial.
                    </span>
                  </>
                )}
              </div>

              {isUncertainResult && pendingIdemState ? (
                <button
                  type="button"
                  className={`attendance-punch-btn ${
                    pendingIdemState.action === 'CLOCK_IN' ? 'attendance-punch-btn--in' : 'attendance-punch-btn--out'
                  }`}
                  onClick={pendingIdemState.action === 'CLOCK_IN' ? handleClockIn : handleClockOut}
                  disabled={isPunching || isLoadingPersonal}
                >
                  <IconClock size={18} />
                  {isPunching
                    ? 'Reintentando...'
                    : `Reintentar ${pendingIdemState.action === 'CLOCK_IN' ? 'Entrada' : 'Salida'} con su clave`}
                </button>
              ) : isOpen ? (
                <div style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap' }}>
                  {myStatus?.activeBreak ? (
                    <button
                      type="button"
                      className="attendance-punch-btn attendance-punch-btn--break-out"
                      onClick={handleBreakOut}
                      disabled={isPunching || isLoadingPersonal}
                    >
                      <IconCoffee size={18} />
                      {isPunching ? 'Finalizando pausa...' : 'Finalizar Pausa'}
                    </button>
                  ) : (
                    <button
                      type="button"
                      className="attendance-punch-btn attendance-punch-btn--break-in"
                      onClick={() => setIsBreakModalOpen(true)}
                      disabled={isPunching || isLoadingPersonal}
                    >
                      <IconCoffee size={18} />
                      Iniciar Pausa
                    </button>
                  )}
                  <button
                    type="button"
                    className="attendance-punch-btn attendance-punch-btn--out"
                    onClick={handleClockOut}
                    disabled={isPunching || isLoadingPersonal}
                  >
                    <IconClock size={18} />
                    {isPunching ? 'Registrando salida...' : 'Marcar Salida'}
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  className="attendance-punch-btn attendance-punch-btn--in"
                  onClick={handleClockIn}
                  disabled={isPunching || isLoadingPersonal || !myStatus}
                >
                  <IconClock size={18} />
                  {isPunching ? 'Registrando entrada...' : 'Marcar Entrada'}
                </button>
              )}
            </div>
          </section>

          {/* Historial de Registros Personales y Solicitudes de Revisión */}
          <section className="attendance-table-container" aria-label="Historial de marcaciones personales">
            <div className="attendance-personal__history-header">
              <div className="attendance-subtabs" role="group" aria-label="Vistas de historial personal">
                <button
                  type="button"
                  className={`attendance-subtab ${personalSubTab === 'RECORDS' ? 'attendance-subtab--active' : ''}`}
                  aria-pressed={personalSubTab === 'RECORDS'}
                  onClick={() => setPersonalSubTab('RECORDS')}
                >
                  Mis jornadas ({myRecords.length})
                </button>
                <button
                  type="button"
                  className={`attendance-subtab ${personalSubTab === 'CORRECTIONS' ? 'attendance-subtab--active' : ''}`}
                  aria-pressed={personalSubTab === 'CORRECTIONS'}
                  onClick={() => setPersonalSubTab('CORRECTIONS')}
                >
                  Mis solicitudes de revisión ({myCorrectionRequests.length})
                </button>
              </div>
              <button
                type="button"
                className="attendance-filters__btn attendance-filters__btn--secondary"
                onClick={() => {
                  fetchPersonalAttendance();
                  fetchMyCorrectionRequests();
                }}
                disabled={isLoadingPersonal || isLoadingMyCorrections}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <IconRefresh size={14} />
                Actualizar
              </button>
            </div>

            {personalSubTab === 'RECORDS' ? (
              isLoadingPersonal ? (
                <div style={{ padding: 32, textAlign: 'center', color: '#64748b' }}>
                  Cargando registros...
                </div>
              ) : myRecords.length === 0 ? (
                <div className="attendance-empty-state">
                  <span className="attendance-empty-state__illustration"><IconCalendar size={24} className="attendance-empty-state__icon" /></span>
                  <h3 className="attendance-empty-state__title">Sin registros de asistencia</h3>
                  <p className="attendance-empty-state__text">
                    Tus jornadas registradas aparecerán aquí.
                  </p>
                </div>
              ) : (
                <table className="attendance-table">
                  <thead>
                    <tr>
                      <th>Fecha</th>
                      <th>Hora Entrada</th>
                      <th>Hora Salida</th>
                      <th>Duración</th>
                      <th>Estado</th>
                      <th>Acciones</th>
                    </tr>
                  </thead>
                  <tbody>
                    {myRecords.map((r) => {
                      const isOvernight = isAttendanceOvernight(r.clockInAt, r.clockOutAt, timeZone);
                      return (
                        <tr key={r.id}>
                          <td style={{ fontWeight: 600 }}>{formatAttendanceDate(r.clockInAt, timeZone)}</td>
                          <td>{formatAttendanceTime(r.clockInAt, timeZone)}</td>
                          <td>
                            {r.clockOutAt ? (
                              <>
                                {formatAttendanceTime(r.clockOutAt, timeZone)}
                                {isOvernight && (
                                  <span className="attendance-badge-overnight" title="Jornada que cruzó medianoche">
                                    +1 día
                                  </span>
                                )}
                              </>
                            ) : (
                              <span style={{ color: '#059669', fontStyle: 'italic' }}>En curso</span>
                            )}
                          </td>
                          <td>{calculateAttendanceDuration(r.clockInAt, r.clockOutAt)}</td>
                          <td>
                            <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                              <span
                                className={`attendance-status-badge ${
                                  r.status === 'ABIERTA'
                                    ? 'attendance-status-badge--open'
                                    : 'attendance-status-badge--closed'
                                }`}
                              >
                                {r.status === 'ABIERTA' ? 'Abierta' : 'Cerrada'}
                              </span>
                              {r.breaks && r.breaks.length > 0 && (
                                <span
                                  className="attendance-badge-breaks"
                                  title={`${r.breaks.length} pausas reales de asistencia registradas`}
                                >
                                  <IconCoffee size={12} />
                                  {r.breaks.length} {r.breaks.length === 1 ? 'pausa real' : 'pausas reales'}
                                </span>
                              )}
                              {r.isCorrected && (
                                <span className="attendance-badge-corrected" title="Jornada corregida formalmente">
                                  Corregida
                                </span>
                              )}
                            </div>
                          </td>
                          <td>
                            <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                              <button
                                type="button"
                                className="attendance-btn-link"
                                onClick={() => setRequestCorrectionTarget(r)}
                                title="Solicitar revisión de este registro de asistencia"
                              >
                                Solicitar revisión
                              </button>
                              {r.isCorrected && (
                                <button
                                  type="button"
                                  className="attendance-btn-link"
                                  onClick={() => setHistoryTarget(r)}
                                  title="Ver historial de correcciones"
                                  style={{ color: '#059669' }}
                                >
                                  Ver historial
                                </button>
                              )}
                            </div>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              )
            ) : (
              /* Pestaña: Mis solicitudes de revisión */
              isLoadingMyCorrections ? (
                <div style={{ padding: 32, textAlign: 'center', color: '#64748b' }}>
                  Cargando solicitudes de revisión...
                </div>
              ) : myCorrectionRequests.length === 0 ? (
                <div className="attendance-empty-state">
                  <IconFile size={36} className="attendance-empty-state__icon" />
                  <h3 className="attendance-empty-state__title">Sin solicitudes de revisión</h3>
                  <p className="attendance-empty-state__text">
                    No has enviado solicitudes de revisión de asistencia. Si encuentras alguna discrepancia en tus marcaciones, puedes solicitar su revisión desde la pestaña "Mis jornadas".
                  </p>
                </div>
              ) : (
                <table className="attendance-table">
                  <thead>
                    <tr>
                      <th>Fecha Solicitud</th>
                      <th>Marcación</th>
                      <th>Marcación Registrada</th>
                      <th>Propuesta (informativa)</th>
                      <th>Motivo</th>
                      <th>Estado</th>
                      <th>Resolución</th>
                    </tr>
                  </thead>
                  <tbody>
                    {myCorrectionRequests.map((c) => {
                      const origPunch = c.targetField === 'ENTRADA' ? c.recordClockInAt : c.recordClockOutAt;
                      return (
                        <tr key={c.id}>
                          <td style={{ fontWeight: 600 }}>{formatAttendanceDate(c.createdAt, timeZone)}</td>
                          <td>
                            <span style={{ fontWeight: 600, color: c.targetField === 'ENTRADA' ? '#4f46e5' : '#e11d48' }}>
                              {c.targetField === 'ENTRADA' ? 'Entrada' : 'Salida'}
                            </span>
                          </td>
                          <td>
                            {origPunch ? formatAttendanceDateTime(origPunch, timeZone) : 'Sin marcación registrada'}
                          </td>
                          <td>
                            {c.proposedDateTime ? (
                              <span title="Hora propuesta de carácter informativo">
                                {formatAttendanceDateTime(c.proposedDateTime, timeZone)}
                              </span>
                            ) : (
                              <span style={{ color: '#94a3b8' }}>—</span>
                            )}
                          </td>
                          <td style={{ maxWidth: 220, overflowWrap: 'break-word' }}>{c.reason}</td>
                          <td>
                            <span
                              className={`attendance-status-badge ${
                                c.status === 'PENDIENTE'
                                  ? 'attendance-status-badge--pending'
                                  : c.status === 'REVISADA'
                                  ? 'attendance-status-badge--reviewed'
                                  : c.status === 'APLICADA'
                                  ? 'attendance-status-badge--applied'
                                  : 'attendance-status-badge--rejected'
                              }`}
                            >
                              {c.status === 'PENDIENTE'
                                ? 'Pendiente'
                                : c.status === 'REVISADA'
                                ? 'Revisada'
                                : c.status === 'APLICADA'
                                ? 'Aplicada'
                                : 'Rechazada'}
                            </span>
                          </td>
                          <td style={{ fontSize: 12 }}>
                            {c.status === 'PENDIENTE' ? (
                              <span style={{ color: '#92400e', fontStyle: 'italic' }}>En espera de revisión por supervisor</span>
                            ) : (
                              <div>
                                <div>
                                  <strong>{c.reviewerDisplayName || 'Supervisor'}</strong>{' '}
                                  <span style={{ color: '#64748b' }}>({formatAttendanceDate(c.reviewedAt, timeZone)})</span>
                                </div>
                                {c.reviewComment && (
                                  <div style={{ color: '#475569', fontStyle: 'italic', marginTop: 2 }}>
                                    "{c.reviewComment}"
                                  </div>
                                )}
                              </div>
                            )}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              )
            )}
          </section>
        </div>
      )}

      {/* ── VISTA 2: CONSULTA ORGANIZACIONAL (ADMIN Y SUPERVISOR) ── */}
      {activeTab === 'ORGANIZATION' && isSupervisorOrAdmin && (() => {
        const hasActiveTeamFilters = Boolean(
          filterEmployeeId || filterFrom || filterTo || filterStatus !== 'ALL'
        );
        const hasAnyTeamAction = orgRecords.some((r) => Boolean(r.isCorrected));

        return (
          <section className="attendance-team-card" aria-label="Registros del equipo">
            <header className="attendance-team-card__header">
              <div className="attendance-team-card__heading">
                <div className="attendance-team-card__title-row">
                  <h2>Registros del equipo</h2>
                  <span className="attendance-results__count" aria-live="polite">
                    {isLoadingOrg
                      ? 'Consultando…'
                      : `${orgRecords.length} ${orgRecords.length === 1 ? 'registro' : 'registros'}`}
                  </span>
                </div>
              </div>
              <button
                type="button"
                className="attendance-team-card__export-btn"
                onClick={handleExportExcel}
                disabled={isLoadingOrg || isExporting || orgRecords.length === 0}
                title="Exportar los registros filtrados visibles a Excel (.xlsx)"
              >
                <IconDownload size={15} aria-hidden="true" />
                <span>{isExporting ? 'Exportando...' : 'Exportar resultados'}</span>
              </button>
            </header>

            <form
              className="attendance-team-filters"
              onSubmit={(e) => {
                e.preventDefault();
                fetchOrgAttendance();
              }}
            >
              <div className="attendance-filters__group attendance-filters__group--employee">
                <label htmlFor="filter-employee" className="attendance-filters__label">
                  Colaborador
                </label>
                <select
                  id="filter-employee"
                  className="attendance-filters__select"
                  value={filterEmployeeId}
                  onChange={(e) => setFilterEmployeeId(e.target.value)}
                >
                  <option value="">Todos los colaboradores</option>
                  {employees.map((emp) => (
                    <option key={emp.id} value={emp.id}>
                      {emp.code} - {emp.displayName}
                    </option>
                  ))}
                </select>
              </div>

              <div className="attendance-filters__group">
                <label htmlFor="filter-from" className="attendance-filters__label">
                  Desde
                </label>
                <DatePicker
                  timeZone={timeZone}
                  id="filter-from"
                  className="attendance-filters__input"
                  value={filterFrom}
                  onSelectDate={(value) => setFilterFrom(value)}
                />
              </div>

              <div className="attendance-filters__group">
                <label htmlFor="filter-to" className="attendance-filters__label">
                  Hasta
                </label>
                <DatePicker
                  timeZone={timeZone}
                  id="filter-to"
                  className="attendance-filters__input"
                  value={filterTo}
                  onSelectDate={(value) => setFilterTo(value)}
                />
              </div>

              <div className="attendance-filters__group">
                <label htmlFor="filter-status" className="attendance-filters__label">
                  Estado
                </label>
                <select
                  id="filter-status"
                  className="attendance-filters__select"
                  value={filterStatus}
                  onChange={(e) => setFilterStatus(e.target.value)}
                >
                  <option value="ALL">Todos los estados</option>
                  <option value="ABIERTA">Abierta</option>
                  <option value="CERRADA">Cerrada</option>
                </select>
              </div>

              <div className="attendance-team-filters__actions">
                <button
                  type="submit"
                  className="attendance-filters__btn attendance-filters__btn--primary"
                  disabled={isLoadingOrg}
                >
                  Aplicar filtros
                </button>
                <button
                  type="button"
                  className="attendance-filters__btn attendance-filters__btn--ghost"
                  onClick={handleClearFilters}
                  disabled={isLoadingOrg || !hasActiveTeamFilters}
                >
                  Limpiar filtros
                </button>
              </div>
            </form>

            {isLoadingOrg ? (
              <div className="attendance-team-loading" role="status">
                Cargando registros del equipo...
              </div>
            ) : orgRecords.length === 0 ? (
              <div className="attendance-empty-state">
                <span className="attendance-empty-state__illustration">
                  <IconCalendar size={26} className="attendance-empty-state__icon" />
                </span>
                <h3 className="attendance-empty-state__title">
                  {hasActiveTeamFilters ? 'No hay registros que coincidan con los filtros' : 'Sin registros disponibles'}
                </h3>
                <p className="attendance-empty-state__text">
                  {hasActiveTeamFilters
                    ? 'Ajusta el colaborador, el rango de fechas o el estado, o limpia los filtros para ver todo el equipo.'
                    : 'Aún no se han registrado entradas o salidas del equipo en la organización.'}
                </p>
                {hasActiveTeamFilters && (
                  <button
                    type="button"
                    className="attendance-filters__btn attendance-filters__btn--ghost"
                    onClick={handleClearFilters}
                  >
                    Limpiar filtros
                  </button>
                )}
              </div>
            ) : (
              <div className="attendance-team-table-scroll">
                <table className="attendance-table attendance-table--team">
                  <thead>
                    <tr>
                      <th>Colaborador</th>
                      <th>Fecha inicio</th>
                      <th>Entrada</th>
                      <th>Salida</th>
                      <th>Duración</th>
                      <th>Estado</th>
                      {hasAnyTeamAction && <th>Acciones</th>}
                    </tr>
                  </thead>
                  <tbody>
                    {orgRecords.map((r) => {
                      const isOvernight = isAttendanceOvernight(r.clockInAt, r.clockOutAt, timeZone);
                      return (
                        <tr key={r.id}>
                          <td>
                            <div className="attendance-team-emp">
                              <strong className="attendance-team-emp__name">{r.employeeDisplayName || '—'}</strong>
                              {r.employeeCode && <span className="attendance-team-emp__code">{r.employeeCode}</span>}
                            </div>
                          </td>
                          <td className="attendance-cell--num attendance-cell--date">
                            {formatAttendanceDate(r.clockInAt, timeZone)}
                          </td>
                          <td className="attendance-cell--num">{formatAttendanceTime(r.clockInAt, timeZone)}</td>
                          <td className="attendance-cell--num">
                            {r.clockOutAt ? (
                              <span className="attendance-cell__out">
                                <span>{formatAttendanceTime(r.clockOutAt, timeZone)}</span>
                                {isOvernight && (
                                  <span className="attendance-badge-overnight" title="Jornada que cruzó medianoche">
                                    +1 día
                                  </span>
                                )}
                              </span>
                            ) : (
                              <span className="attendance-cell__live">En curso</span>
                            )}
                          </td>
                          <td className="attendance-cell--num attendance-cell--duration">
                            {calculateAttendanceDuration(r.clockInAt, r.clockOutAt)}
                          </td>
                          <td>
                            <div className="attendance-cell__statuses">
                              <span
                                className={`attendance-status-badge ${
                                  r.status === 'ABIERTA'
                                    ? 'attendance-status-badge--open'
                                    : 'attendance-status-badge--closed'
                                }`}
                              >
                                <span className="attendance-status-badge__dot" aria-hidden="true" />
                                {r.status === 'ABIERTA' ? 'Abierta' : 'Cerrada'}
                              </span>
                              {r.isCorrected && (
                                <span className="attendance-badge-corrected" title="Jornada corregida formalmente">
                                  Corregida
                                </span>
                              )}
                            </div>
                          </td>
                          {hasAnyTeamAction && (
                            <td>
                              {r.isCorrected ? (
                                <button
                                  type="button"
                                  className="attendance-btn-link"
                                  onClick={() => setHistoryTarget(r)}
                                  title="Ver historial de correcciones"
                                >
                                  Ver historial
                                </button>
                              ) : (
                                <span className="attendance-cell__muted">—</span>
                              )}
                            </td>
                          )}
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        );
      })()}

      {/* ── VISTA 3: SOLICITUDES DE REVISIÓN DE ASISTENCIA (ADMIN Y SUPERVISOR) ── */}
      {activeTab === 'CORRECTIONS' && isSupervisorOrAdmin && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
          {/* Barra de Filtros */}
          <form
            className="attendance-filters"
            onSubmit={(e) => {
              e.preventDefault();
              fetchOrgCorrectionRequests();
            }}
          >
            <div className="attendance-filters__group">
              <label htmlFor="filter-correction-employee" className="attendance-filters__label">
                Colaborador
              </label>
              <select
                id="filter-correction-employee"
                className="attendance-filters__select"
                value={correctionFilterEmployeeId}
                onChange={(e) => setCorrectionFilterEmployeeId(e.target.value)}
              >
                <option value="">Todos los colaboradores</option>
                {employees.map((emp) => (
                  <option key={emp.id} value={emp.id}>
                    {emp.code} - {emp.displayName}
                  </option>
                ))}
              </select>
            </div>

            <div className="attendance-filters__group">
              <label htmlFor="filter-correction-status" className="attendance-filters__label">
                Estado
              </label>
              <select
                id="filter-correction-status"
                className="attendance-filters__select"
                value={correctionFilterStatus}
                onChange={(e) => setCorrectionFilterStatus(e.target.value)}
              >
                <option value="ALL">Todos los estados</option>
                <option value="PENDIENTE">Pendientes de revisión</option>
                <option value="REVISADA">Revisadas</option>
                <option value="RECHAZADA">Rechazadas</option>
              </select>
            </div>

            <div className="attendance-filters__actions">
              <button
                type="submit"
                className="attendance-filters__btn attendance-filters__btn--primary"
                disabled={isLoadingOrgCorrections}
              >
                Filtrar
              </button>
              <button
                type="button"
                className="attendance-filters__btn attendance-filters__btn--secondary"
                onClick={() => {
                  setCorrectionFilterEmployeeId('');
                  setCorrectionFilterStatus('ALL');
                }}
              >
                Limpiar
              </button>
              <button
                type="button"
                className="attendance-filters__btn attendance-filters__btn--secondary"
                onClick={fetchOrgCorrectionRequests}
                disabled={isLoadingOrgCorrections}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <IconRefresh size={14} />
                Actualizar
              </button>
            </div>
          </form>

          {/* Tabla de Solicitudes Organizacionales */}
          <section className="attendance-table-container" aria-label="Solicitudes de corrección de asistencia del equipo">
            {!isLoadingOrgCorrections && orgCorrectionRequests.length > 0 && (
              <div className="attendance-results__header">
                <div>
                  <h2>Solicitudes de revisión de asistencia</h2>
                  <p>Auditoría y resolución de solicitudes de corrección de marcaciones.</p>
                </div>
                <span className="attendance-results__count">
                  {orgCorrectionRequests.length} {orgCorrectionRequests.length === 1 ? 'solicitud' : 'solicitudes'}
                </span>
              </div>
            )}

            {isLoadingOrgCorrections ? (
              <div style={{ padding: 32, textAlign: 'center', color: '#64748b' }}>
                Cargando solicitudes de revisión...
              </div>
            ) : orgCorrectionRequests.length === 0 ? (
              <div className="attendance-empty-state">
                <span className="attendance-empty-state__illustration">
                  <IconFile size={26} className="attendance-empty-state__icon" />
                </span>
                <h3 className="attendance-empty-state__title">Sin solicitudes encontradas</h3>
                <p className="attendance-empty-state__text">
                  No se encontraron solicitudes de corrección de asistencia para los filtros seleccionados en la organización.
                </p>
              </div>
            ) : (
              <div className="attendance-corrections-scroll" role="region" aria-label="Tabla de solicitudes" tabIndex={0}>
              <table className="attendance-table attendance-table--corrections">
                <thead>
                  <tr>
                    <th>Colaborador</th>
                    <th>Fecha Solicitud</th>
                    <th>Marcación</th>
                    <th>Marcación Registrada</th>
                    <th>Propuesta (informativa)</th>
                    <th>Motivo</th>
                    <th>Estado</th>
                    <th>Acciones / Auditoría</th>
                  </tr>
                </thead>
                <tbody>
                  {orgCorrectionRequests.map((c) => {
                    const origPunch = c.targetField === 'ENTRADA' ? c.recordClockInAt : c.recordClockOutAt;
                    return (
                      <tr key={c.id}>
                        <td>
                          <div style={{ display: 'flex', flexDirection: 'column' }}>
                            <span style={{ fontWeight: 600 }}>{c.employeeDisplayName || '—'}</span>
                            <span style={{ fontSize: 11, color: '#64748b' }}>{c.employeeCode || ''}</span>
                          </div>
                        </td>
                        <td style={{ fontWeight: 600 }}>{formatAttendanceDate(c.createdAt, timeZone)}</td>
                        <td>
                          <span style={{ fontWeight: 600, color: c.targetField === 'ENTRADA' ? '#4f46e5' : '#e11d48' }}>
                            {({ ENTRADA: 'Entrada', SALIDA: 'Salida', PAUSA_AGREGAR: 'Añadir pausa', PAUSA_INICIO: 'Inicio de pausa', PAUSA_FIN: 'Fin de pausa', PAUSA_ANULAR: 'Anular pausa' } as Record<string, string>)[c.targetField] || c.targetField}
                          </span>
                        </td>
                        <td>
                          {origPunch ? formatAttendanceDateTime(origPunch, timeZone) : 'Sin marcación'}
                        </td>
                        <td>
                          {c.proposedDateTime ? (
                            <span title="Hora propuesta de carácter informativo">
                              {formatAttendanceDateTime(c.proposedDateTime, timeZone)}
                            </span>
                          ) : (
                            <span style={{ color: '#94a3b8' }}>—</span>
                          )}
                        </td>
                        <td style={{ maxWidth: 200, overflowWrap: 'break-word' }}>{c.reason}</td>
                        <td>
                          <span
                            className={`attendance-status-badge ${
                              c.status === 'PENDIENTE'
                                ? 'attendance-status-badge--pending'
                                : c.status === 'REVISADA'
                                ? 'attendance-status-badge--reviewed'
                                : c.status === 'APLICADA'
                                ? 'attendance-status-badge--applied'
                                : 'attendance-status-badge--rejected'
                            }`}
                          >
                            {c.status === 'PENDIENTE'
                              ? 'Pendiente'
                              : c.status === 'REVISADA'
                              ? 'Revisada'
                              : c.status === 'APLICADA'
                              ? 'Aplicada'
                              : 'Rechazada'}
                          </span>
                        </td>
                        <td>
                          {(() => {
                            const isOwnRequest = Boolean(
                              session?.user?.employeeId && c.employeeId === session.user.employeeId
                            );
                            const canApply = (c.status === 'PENDIENTE' || c.status === 'REVISADA') && !isOwnRequest;

                            if (c.status === 'PENDIENTE') {
                              return (
                                <div className="attendance-correction-actions">
                                  <button
                                    type="button"
                                    className="attendance-btn-xs attendance-btn-xs--success"
                                    onClick={() => {
                                      setReviewTarget(c);
                                      setReviewMode('REVIEW');
                                    }}
                                    title="Marcar como revisada"
                                  >
                                    Revisar
                                  </button>
                                  <button
                                    type="button"
                                    className="attendance-btn-xs attendance-btn-xs--danger"
                                    onClick={() => {
                                      setReviewTarget(c);
                                      setReviewMode('REJECT');
                                    }}
                                    title="Rechazar solicitud"
                                  >
                                    Rechazar
                                  </button>
                                  <button
                                    type="button"
                                    className="attendance-btn-xs attendance-btn-xs--primary"
                                    onClick={() => setApplyCorrectionTarget(c)}
                                    disabled={!canApply}
                                    title={
                                      isOwnRequest
                                        ? 'No puedes aplicar una corrección sobre tu propia solicitud'
                                        : 'Aplicar formalmente la corrección'
                                    }
                                  >
                                    Aplicar
                                  </button>
                                </div>
                              );
                            }

                            if (c.status === 'REVISADA') {
                              return (
                                <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                                  <div style={{ fontSize: 12 }}>
                                    <div>
                                      <span style={{ color: '#065f46', fontWeight: 600 }}>Revisada por:</span>{' '}
                                      <strong>{c.reviewerDisplayName || '—'}</strong>{' '}
                                      <span style={{ color: '#64748b' }}>
                                        ({c.reviewedAt ? formatAttendanceDate(c.reviewedAt, timeZone) : '—'})
                                      </span>
                                    </div>
                                    {c.reviewComment && (
                                      <div style={{ color: '#475569', fontStyle: 'italic', marginTop: 2 }}>
                                        "{c.reviewComment}"
                                      </div>
                                    )}
                                  </div>
                                  <div>
                                    <button
                                      type="button"
                                      className="attendance-btn-xs attendance-btn-xs--primary"
                                      onClick={() => setApplyCorrectionTarget(c)}
                                      disabled={!canApply}
                                      title={
                                        isOwnRequest
                                          ? 'No puedes aplicar una corrección sobre tu propia solicitud'
                                          : 'Aplicar formalmente la corrección'
                                      }
                                    >
                                      Aplicar corrección
                                    </button>
                                  </div>
                                </div>
                              );
                            }

                            if (c.status === 'APLICADA') {
                              return (
                                <div style={{ fontSize: 12 }}>
                                  <div>
                                    <span style={{ color: '#1e40af', fontWeight: 600 }}>Aplicada por:</span>{' '}
                                    <strong>{c.reviewerDisplayName || '—'}</strong>{' '}
                                    <span style={{ color: '#64748b' }}>
                                      ({c.reviewedAt ? formatAttendanceDate(c.reviewedAt, timeZone) : '—'})
                                    </span>
                                  </div>
                                  {c.reviewComment && (
                                    <div style={{ color: '#475569', fontStyle: 'italic', marginTop: 2 }}>
                                      "{c.reviewComment}"
                                    </div>
                                  )}
                                </div>
                              );
                            }

                            return (
                              <div style={{ fontSize: 12 }}>
                                <div>
                                  <span style={{ color: '#991b1b', fontWeight: 600 }}>Rechazada por:</span>{' '}
                                  <strong>{c.reviewerDisplayName || '—'}</strong>{' '}
                                  <span style={{ color: '#64748b' }}>
                                    ({c.reviewedAt ? formatAttendanceDate(c.reviewedAt, timeZone) : '—'})
                                  </span>
                                </div>
                                {c.reviewComment && (
                                  <div style={{ color: '#475569', fontStyle: 'italic', marginTop: 2 }}>
                                    "{c.reviewComment}"
                                  </div>
                                )}
                              </div>
                            );
                          })()}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
              </div>
            )}
          </section>
        </div>
      )}

      {/* ── VISTA 4: COMPARATIVA CON TURNOS PLANIFICADOS (ADMIN Y SUPERVISOR) ── */}
      {activeTab === 'COMPARISON' && isSupervisorOrAdmin && (
        <AttendanceComparisonView
          timeZone={timeZone}
          employees={employees}
        />
      )}

      {/* ── VISTA 5: REPORTE OPERATIVO DE HORAS (ADMIN Y SUPERVISOR) ── */}
      {activeTab === 'HOURS_REPORT' && isSupervisorOrAdmin && (
        <AttendanceHoursReportView
          timeZone={timeZone}
          employees={employees}
        />
      )}

      {/* ── Modal de Solicitud de Revisión (Colaborador) ── */}
      <RequestCorrectionModal
        isOpen={Boolean(requestCorrectionTarget)}
        onClose={() => setRequestCorrectionTarget(null)}
        record={requestCorrectionTarget}
        timeZone={timeZone}
        onCreated={(newReq) => {
          setMyCorrectionRequests((prev) => [newReq, ...prev]);
          setPersonalSubTab('CORRECTIONS');
          setFeedback({
            type: 'success',
            message: 'Solicitud de revisión enviada exitosamente. Se ha notificado a los supervisores de la organización.'
          });
        }}
      />

      {/* ── Modal de Resolución de Solicitud (Supervisor/Admin) ── */}
      <ReviewCorrectionModal
        isOpen={Boolean(reviewTarget)}
        onClose={() => setReviewTarget(null)}
        request={reviewTarget}
        mode={reviewMode}
        timeZone={timeZone}
        onCompleted={(updated) => {
          setOrgCorrectionRequests((prev) =>
            prev.map((item) => (item.id === updated.id ? updated : item))
          );
          setFeedback({
            type: 'success',
            message: `Solicitud marcada exitosamente como ${updated.status === 'REVISADA' ? 'revisada' : 'rechazada'}.`
          });
        }}
      />

      {/* ── Modal de Aplicación de Corrección (Supervisor/Admin) ── */}
      <ApplyCorrectionModal
        isOpen={Boolean(applyCorrectionTarget)}
        onClose={() => setApplyCorrectionTarget(null)}
        request={applyCorrectionTarget}
        recordLockVersion={
          applyCorrectionTarget
            ? orgRecords.find((r) => r.id === applyCorrectionTarget.attendanceRecordId)?.lockVersion ?? 0
            : 0
        }
        breakLockVersion={
          applyCorrectionTarget && applyCorrectionTarget.attendanceBreakId
            ? orgRecords
                .find((r) => r.id === applyCorrectionTarget.attendanceRecordId)
                ?.breaks?.find((b) => b.id === applyCorrectionTarget.attendanceBreakId)?.lockVersion ?? null
            : null
        }
        timeZone={timeZone}
        onCompleted={(res) => {
          setOrgCorrectionRequests((prev) =>
            prev.map((item) => (item.id === res.request.id ? res.request : item))
          );
          setOrgRecords((prev) =>
            prev.map((rec) => {
              if (rec.id === res.record.id) {
                return {
                  ...rec,
                  clockInAt: res.record.clockInAt,
                  clockOutAt: res.record.clockOutAt,
                  status: res.record.status,
                  originalClockInAt: res.record.originalClockInAt,
                  originalClockOutAt: res.record.originalClockOutAt,
                  isCorrected: res.record.isCorrected,
                  lockVersion: res.record.lockVersion
                };
              }
              return rec;
            })
          );
          setMyRecords((prev) =>
            prev.map((rec) => {
              if (rec.id === res.record.id) {
                return {
                  ...rec,
                  clockInAt: res.record.clockInAt,
                  clockOutAt: res.record.clockOutAt,
                  status: res.record.status,
                  originalClockInAt: res.record.originalClockInAt,
                  originalClockOutAt: res.record.originalClockOutAt,
                  isCorrected: res.record.isCorrected,
                  lockVersion: res.record.lockVersion
                };
              }
              return rec;
            })
          );
          setFeedback({
            type: 'success',
            message: 'Corrección de asistencia aplicada formalmente. Jornada actualizada y registrada en el historial inmutable de auditoría.'
          });
        }}
      />

      {/* ── Modal de Historial Inmutable de Auditoría ── */}
      <AttendanceHistoryModal
        isOpen={Boolean(historyTarget)}
        onClose={() => setHistoryTarget(null)}
        record={historyTarget}
        timeZone={timeZone}
      />

      {/* ── Modal para Iniciar Pausa Intrajornada ── */}
      <StartBreakModal
        isOpen={isBreakModalOpen}
        onClose={() => setIsBreakModalOpen(false)}
        onConfirm={handleBreakIn}
        isSubmitting={isPunching}
      />

      {/* ── Modal de Confirmación de Salida con Pausa Abierta ── */}
      <OpenBreakExitModal
        isOpen={isOpenBreakExitModalOpen}
        onClose={() => setIsOpenBreakExitModalOpen(false)}
        breakInfo={exitModalBreakInfo}
        onEndBreakOnly={handleBreakOut}
        onEndBreakAndClockOut={handleCompoundClockOut}
        isSubmitting={isPunching}
        timeZone={timeZone}
      />
    </div>
  );
}
