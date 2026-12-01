/**
 * TurnoShift — Break Types Management Section (Bloque 3 - Entrega 3.1)
 * Administración del catálogo organizacional de tipos de pausa intrajornada.
 * Exclusivo para ADMINISTRADOR con soporte de concurrencia optimista (lock_version).
 */

import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef, type FormEvent, type KeyboardEvent as ReactKeyboardEvent } from 'react';
import { organizationApi } from '../../api/organizationApi';
import type {
  OrganizationBreakTypeResponse,
  CreateOrganizationBreakTypeRequest,
  UpdateOrganizationBreakTypeRequest
} from '../../types/schedule';
import { ApiProblemError } from '../../types/api';
import {
  IconClock,
  IconAlertTriangle,
  IconCheck,
  IconPlus,
  IconEdit,
  IconRefresh,
  IconClose,
  IconChevronDown
} from '../../components/common/Icons';
import './BreakTypesManagementSection.css';

interface BreakTypesManagementSectionProps {
  isAdmin: boolean;
}

export default function BreakTypesManagementSection({ isAdmin }: BreakTypesManagementSectionProps) {
  const [breakTypes, setBreakTypes] = useState<OrganizationBreakTypeResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Modal Crear
  const [isCreateOpen, setIsCreateOpen] = useState<boolean>(false);
  const [newCode, setNewCode] = useState<string>('');
  const [newName, setNewName] = useState<string>('');
  const [newIsComputable, setNewIsComputable] = useState<boolean>(false);
  const [newReducesCoverage, setNewReducesCoverage] = useState<boolean>(true);
  const [createCodeError, setCreateCodeError] = useState<string | null>(null);
  const [createNameError, setCreateNameError] = useState<string | null>(null);
  const [createError, setCreateError] = useState<string | null>(null);
  const [isCreating, setIsCreating] = useState<boolean>(false);
  const newBreakTriggerRef = useRef<HTMLButtonElement | null>(null);

  // Modal Editar
  const [editingItem, setEditingItem] = useState<OrganizationBreakTypeResponse | null>(null);
  const [editName, setEditName] = useState<string>('');
  const [editIsComputable, setEditIsComputable] = useState<boolean>(false);
  const [editReducesCoverage, setEditReducesCoverage] = useState<boolean>(true);
  const [editNameError, setEditNameError] = useState<string | null>(null);
  const [editError, setEditError] = useState<string | null>(null);
  const [isEditing, setIsEditing] = useState<boolean>(false);

  // Acción de cambio de estado y menú de acciones
  const [togglingId, setTogglingId] = useState<string | null>(null);
  const [openMenuId, setOpenMenuId] = useState<string | null>(null);
  const menuContainerRef = useRef<HTMLDivElement | null>(null);
  const menuTriggerRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const editTriggerRefs = useRef<Record<string, HTMLButtonElement | null>>({});

  useEffect(() => {
    if (!openMenuId) return;

    const handleOutsideClick = (e: MouseEvent) => {
      const target = e.target as Node | null;
      if (menuContainerRef.current && target && !menuContainerRef.current.contains(target)) {
        setOpenMenuId(null);
      }
    };

    const handleEscape = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        const trigger = menuTriggerRefs.current[openMenuId];
        setOpenMenuId(null);
        requestAnimationFrame(() => trigger?.focus());
      }
    };

    document.addEventListener('mousedown', handleOutsideClick);
    document.addEventListener('keydown', handleEscape);
    return () => {
      document.removeEventListener('mousedown', handleOutsideClick);
      document.removeEventListener('keydown', handleEscape);
    };
  }, [openMenuId]);

  const handleMenuKeyDown = (e: ReactKeyboardEvent<HTMLDivElement>, itemId: string) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp' || e.key === 'Home' || e.key === 'End') {
      const items = Array.from(e.currentTarget.querySelectorAll<HTMLButtonElement>('[role="menuitem"]'));
      if (items.length === 0) return;
      e.preventDefault();
      const idx = items.indexOf(document.activeElement as HTMLButtonElement);
      const nextIdx = e.key === 'ArrowDown'
        ? (idx + 1) % items.length
        : e.key === 'ArrowUp'
          ? (idx - 1 + items.length) % items.length
          : e.key === 'Home' ? 0 : items.length - 1;
      items[nextIdx]?.focus();
    } else if (e.key === 'Tab') {
      setOpenMenuId(null);
    } else if (e.key === 'Escape') {
      e.stopPropagation();
      setOpenMenuId(null);
      requestAnimationFrame(() => menuTriggerRefs.current[itemId]?.focus());
    }
  };

  const loadBreakTypes = async () => {
    if (!isAdmin) return;
    setIsLoading(true);
    setGeneralError(null);
    try {
      // Sin filtro de active para mostrar activos e inactivos al administrador
      const data = await organizationApi.listBreakTypes();
      setBreakTypes(data);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title || 'Error al cargar los tipos de pausa.');
      } else {
        setGeneralError('No fue posible cargar el catálogo de tipos de pausa.');
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadBreakTypes();
  }, [isAdmin]);

  // ── Crear Tipo de Pausa ──────────────────────────────────────────────────
  const handleOpenCreate = () => {
    setNewCode('');
    setNewName('');
    setNewIsComputable(false);
    setNewReducesCoverage(true);
    setCreateCodeError(null);
    setCreateNameError(null);
    setCreateError(null);
    setIsCreateOpen(true);
  };

  const closeCreateModal = () => {
    if (isCreating) return;
    setIsCreateOpen(false);
    setCreateCodeError(null);
    setCreateNameError(null);
    setCreateError(null);
    requestAnimationFrame(() => newBreakTriggerRef.current?.focus());
  };

  const handleCreateSubmit = async (e: FormEvent) => {
    e.preventDefault();
    const cleanCode = newCode.trim().toUpperCase();
    const cleanName = newName.trim();

    let hasFieldError = false;
    if (!/^[A-Z0-9-_]{2,32}$/.test(cleanCode)) {
      setCreateCodeError('Usa de 2 a 32 caracteres: mayúsculas, números, guiones o guiones bajos.');
      hasFieldError = true;
    } else {
      setCreateCodeError(null);
    }

    if (cleanName.length < 2 || cleanName.length > 100) {
      setCreateNameError('El nombre debe tener entre 2 y 100 caracteres.');
      hasFieldError = true;
    } else {
      setCreateNameError(null);
    }

    if (hasFieldError) {
      return;
    }

    setIsCreating(true);
    setCreateError(null);
    try {
      const payload: CreateOrganizationBreakTypeRequest = {
        code: cleanCode,
        name: cleanName,
        isComputable: newIsComputable,
        reducesCoverageDefault: newReducesCoverage
      };
      await organizationApi.createBreakType(payload);
      setIsCreateOpen(false);
      setSuccessMessage(`Tipo de pausa "${cleanCode}" creado correctamente.`);
      setTimeout(() => setSuccessMessage(null), 4000);
      await loadBreakTypes();
      requestAnimationFrame(() => newBreakTriggerRef.current?.focus());
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setCreateError(err.detail || err.title || 'Error al crear el tipo de pausa.');
      } else {
        setCreateError('Error de red al crear el tipo de pausa.');
      }
    } finally {
      setIsCreating(false);
    }
  };

  // ── Editar Tipo de Pausa ──────────────────────────────────────────────────
  const handleOpenEdit = (item: OrganizationBreakTypeResponse) => {
    setEditingItem(item);
    setEditName(item.name);
    setEditIsComputable(item.isComputable);
    setEditReducesCoverage(item.reducesCoverageDefault);
    setEditNameError(null);
    setEditError(null);
  };

  const closeEditModal = () => {
    if (isEditing || !editingItem) return;
    const itemId = editingItem.id;
    setEditingItem(null);
    setEditNameError(null);
    setEditError(null);
    requestAnimationFrame(() => editTriggerRefs.current[itemId]?.focus());
  };

  useEffect(() => {
    if (!editingItem) return;

    const handleModalEscape = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isEditing) {
        e.preventDefault();
        const itemId = editingItem.id;
        setEditingItem(null);
        setEditNameError(null);
        setEditError(null);
        requestAnimationFrame(() => editTriggerRefs.current[itemId]?.focus());
      }
    };

    document.addEventListener('keydown', handleModalEscape);
    return () => document.removeEventListener('keydown', handleModalEscape);
  }, [editingItem, isEditing]);

  const handleEditSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!editingItem) return;

    const cleanName = editName.trim();
    if (cleanName.length < 2 || cleanName.length > 100) {
      setEditNameError('El nombre debe tener entre 2 y 100 caracteres.');
      return;
    }

    setIsEditing(true);
    setEditNameError(null);
    setEditError(null);
    try {
      const payload: UpdateOrganizationBreakTypeRequest = {
        name: cleanName,
        isComputable: editIsComputable,
        reducesCoverageDefault: editReducesCoverage,
        expectedLockVersion: editingItem.lockVersion
      };
      await organizationApi.updateBreakType(editingItem.id, payload);
      const updatedId = editingItem.id;
      setEditingItem(null);
      setSuccessMessage(`Tipo de pausa "${editingItem.code}" actualizado correctamente.`);
      setTimeout(() => setSuccessMessage(null), 4000);
      await loadBreakTypes();
      requestAnimationFrame(() => editTriggerRefs.current[updatedId]?.focus());
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409) {
          setEditError('Conflicto de concurrencia: el tipo de pausa fue modificado por otro usuario.');
          await loadBreakTypes();
        } else {
          setEditError(err.detail || err.title || 'Error al actualizar el tipo de pausa.');
        }
      } else {
        setEditError('Error de red al actualizar el tipo de pausa.');
      }
    } finally {
      setIsEditing(false);
    }
  };

  // ── Activar / Desactivar ──────────────────────────────────────────────────
  const handleToggleStatus = async (item: OrganizationBreakTypeResponse) => {
    const nextStatus = !item.isActive;
    const actionText = nextStatus ? 'activar' : 'desactivar';
    if (!window.confirm(`¿Estás seguro de que deseas ${actionText} el tipo de pausa "${item.name}"?`)) {
      return;
    }

    setTogglingId(item.id);
    setGeneralError(null);
    try {
      await organizationApi.changeBreakTypeStatus(item.id, {
        isActive: nextStatus,
        expectedLockVersion: item.lockVersion
      });
      setSuccessMessage(`Tipo de pausa "${item.code}" ${nextStatus ? 'activado' : 'desactivado'} con éxito.`);
      setTimeout(() => setSuccessMessage(null), 4000);
      await loadBreakTypes();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409) {
          setGeneralError('Conflicto de concurrencia al cambiar estado. Se han recargado los datos más recientes.');
          await loadBreakTypes();
        } else {
          setGeneralError(err.detail || err.title || 'Error al cambiar estado del tipo de pausa.');
        }
      } else {
        setGeneralError('Error al comunicarse con el servidor.');
      }
    } finally {
      setTogglingId(null);
    }
  };

  if (!isAdmin) {
    return null;
  }

  return (
    <section className="break-types-section" aria-labelledby="break-types-section-title">
      <div className="break-types-section__header">
        <div className="break-types-section__title-group">
          <div className="break-types-section__icon-box" aria-hidden="true">
            <IconClock size={22} />
          </div>
          <div>
            <h2 id="break-types-section-title" className="break-types-section__title">
              Tipos de pausa
            </h2>
            <p className="break-types-section__subtitle">
              Cómputo de horas y efecto en la cobertura.
            </p>
          </div>
        </div>

        <div style={{ display: 'flex', gap: 'var(--space-2)' }}>
          <button
            ref={newBreakTriggerRef}
            type="button"
            className="config-btn-save"
            style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}
            onClick={handleOpenCreate}
            disabled={isLoading}
          >
            <IconPlus size={16} />
            <span>Nueva pausa</span>
          </button>
        </div>
      </div>

      {generalError && (
        <div className="break-types-banner break-types-banner--error" role="alert">
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconAlertTriangle size={18} />
            <span>{generalError}</span>
          </div>
          <button
            type="button"
            className="break-types-btn-action"
            onClick={loadBreakTypes}
            title="Reintentar carga"
          >
            <IconRefresh size={14} />
            <span>Reintentar</span>
          </button>
        </div>
      )}

      {successMessage && (
        <div className="break-types-banner break-types-banner--success" role="status">
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconCheck size={18} />
            <span>{successMessage}</span>
          </div>
        </div>
      )}

      {isLoading ? (
        <div style={{ padding: 'var(--space-6)', textAlign: 'center', color: 'var(--muted)' }}>
          <span className="config-btn-spinner" aria-hidden="true" style={{ width: 16, height: 16 }} />
          <span style={{ marginLeft: '8px' }}>Cargando catálogo de pausas...</span>
        </div>
      ) : breakTypes.length === 0 ? (
        <div style={{ padding: 'var(--space-6)', textAlign: 'center', color: 'var(--muted)', fontStyle: 'italic' }}>
          No existen tipos de pausa configurados en la organización.
        </div>
      ) : (
        <div className="break-types-table-wrapper">
          <table className="break-types-table">
            <thead>
              <tr>
                <th scope="col">Tipo de pausa</th>
                <th scope="col" className="break-types-col-rule">Tiempo de trabajo</th>
                <th scope="col" className="break-types-col-rule">Cobertura</th>
                <th scope="col">Estado</th>
                <th scope="col" style={{ textAlign: 'right' }}>Acciones</th>
              </tr>
            </thead>
            <tbody>
              {breakTypes.map((item) => {
                const isMenuOpen = openMenuId === item.id;
                return (
                <tr key={item.id}>
                  <th scope="row" className="settings-catalog__identity break-types-identity">
                    <strong className="break-types-identity__name">{item.name}</strong>
                    <span className="break-types-identity__code">{item.code}</span>
                    <div className="break-types-mobile-rules">
                      <span className="break-types-rule">
                        {item.isComputable ? 'Computable' : 'No computable'}
                      </span>
                      <span
                        className={`break-types-rule ${
                          item.reducesCoverageDefault ? 'break-types-rule--amber' : ''
                        }`}
                      >
                        {item.reducesCoverageDefault ? 'Reduce cobertura' : 'Conserva cobertura'}
                      </span>
                    </div>
                  </th>
                  <td className="break-types-col-rule">
                    <span className="break-types-rule">
                      {item.isComputable ? 'Computable' : 'No computable'}
                    </span>
                  </td>
                  <td className="break-types-col-rule">
                    <span
                      className={`break-types-rule ${
                        item.reducesCoverageDefault ? 'break-types-rule--amber' : ''
                      }`}
                    >
                      {item.reducesCoverageDefault ? 'Reduce cobertura' : 'Conserva cobertura'}
                    </span>
                  </td>
                  <td>
                    <span
                      className={`break-types-badge ${
                        item.isActive
                          ? 'break-types-badge--active'
                          : 'break-types-badge--inactive'
                      }`}
                    >
                      {item.isActive ? 'Activo' : 'Inactivo'}
                    </span>
                  </td>
                  <td style={{ textAlign: 'right' }}>
                    <div className="break-types-actions" style={{ justifyContent: 'flex-end' }}>
                      <button
                        ref={(el) => {
                          editTriggerRefs.current[item.id] = el;
                        }}
                        type="button"
                        className="break-types-btn-action"
                        onClick={() => handleOpenEdit(item)}
                        aria-label={`Editar ${item.name}`}
                        disabled={togglingId === item.id}
                      >
                        <IconEdit size={14} />
                        <span>Editar</span>
                      </button>
                      <div
                        className="break-types-menu-anchor"
                        ref={isMenuOpen ? menuContainerRef : undefined}
                      >
                        <button
                          ref={(el) => {
                            menuTriggerRefs.current[item.id] = el;
                          }}
                          type="button"
                          className="break-types-btn-action break-types-btn-more"
                          aria-haspopup="menu"
                          aria-expanded={isMenuOpen}
                          aria-label={`Más acciones para ${item.name}`}
                          disabled={togglingId === item.id}
                          onClick={() => setOpenMenuId(isMenuOpen ? null : item.id)}
                        >
                          {togglingId === item.id ? (
                            <span className="config-btn-spinner" aria-hidden="true" style={{ width: 12, height: 12 }} />
                          ) : (
                            <>
                              <span>Más acciones</span>
                              <IconChevronDown size={13} />
                            </>
                          )}
                        </button>
                        {isMenuOpen && (
                          <div
                            className="break-types-menu"
                            role="menu"
                            aria-label={`Acciones de ${item.name}`}
                            onKeyDown={(e) => handleMenuKeyDown(e, item.id)}
                          >
                            <button
                              type="button"
                              role="menuitem"
                              className="break-types-menu__item"
                              autoFocus
                              onClick={() => {
                                setOpenMenuId(null);
                                void handleToggleStatus(item);
                              }}
                            >
                              {item.isActive ? 'Desactivar' : 'Reactivar'}
                            </button>
                          </div>
                        )}
                      </div>
                    </div>
                  </td>
                </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {/* Modal: Crear Tipo de Pausa */}
      {isCreateOpen && (() => {
        const cleanCreateCode = newCode.trim().toUpperCase();
        const cleanCreateName = newName.trim();
        const isCreateValid =
          /^[A-Z0-9-_]{2,32}$/.test(cleanCreateCode) &&
          cleanCreateName.length >= 2 &&
          cleanCreateName.length <= 100;

        return (
          <ModalBackdrop
            tone="violet"
            className="break-types-modal-backdrop"
            onClose={closeCreateModal}
            onClick={(e) => {
              if (e.target === e.currentTarget) closeCreateModal();
            }}
          >
            <div
              className="break-types-modal"
              role="dialog"
              aria-modal="true"
              aria-labelledby="create-break-type-title"
            >
              <div className="break-types-modal__header break-types-modal__header--create">
                <div className="break-types-modal__heading">
                  <span className="break-types-modal__icon" aria-hidden="true">
                    <IconClock size={18} />
                  </span>
                  <h3 id="create-break-type-title">Nuevo tipo de pausa</h3>
                </div>
                <button
                  type="button"
                  className="break-types-btn-action break-types-modal__close"
                  onClick={closeCreateModal}
                  disabled={isCreating}
                  aria-label="Cerrar modal"
                >
                  <IconClose size={16} />
                </button>
              </div>
              <form onSubmit={handleCreateSubmit}>
                <div className="break-types-modal__body break-types-modal__body--compact">
                  {createError && (
                    <div className="break-types-banner break-types-banner--error" role="alert">
                      <span>{createError}</span>
                    </div>
                  )}

                  <div className="break-types-modal__field">
                    <label htmlFor="break-type-code" className="config-field__label">
                      Código
                    </label>
                    <input
                      id="break-type-code"
                      type="text"
                      className="config-field__input"
                      value={newCode}
                      onChange={(e) => {
                        setNewCode(e.target.value.toUpperCase());
                        if (createCodeError) setCreateCodeError(null);
                      }}
                      placeholder="ALMUERZO"
                      maxLength={32}
                      required
                      autoFocus
                      disabled={isCreating}
                      aria-invalid={createCodeError ? 'true' : 'false'}
                      aria-describedby={createCodeError ? 'break-type-code-error' : 'break-type-code-help'}
                    />
                    <p id="break-type-code-help" className="config-field__helper" style={{ margin: 0 }}>
                      2–32 caracteres. Usa mayúsculas, números, guiones o guiones bajos. El código queda fijo al crearlo.
                    </p>
                    {createCodeError && (
                      <p id="break-type-code-error" className="config-field__error" role="alert">
                        {createCodeError}
                      </p>
                    )}
                  </div>

                  <div className="break-types-modal__field">
                    <label htmlFor="break-type-name" className="config-field__label">
                      Nombre de la pausa
                    </label>
                    <input
                      id="break-type-name"
                      type="text"
                      className="config-field__input"
                      value={newName}
                      onChange={(e) => {
                        setNewName(e.target.value);
                        if (createNameError) setCreateNameError(null);
                      }}
                      placeholder="Ej. Almuerzo"
                      maxLength={100}
                      required
                      disabled={isCreating}
                      aria-invalid={createNameError ? 'true' : 'false'}
                      aria-describedby={createNameError ? 'break-type-name-error' : undefined}
                    />
                    {createNameError && (
                      <p id="break-type-name-error" className="config-field__error" role="alert">
                        {createNameError}
                      </p>
                    )}
                  </div>

                  <fieldset className="break-types-rules-group">
                    <legend className="config-field__label">Reglas de la pausa</legend>
                    <div className="break-types-options">
                      <label className="break-types-option">
                        <input
                          type="checkbox"
                          checked={newIsComputable}
                          onChange={(e) => setNewIsComputable(e.target.checked)}
                          disabled={isCreating}
                        />
                        <span>
                          <strong>Cuenta como tiempo trabajado</strong>
                        </span>
                      </label>

                      <label className="break-types-option">
                        <input
                          type="checkbox"
                          checked={newReducesCoverage}
                          onChange={(e) => setNewReducesCoverage(e.target.checked)}
                          disabled={isCreating}
                        />
                        <span>
                          <strong>Reduce la cobertura</strong>
                          <small>Durante la pausa, la persona deja de cubrir el puesto</small>
                        </span>
                      </label>
                    </div>
                  </fieldset>
                </div>

                <div className="break-types-modal__footer break-types-modal__footer--edit">
                  <button
                    type="button"
                    className="config-btn-cancel break-types-modal__btn"
                    onClick={closeCreateModal}
                    disabled={isCreating}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="config-btn-save break-types-modal__btn"
                    disabled={isCreating || !isCreateValid}
                  >
                    {isCreating ? (
                      <>
                        <span className="config-btn-spinner" aria-hidden="true" />
                        <span>Creando...</span>
                      </>
                    ) : (
                      <span>Crear tipo de pausa</span>
                    )}
                  </button>
                </div>
              </form>
            </div>
          </ModalBackdrop>
        );
      })()}

      {/* Modal: Editar Tipo de Pausa */}
      {editingItem && (() => {
        const trimmedEditName = editName.trim();
        const isEditDirty =
          trimmedEditName !== editingItem.name ||
          editIsComputable !== editingItem.isComputable ||
          editReducesCoverage !== editingItem.reducesCoverageDefault;
        const isEditValid = trimmedEditName.length >= 2 && trimmedEditName.length <= 100;

        return (
          <ModalBackdrop
            className="break-types-modal-backdrop"
            onClick={(e) => {
              if (e.target === e.currentTarget) closeEditModal();
            }}
          >
            <div
              className="break-types-modal"
              role="dialog"
              aria-modal="true"
              aria-labelledby="edit-break-type-title"
            >
              <div className="break-types-modal__header break-types-modal__header--edit">
                <div className="modal-header__heading">
                  <ModalHeaderIcon>
                    <IconClock size={18} />
                  </ModalHeaderIcon>
                  <div className="break-types-modal__title-block">
                    <h3 id="edit-break-type-title">Editar tipo de pausa</h3>
                    <div className="break-types-modal__readonly-meta">
                      <span className="break-types-badge break-types-badge--code">{editingItem.code}</span>
                      <span className="break-types-modal__readonly-tag">Solo lectura</span>
                    </div>
                  </div>
                </div>
                <button
                  type="button"
                  className="break-types-btn-action break-types-modal__close"
                  onClick={closeEditModal}
                  disabled={isEditing}
                  aria-label="Cerrar modal"
                >
                  <IconClose size={16} />
                </button>
              </div>
              <form onSubmit={handleEditSubmit}>
                <div className="break-types-modal__body">
                  {editError && (
                    <div className="break-types-banner break-types-banner--error" role="alert">
                      <span>{editError}</span>
                    </div>
                  )}

                  <div className="break-types-modal__field">
                    <label htmlFor="edit-break-type-name" className="config-field__label">
                      Nombre de la pausa
                    </label>
                    <input
                      id="edit-break-type-name"
                      type="text"
                      className="config-field__input"
                      value={editName}
                      onChange={(e) => {
                        setEditName(e.target.value);
                        if (editNameError) setEditNameError(null);
                      }}
                      maxLength={100}
                      required
                      autoFocus
                      disabled={isEditing}
                      aria-invalid={editNameError ? 'true' : 'false'}
                      aria-describedby={editNameError ? 'edit-break-type-name-error' : undefined}
                    />
                    {editNameError && (
                      <p id="edit-break-type-name-error" className="config-field__error" role="alert">
                        {editNameError}
                      </p>
                    )}
                  </div>

                  <fieldset className="break-types-rules-group">
                    <legend className="config-field__label">Reglas de la pausa</legend>
                    <div className="break-types-options">
                      <label className="break-types-option">
                        <input
                          type="checkbox"
                          checked={editIsComputable}
                          onChange={(e) => setEditIsComputable(e.target.checked)}
                          disabled={isEditing}
                        />
                        <span>
                          <strong>Cuenta como tiempo trabajado</strong>
                        </span>
                      </label>

                      <label className="break-types-option">
                        <input
                          type="checkbox"
                          checked={editReducesCoverage}
                          onChange={(e) => setEditReducesCoverage(e.target.checked)}
                          disabled={isEditing}
                        />
                        <span>
                          <strong>Reduce la cobertura</strong>
                          <small>Durante la pausa, la persona deja de cubrir el puesto</small>
                        </span>
                      </label>
                    </div>
                  </fieldset>
                </div>

                <div className="break-types-modal__footer break-types-modal__footer--edit">
                  <button
                    type="button"
                    className="config-btn-cancel break-types-modal__btn"
                    onClick={closeEditModal}
                    disabled={isEditing}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="config-btn-save break-types-modal__btn"
                    disabled={isEditing || !isEditDirty || !isEditValid}
                  >
                    {isEditing ? 'Guardando...' : 'Guardar cambios'}
                  </button>
                </div>
              </form>
            </div>
          </ModalBackdrop>
        );
      })()}
    </section>
  );
}
