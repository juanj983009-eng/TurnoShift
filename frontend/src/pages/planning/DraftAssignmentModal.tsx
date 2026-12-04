import { DatePicker } from '../../components/common/DatePicker';
import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef, useCallback } from 'react';
import type { EmployeeResponse } from '../../types/employee';
import type { PositionResponse } from '../../types/position';
import type { DraftAssignmentItemResponse, PlannedBreakDto, OrganizationBreakTypeResponse } from '../../types/schedule';
import type { WeeklyAvailabilitySlot } from '../../types/availability';
import { availabilityApi } from '../../api/availabilityApi';
import { organizationApi } from '../../api/organizationApi';
import { evaluateAvailabilityNotice } from '../../utils/availabilityUtils';
import {
  isoToLocalDateTimeParts,
  convertShiftToUtcInterval,
  localDateTimeToUtcIso,
  addDays
} from '../../utils/dateUtils';
import { IconClose, IconCalendar } from '../../components/common/Icons';

interface LocalBreakItem {
  id?: string;
  breakType: string;
  startTime: string;
  endTime: string;
  isComputable: boolean;
  reducesCoverage: boolean;
}

interface DraftAssignmentModalProps {
  readonly isOpen: boolean;
  readonly isSubmitting: boolean;
  readonly assignmentToEdit: DraftAssignmentItemResponse | null;
  readonly defaultEmployeeId: string | null;
  readonly defaultDate: string | null;
  readonly weekStart: string;
  readonly timeZone: string;
  readonly employees: EmployeeResponse[];
  readonly positions: PositionResponse[];
  readonly onClose: () => void;
  readonly onSave: (data: {
    employeeId: string;
    positionId: string;
    startsAt: string;
    endsAt: string;
    plannedBreaks?: PlannedBreakDto[];
  }) => Promise<void>;
}

export function DraftAssignmentModal({
  isOpen,
  isSubmitting,
  assignmentToEdit,
  defaultEmployeeId,
  defaultDate,
  weekStart,
  timeZone,
  employees,
  positions,
  onClose,
  onSave
}: DraftAssignmentModalProps) {
  const [employeeId, setEmployeeId] = useState<string>('');
  const [positionId, setPositionId] = useState<string>('');
  const [date, setDate] = useState<string>(weekStart);
  const [startTime, setStartTime] = useState<string>('08:00');
  const [endTime, setEndTime] = useState<string>('16:00');
  const [validationError, setValidationError] = useState<string | null>(null);
  const availabilityRequestIdRef = useRef<number>(0);
  const [employeeSlots, setEmployeeSlots] = useState<WeeklyAvailabilitySlot[]>([]);
  const [isLoadingAvailability, setIsLoadingAvailability] = useState<boolean>(false);
  const [availabilityError, setAvailabilityError] = useState<boolean>(false);

  const [breakTypes, setBreakTypes] = useState<OrganizationBreakTypeResponse[]>([]);
  const [isLoadingBreakTypes, setIsLoadingBreakTypes] = useState<boolean>(false);
  const [breakTypesError, setBreakTypesError] = useState<string | null>(null);
  const [plannedBreaks, setPlannedBreaks] = useState<LocalBreakItem[]>([]);

  const loadBreakTypes = useCallback(() => {
    setIsLoadingBreakTypes(true);
    setBreakTypesError(null);
    organizationApi
      .listBreakTypes(true)
      .then((types) => {
        setBreakTypes(types);
        setIsLoadingBreakTypes(false);
      })
      .catch((err: any) => {
        setBreakTypes([]);
        setBreakTypesError(
          err?.detail || err?.title || err?.message || 'Error al cargar los tipos de pausa autorizados.'
        );
        setIsLoadingBreakTypes(false);
      });
  }, []);

  useEffect(() => {
    if (isOpen) {
      loadBreakTypes();
    }
  }, [isOpen, loadBreakTypes]);

  useEffect(() => {
    if (!isOpen || !employeeId) {
      setEmployeeSlots([]);
      setIsLoadingAvailability(false);
      setAvailabilityError(false);
      return;
    }

    const reqId = ++availabilityRequestIdRef.current;
    setIsLoadingAvailability(true);
    setAvailabilityError(false);
    setEmployeeSlots([]);

    availabilityApi.getEmployeeWeeklyAvailability(employeeId)
      .then((res) => {
        if (reqId !== availabilityRequestIdRef.current) return;
        setEmployeeSlots(res.slots || []);
        setIsLoadingAvailability(false);
      })
      .catch(() => {
        if (reqId !== availabilityRequestIdRef.current) return;
        setEmployeeSlots([]);
        setAvailabilityError(true);
        setIsLoadingAvailability(false);
      });
  }, [isOpen, employeeId]);

  useEffect(() => {
    if (!isOpen) return;

    if (assignmentToEdit) {
      setEmployeeId(assignmentToEdit.employeeId);
      setPositionId(assignmentToEdit.positionId);
      const startParts = isoToLocalDateTimeParts(assignmentToEdit.startsAt, timeZone);
      const endParts = isoToLocalDateTimeParts(assignmentToEdit.endsAt, timeZone);
      setDate(startParts.date);
      setStartTime(startParts.time);
      setEndTime(endParts.time);

      if (assignmentToEdit.plannedBreaks && assignmentToEdit.plannedBreaks.length > 0) {
        setPlannedBreaks(
          assignmentToEdit.plannedBreaks.map((b) => {
            const bStart = isoToLocalDateTimeParts(b.breakStart, timeZone);
            const bEnd = isoToLocalDateTimeParts(b.breakEnd, timeZone);
            return {
              id: b.id,
              breakType: b.breakType,
              startTime: bStart.time,
              endTime: bEnd.time,
              isComputable: b.isComputable ?? false,
              reducesCoverage: b.reducesCoverage ?? true
            };
          })
        );
      } else {
        setPlannedBreaks([]);
      }
    } else {
      const selectedEmployee = employees.find((employee) => employee.id === defaultEmployeeId) ?? employees[0];
      setEmployeeId(selectedEmployee?.id ?? '');
      setPositionId(selectedEmployee?.positionId ?? '');
      setDate(defaultDate || weekStart);
      setStartTime('08:00');
      setEndTime('16:00');
      setPlannedBreaks([]);
    }
    setValidationError(null);
  }, [isOpen, assignmentToEdit, defaultEmployeeId, defaultDate, weekStart, timeZone, employees, positions]);

  const handleAddBreak = () => {
    if (breakTypes.length === 0) return;
    const defaultType = breakTypes[0];
    setPlannedBreaks((prev) => [
      ...prev,
      {
        breakType: defaultType.code,
        startTime: startTime || '12:00',
        endTime: endTime || '12:30',
        isComputable: defaultType.isComputable,
        reducesCoverage: defaultType.reducesCoverageDefault
      }
    ]);
  };

  const handleUpdateBreak = (index: number, field: keyof LocalBreakItem, value: any) => {
    setPlannedBreaks((prev) => {
      const copy = [...prev];
      const item = { ...copy[index], [field]: value };
      if (field === 'breakType') {
        const found = breakTypes.find((bt) => bt.code === value);
        if (found) {
          item.isComputable = found.isComputable;
          item.reducesCoverage = found.reducesCoverageDefault;
        }
      }
      copy[index] = item;
      return copy;
    });
  };

  const handleRemoveBreak = (index: number) => {
    setPlannedBreaks((prev) => prev.filter((_, i) => i !== index));
  };

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setValidationError(null);

    if (!employeeId) {
      setValidationError('Debe seleccionar un colaborador.');
      return;
    }
    if (!positionId) {
      setValidationError('Debe seleccionar un puesto.');
      return;
    }
    const employee = employees.find((item) => item.id === employeeId);
    if (!employee || employee.positionId !== positionId || !positions.some((item) => item.id === positionId)) {
      setValidationError('El turno debe usar el puesto principal activo del colaborador. Revisa su puesto en Equipo.');
      return;
    }
    if (!date) {
      setValidationError('Debe seleccionar una fecha.');
      return;
    }
    if (!startTime || !endTime) {
      setValidationError('Las horas de inicio y fin son obligatorias.');
      return;
    }

    try {
      const { startsAt, endsAt, isOvernight } = convertShiftToUtcInterval(date, startTime, endTime, timeZone);
      const shiftStartMs = new Date(startsAt).getTime();
      const shiftEndMs = new Date(endsAt).getTime();

      const convertedBreaks: PlannedBreakDto[] = [];
      for (let i = 0; i < plannedBreaks.length; i++) {
        const b = plannedBreaks[i];
        if (!b.startTime || !b.endTime) {
          setValidationError(`La pausa #${i + 1} debe tener hora de inicio y fin.`);
          return;
        }

        let breakStartDate = date;
        if (isOvernight && b.startTime < startTime) {
          breakStartDate = addDays(date, 1);
        }
        let breakEndDate = breakStartDate;
        if (b.endTime <= b.startTime) {
          breakEndDate = addDays(breakStartDate, 1);
        }

        const bStartIso = localDateTimeToUtcIso(breakStartDate, b.startTime, timeZone);
        const bEndIso = localDateTimeToUtcIso(breakEndDate, b.endTime, timeZone);
        const bStartMs = new Date(bStartIso).getTime();
        const bEndMs = new Date(bEndIso).getTime();

        if (bEndMs <= bStartMs) {
          setValidationError(`La pausa #${i + 1} (${b.breakType}) tiene una hora de fin anterior o igual a la de inicio.`);
          return;
        }

        if (bStartMs < shiftStartMs || bEndMs > shiftEndMs) {
          setValidationError(
            `La pausa #${i + 1} (${b.startTime} - ${b.endTime}) debe estar totalmente contenida dentro del horario del turno (${startTime} - ${endTime}).`
          );
          return;
        }

        convertedBreaks.push({
          id: b.id,
          breakType: b.breakType,
          breakStart: bStartIso,
          breakEnd: bEndIso,
          isComputable: b.isComputable,
          reducesCoverage: b.reducesCoverage
        });
      }

      for (let i = 0; i < convertedBreaks.length; i++) {
        const b1 = convertedBreaks[i];
        const b1Start = new Date(b1.breakStart).getTime();
        const b1End = new Date(b1.breakEnd).getTime();
        for (let j = i + 1; j < convertedBreaks.length; j++) {
          const b2 = convertedBreaks[j];
          const b2Start = new Date(b2.breakStart).getTime();
          const b2End = new Date(b2.breakEnd).getTime();
          if (b1Start < b2End && b2Start < b1End) {
            setValidationError(
              `Las pausas #${i + 1} y #${j + 1} se solapan entre sí. Las pausas planificadas no pueden solaparse.`
            );
            return;
          }
        }
      }

      await onSave({
        employeeId,
        positionId,
        startsAt,
        endsAt,
        plannedBreaks: convertedBreaks
      });
    } catch (err: unknown) {
      if (err instanceof Error && !('status' in err)) {
        setValidationError(err.message);
      } else if (err && typeof err === 'object' && 'detail' in err) {
        setValidationError(String((err as { detail?: string }).detail));
      } else {
        setValidationError('Ocurrió un error al guardar la asignación.');
      }
    }
  };

  const availabilityNotice = evaluateAvailabilityNotice({
    employeeId,
    date,
    startTime,
    endTime,
    employeeSlots,
    timeZone,
    isLoading: isLoadingAvailability,
    hasError: availabilityError
  });

  const isEditing = assignmentToEdit !== null;

  return (
    <ModalBackdrop className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="assignment-modal-title">
      <div className="planning-modal planning-modal--assignment">
        <div className="planning-modal__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCalendar size={18} />
          </ModalHeaderIcon>
          <h2 id="assignment-modal-title" className="planning-modal__title">
            {isEditing ? 'Modificar Asignación de Turno' : 'Añadir Turno al Borrador'}
          </h2>
        </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="planning-modal__body">
            {validationError && (
              <div className="planning-alert planning-alert--error" role="alert">
                <div className="planning-alert__content">{validationError}</div>
              </div>
            )}

            <div className="planning-form-group">
              <label htmlFor="assign-employee" className="planning-form-label">
                Colaborador <span style={{ color: 'var(--danger)' }}>*</span>
              </label>
              <select
                id="assign-employee"
                className="planning-form-select"
                value={employeeId}
                onChange={(e) => {
                  const nextEmployee = employees.find((item) => item.id === e.target.value);
                  setEmployeeId(e.target.value);
                  setPositionId(nextEmployee?.positionId ?? '');
                  setValidationError(null);
                }}
                disabled={isSubmitting}
                required
              >
                <option value="">Selecciona un colaborador</option>
                {employees.map((emp) => (
                  <option key={emp.id} value={emp.id}>
                    {emp.displayName} ({emp.code})
                  </option>
                ))}
              </select>
            </div>

            <div className="planning-form-group">
              <label htmlFor="assign-position" className="planning-form-label">
                Puesto <span style={{ color: 'var(--danger)' }}>*</span>
              </label>
              <select
                id="assign-position"
                className="planning-form-select"
                value={positionId}
                onChange={(e) => setPositionId(e.target.value)}
                disabled={isSubmitting}
                required
              >
                <option value="">Selecciona un puesto</option>
                {positions.filter((pos) => pos.id === employees.find((employee) => employee.id === employeeId)?.positionId || pos.id === positionId).map((pos) => (
                  <option key={pos.id} value={pos.id}>
                    {pos.name} ({pos.code})
                  </option>
                ))}
              </select>
              <small>El turno debe corresponder al puesto principal del colaborador. Para cambiarlo, ve a Equipo.</small>
            </div>

            <div className="planning-form-group">
              <label htmlFor="assign-date" className="planning-form-label">
                Fecha del turno ({timeZone}) <span style={{ color: 'var(--danger)' }}>*</span>
              </label>
              <DatePicker timeZone={timeZone}
                id="assign-date"
                className="planning-form-input"
                value={date}
                onSelectDate={(value) => setDate(value)}
                disabled={isSubmitting}
                required
              />
            </div>

            <div className="planning-form-row">
              <div className="planning-form-group">
                <label htmlFor="assign-start-time" className="planning-form-label">
                  Hora de inicio <span style={{ color: 'var(--danger)' }}>*</span>
                </label>
                <input
                  id="assign-start-time"
                  type="time"
                  className="planning-form-input"
                  value={startTime}
                  onChange={(e) => setStartTime(e.target.value)}
                  disabled={isSubmitting}
                  required
                />
              </div>

              <div className="planning-form-group">
                <label htmlFor="assign-end-time" className="planning-form-label">
                  Hora de fin <span style={{ color: 'var(--danger)' }}>*</span>
                </label>
                <input
                  id="assign-end-time"
                  type="time"
                  className="planning-form-input"
                  value={endTime}
                  onChange={(e) => setEndTime(e.target.value)}
                  disabled={isSubmitting}
                  required
                />
              </div>
            </div>

            {endTime < startTime && startTime && endTime && endTime !== '00:00' && (
              <div className="planning-alert planning-alert--info" style={{ fontSize: '12px' }}>
                Turno nocturno detectado: la hora de fin pertenece al día siguiente (+1 día).
              </div>
            )}

            {endTime === '00:00' && startTime && startTime !== '00:00' && (
              <div className="planning-alert planning-alert--info" style={{ fontSize: '12px' }}>
                Turno finaliza a medianoche (00:00): completa la jornada del día seleccionado.
              </div>
            )}

            {/* Editor de Pausas Planificadas (Bloque 3 - Entrega 3.1) */}
            <div
              className="planning-breaks-section"
              style={{
                marginTop: 'var(--space-4)',
                borderTop: '1px solid var(--border-color, #e5e7eb)',
                paddingTop: 'var(--space-3)'
              }}
            >
              <div
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  marginBottom: 'var(--space-2)'
                }}
              >
                <label className="planning-form-label" style={{ marginBottom: 0, fontWeight: 600 }}>
                  Pausas planificadas ({plannedBreaks.length})
                </label>
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary"
                  style={{ fontSize: '12px', padding: '4px 8px' }}
                  onClick={handleAddBreak}
                  disabled={isSubmitting || isLoadingBreakTypes || !!breakTypesError || breakTypes.length === 0}
                  title={
                    isLoadingBreakTypes
                      ? 'Cargando tipos de pausa...'
                      : breakTypesError
                      ? 'Error al cargar catálogo de pausas'
                      : breakTypes.length === 0
                      ? 'No hay tipos de pausa activos'
                      : 'Añadir pausa'
                  }
                >
                  + Añadir pausa
                </button>
              </div>

              {isLoadingBreakTypes && (
                <div
                  style={{
                    fontSize: '12px',
                    color: 'var(--text-secondary, #6b7280)',
                    fontStyle: 'italic',
                    padding: '4px 0 8px 0'
                  }}
                >
                  Cargando catálogo de tipos de pausa...
                </div>
              )}

              {!isLoadingBreakTypes && breakTypesError && (
                <div
                  style={{
                    padding: '8px 10px',
                    borderRadius: '6px',
                    backgroundColor: '#fef2f2',
                    border: '1px solid #fecaca',
                    fontSize: '12px',
                    color: '#991b1b',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: '8px',
                    marginBottom: '8px'
                  }}
                >
                  <span>{breakTypesError}</span>
                  <button
                    type="button"
                    onClick={loadBreakTypes}
                    style={{
                      border: 'none',
                      background: '#fee2e2',
                      color: '#991b1b',
                      fontWeight: 600,
                      borderRadius: '4px',
                      padding: '3px 8px',
                      cursor: 'pointer',
                      fontSize: '11px'
                    }}
                  >
                    Reintentar
                  </button>
                </div>
              )}

              {!isLoadingBreakTypes && !breakTypesError && breakTypes.length === 0 && (
                <div
                  style={{
                    fontSize: '12px',
                    color: 'var(--text-secondary, #6b7280)',
                    fontStyle: 'italic',
                    padding: '4px 0 8px 0'
                  }}
                >
                  No hay tipos de pausa activos en la organización. Para añadir pausas nuevas, un administrador debe activar o crear tipos en Configuración.
                </div>
              )}

              {plannedBreaks.length === 0 ? (
                (!isLoadingBreakTypes && !breakTypesError && breakTypes.length > 0) && (
                  <div
                    style={{
                      fontSize: '12px',
                      color: 'var(--text-secondary, #6b7280)',
                      fontStyle: 'italic',
                      padding: '6px 0'
                    }}
                  >
                    Sin pausas intrajornada planificadas en este turno.
                  </div>
                )
              ) : (
                <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                  {plannedBreaks.map((b, idx) => (
                    <div
                      key={idx}
                      style={{
                        background: 'var(--bg-subtle, #f9fafb)',
                        border: '1px solid var(--border-color, #e5e7eb)',
                        borderRadius: '6px',
                        padding: '8px 10px',
                        fontSize: '13px'
                      }}
                    >
                      <div
                        style={{
                          display: 'flex',
                          gap: '8px',
                          alignItems: 'center',
                          marginBottom: '6px'
                        }}
                      >
                        <div style={{ flex: 1 }}>
                          <select
                            className="planning-form-select"
                            style={{ fontSize: '12px', padding: '4px 6px' }}
                            value={b.breakType}
                            onChange={(e) => handleUpdateBreak(idx, 'breakType', e.target.value)}
                            disabled={isSubmitting || breakTypes.length === 0}
                          >
                            {!breakTypes.some((bt) => bt.code === b.breakType) && (
                              <option value={b.breakType}>
                                {b.breakType} (Conservada)
                              </option>
                            )}
                            {breakTypes.map((bt) => (
                              <option key={bt.id} value={bt.code}>
                                {bt.name} ({bt.isComputable ? 'Computable' : 'No computable'})
                              </option>
                            ))}
                          </select>
                        </div>
                        <span
                          style={{
                            fontSize: '11px',
                            padding: '2px 6px',
                            borderRadius: '4px',
                            background: b.isComputable ? '#dcfce7' : '#f3f4f6',
                            color: b.isComputable ? '#166534' : '#4b5563',
                            fontWeight: 500
                          }}
                        >
                          {b.isComputable ? 'Computable' : 'No computable'}
                        </span>
                        <button
                          type="button"
                          className="planning-break-remove"
                          onClick={() => handleRemoveBreak(idx)}
                          disabled={isSubmitting}
                          title="Eliminar pausa"
                          aria-label={`Eliminar pausa ${idx + 1}`}
                        >
                          <IconClose size={14} />
                          <span>Quitar</span>
                        </button>
                      </div>

                      <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '4px' }}>
                          <span style={{ fontSize: '11px', color: 'var(--text-secondary, #6b7280)' }}>
                            Inicio:
                          </span>
                          <input
                            type="time"
                            step={300}
                            className="planning-form-input"
                            style={{ fontSize: '12px', padding: '3px 6px', width: '90px' }}
                            value={b.startTime}
                            onChange={(e) => handleUpdateBreak(idx, 'startTime', e.target.value)}
                            disabled={isSubmitting}
                            required
                          />
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '4px' }}>
                          <span style={{ fontSize: '11px', color: 'var(--text-secondary, #6b7280)' }}>
                            Fin:
                          </span>
                          <input
                            type="time"
                            step={300}
                            className="planning-form-input"
                            style={{ fontSize: '12px', padding: '3px 6px', width: '90px' }}
                            value={b.endTime}
                            onChange={(e) => handleUpdateBreak(idx, 'endTime', e.target.value)}
                            disabled={isSubmitting}
                            required
                          />
                        </div>
                        <label
                          style={{
                            display: 'inline-flex',
                            alignItems: 'center',
                            gap: '4px',
                            fontSize: '11px',
                            marginLeft: 'auto',
                            cursor: 'pointer'
                          }}
                        >
                          <input
                            type="checkbox"
                            checked={b.reducesCoverage}
                            onChange={(e) => handleUpdateBreak(idx, 'reducesCoverage', e.target.checked)}
                            disabled={isSubmitting}
                          />
                          Reduce cobertura
                        </label>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {availabilityNotice && (
              <div
                className={`planning-alert ${
                  availabilityNotice.status === 'MATCH'
                    ? 'planning-alert--success'
                    : availabilityNotice.status === 'OUTSIDE' || availabilityNotice.status === 'ERROR'
                    ? 'planning-alert--warning'
                    : 'planning-alert--info'
                }`}
                style={{ fontSize: '12px', marginTop: 'var(--space-2)' }}
              >
                <div className="planning-alert__content">
                  {availabilityNotice.message}
                </div>
              </div>
            )}
          </div>

          <div className="planning-modal__footer">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="planning-btn planning-btn--primary"
              disabled={isSubmitting}
            >
              {isSubmitting ? 'Guardando...' : (isEditing ? 'Guardar cambios' : 'Añadir turno')}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
