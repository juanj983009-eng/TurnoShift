/**
 * TurnoShift — Sites Management Section (Multisede Entrega 1.2)
 * Gestión administrativa de sedes, scopes de supervisores y autorizaciones territoriales.
 */

import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useMemo, useRef, useCallback, type FormEvent } from 'react';
import { organizationApi } from '../../api/organizationApi';
import { employeeApi } from '../../api/employeeApi';
import type {
  SiteResponse,
  SupervisorUserSummary
} from '../../types/organization';
import type { EmployeeResponse } from '../../types/employee';
import { ApiProblemError } from '../../types/api';
import {
  IconBuilding,
  IconLock,
  IconAlertTriangle,
  IconCheck,
  IconPlus,
  IconEdit,
  IconRefresh,
  IconClose,
  IconSearch,
  IconChevronDown
} from '../../components/common/Icons';
import './SitesManagementSection.css';

interface SitesManagementSectionProps {
  isAdmin: boolean;
  onSiteUpdated?: () => void;
}

export type TabLoadStatus = 'idle' | 'loading' | 'success' | 'error';

export interface TabLoadError {
  message: string;
  isForbidden: boolean;
}

export function toTabLoadError(err: unknown, fallback: string): TabLoadError {
  if (err instanceof ApiProblemError) {
    const isForbidden = err.status === 403 || err.code === 'ACCESS_DENIED';
    return {
      isForbidden,
      message: isForbidden
        ? err.detail || 'No tienes permiso para acceder a esta información.'
        : err.detail || err.title || fallback
    };
  }
  return { isForbidden: false, message: fallback, };
}

function areSetsEqual(a: ReadonlySet<string>, b: ReadonlySet<string>): boolean {
  if (a.size !== b.size) return false;
  for (const item of a) {
    if (!b.has(item)) return false;
  }
  return true;
}

export default function SitesManagementSection({ isAdmin, onSiteUpdated }: SitesManagementSectionProps) {
  const [sites, setSites] = useState<SiteResponse[]>([]);
  const [sitesStatus, setSitesStatus] = useState<TabLoadStatus>(isAdmin ? 'loading' : 'idle');
  const [sitesError, setSitesError] = useState<TabLoadError | null>(null);
  const [siteActionError, setSiteActionError] = useState<string | null>(null);

  const [employees, setEmployees] = useState<EmployeeResponse[]>([]);
  const [employeesStatus, setEmployeesStatus] = useState<TabLoadStatus>('idle');
  const [employeesError, setEmployeesError] = useState<TabLoadError | null>(null);

  const [supervisors, setSupervisors] = useState<SupervisorUserSummary[]>([]);
  const [supervisorsStatus, setSupervisorsStatus] = useState<TabLoadStatus>('idle');
  const [supervisorsError, setSupervisorsError] = useState<TabLoadError | null>(null);

  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Diálogo activo de autorizaciones: 'supervisors' | 'employees' | null
  const [activeAuthDialog, setActiveAuthDialog] = useState<'supervisors' | 'employees' | null>(null);
  const supervisorsTriggerRef = useRef<HTMLButtonElement | null>(null);
  const employeesTriggerRef = useRef<HTMLButtonElement | null>(null);

  // Modal: Crear sede
  const [isCreateOpen, setIsCreateOpen] = useState<boolean>(false);
  const [newCode, setNewCode] = useState<string>('');
  const [newName, setNewName] = useState<string>('');
  const [createCodeError, setCreateCodeError] = useState<string | null>(null);
  const [createNameError, setCreateNameError] = useState<string | null>(null);
  const [createError, setCreateError] = useState<string | null>(null);
  const [isCreating, setIsCreating] = useState<boolean>(false);
  const newSiteTriggerRef = useRef<HTMLButtonElement | null>(null);

  // Modal: Editar sede
  const [editingSite, setEditingSite] = useState<SiteResponse | null>(null);
  const [editName, setEditName] = useState<string>('');
  const [editError, setEditError] = useState<string | null>(null);
  const [isEditing, setIsEditing] = useState<boolean>(false);
  const editSiteTriggerRefs = useRef<Record<string, HTMLButtonElement | null>>({});

  // Estado para gestión de scopes de supervisores
  const [supervisorQuery, setSupervisorQuery] = useState('');
  const [isSupervisorPickerOpen, setIsSupervisorPickerOpen] = useState(false);
  const [supervisorLoaded, setSupervisorLoaded] = useState(false);
  const [selectedSupervisorUserId, setSelectedSupervisorUserId] = useState<string>('');
  const [initialScopeSiteIds, setInitialScopeSiteIds] = useState<Set<string>>(new Set());
  const [selectedScopeSiteIds, setSelectedScopeSiteIds] = useState<Set<string>>(new Set());
  const [isLoadingScopes, setIsLoadingScopes] = useState<boolean>(false);
  const [isSavingScopes, setIsSavingScopes] = useState<boolean>(false);
  const [supervisorError, setSupervisorError] = useState<string | null>(null);
  const [supervisorSaveSuccess, setSupervisorSaveSuccess] = useState<string | null>(null);
  const supervisorPickerRef = useRef<HTMLDivElement | null>(null);

  // Estado para gestión de autorizaciones de colaboradores
  const [employeeQuery, setEmployeeQuery] = useState('');
  const [isEmployeePickerOpen, setIsEmployeePickerOpen] = useState(false);
  const [employeeLoaded, setEmployeeLoaded] = useState(false);
  const [selectedEmployeeId, setSelectedEmployeeId] = useState<string>('');
  const [employeeHomeSiteId, setEmployeeHomeSiteId] = useState<string>('');
  const [initialAuthSiteIds, setInitialAuthSiteIds] = useState<Set<string>>(new Set());
  const [selectedAuthSiteIds, setSelectedAuthSiteIds] = useState<Set<string>>(new Set());
  const [isLoadingAuths, setIsLoadingAuths] = useState<boolean>(false);
  const [isSavingAuths, setIsSavingAuths] = useState<boolean>(false);
  const [employeeError, setEmployeeError] = useState<string | null>(null);
  const [employeeSaveSuccess, setEmployeeSaveSuccess] = useState<string | null>(null);
  const employeePickerRef = useRef<HTMLDivElement | null>(null);

  const loadSites = useCallback(async () => {
    if (!isAdmin) return;
    setSitesStatus('loading');
    setSitesError(null);
    try {
      const sitesData = await organizationApi.listSites();
      setSites(sitesData);
      setSitesStatus('success');
    } catch (err: unknown) {
      setSitesError(toTabLoadError(err, 'No fue posible cargar el catálogo de sedes.'));
      setSitesStatus('error');
    }
  }, [isAdmin]);

  const loadSupervisors = useCallback(async () => {
    if (!isAdmin) return;
    setSupervisorsStatus('loading');
    setSupervisorsError(null);
    try {
      const supervisorsData = await organizationApi.listSupervisors();
      setSupervisors(supervisorsData);
      setSupervisorsStatus('success');
    } catch (err: unknown) {
      setSupervisorsError(toTabLoadError(err, 'No fue posible cargar la lista de supervisores.'));
      setSupervisorsStatus('error');
    }
  }, [isAdmin]);

  const loadEmployees = useCallback(async () => {
    if (!isAdmin) return;
    setEmployeesStatus('loading');
    setEmployeesError(null);
    try {
      const employeesData = await employeeApi.getEmployees(true);
      setEmployees(employeesData);
      setEmployeesStatus('success');
    } catch (err: unknown) {
      setEmployeesError(toTabLoadError(err, 'No fue posible cargar la lista de colaboradores.'));
      setEmployeesStatus('error');
    }
  }, [isAdmin]);

  useEffect(() => {
    void loadSites();
  }, [loadSites]);

  const closeAuthDialog = useCallback(() => {
    const closing = activeAuthDialog;
    setActiveAuthDialog(null);
    setIsSupervisorPickerOpen(false);
    setIsEmployeePickerOpen(false);
    if (closing === 'supervisors') {
      requestAnimationFrame(() => supervisorsTriggerRef.current?.focus());
    } else if (closing === 'employees') {
      requestAnimationFrame(() => employeesTriggerRef.current?.focus());
    }
  }, [activeAuthDialog]);

  useEffect(() => {
    if (!isAdmin) return;
    if (activeAuthDialog === 'supervisors' && supervisorsStatus === 'idle') {
      void loadSupervisors();
    } else if (activeAuthDialog === 'employees' && employeesStatus === 'idle') {
      void loadEmployees();
    }
  }, [isAdmin, activeAuthDialog, supervisorsStatus, employeesStatus, loadSupervisors, loadEmployees]);

  useEffect(() => {
    if (!activeAuthDialog) return;

    const handleDialogKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      if (isSupervisorPickerOpen || isEmployeePickerOpen) {
        setIsSupervisorPickerOpen(false);
        setIsEmployeePickerOpen(false);
        return;
      }
      e.preventDefault();
      closeAuthDialog();
    };

    document.addEventListener('keydown', handleDialogKey);
    return () => document.removeEventListener('keydown', handleDialogKey);
  }, [activeAuthDialog, isSupervisorPickerOpen, isEmployeePickerOpen, closeAuthDialog]);

  useEffect(() => {
    if (!isSupervisorPickerOpen && !isEmployeePickerOpen) return;

    const handleOutside = (e: MouseEvent) => {
      const target = e.target as Node | null;
      if (isSupervisorPickerOpen && supervisorPickerRef.current && target && !supervisorPickerRef.current.contains(target)) {
        setIsSupervisorPickerOpen(false);
      }
      if (isEmployeePickerOpen && employeePickerRef.current && target && !employeePickerRef.current.contains(target)) {
        setIsEmployeePickerOpen(false);
      }
    };

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setIsSupervisorPickerOpen(false);
        setIsEmployeePickerOpen(false);
      }
    };

    document.addEventListener('mousedown', handleOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      document.removeEventListener('mousedown', handleOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [isSupervisorPickerOpen, isEmployeePickerOpen]);

  const filteredSupervisors = useMemo(() => {
    const q = supervisorQuery.trim().toLowerCase();
    if (!q) return supervisors;
    return supervisors.filter(
      (sup) =>
        sup.displayName.toLowerCase().includes(q) ||
        sup.email.toLowerCase().includes(q)
    );
  }, [supervisors, supervisorQuery]);

  const selectedSupervisor = useMemo(
    () => supervisors.find((s) => s.userId === selectedSupervisorUserId) || null,
    [supervisors, selectedSupervisorUserId]
  );

  const filteredEmployees = useMemo(() => {
    const q = employeeQuery.trim().toLowerCase();
    if (!q) return employees;
    return employees.filter(
      (emp) =>
        emp.displayName.toLowerCase().includes(q) ||
        emp.code.toLowerCase().includes(q)
    );
  }, [employees, employeeQuery]);

  const selectedEmployee = useMemo(
    () => employees.find((e) => e.id === selectedEmployeeId) || null,
    [employees, selectedEmployeeId]
  );

  const isScopeDirty = supervisorLoaded && !areSetsEqual(selectedScopeSiteIds, initialScopeSiteIds);
  const isAuthDirty = employeeLoaded && !areSetsEqual(selectedAuthSiteIds, initialAuthSiteIds);

  // ── Crear Sede ─────────────────────────────────────────────────────────────
  const closeCreateModal = useCallback(() => {
    if (isCreating) return;
    setIsCreateOpen(false);
    setCreateCodeError(null);
    setCreateNameError(null);
    setCreateError(null);
    requestAnimationFrame(() => newSiteTriggerRef.current?.focus());
  }, [isCreating]);

  const handleCreateSite = async (e: FormEvent) => {
    e.preventDefault();
    const cleanCode = newCode.trim().toUpperCase();
    const cleanName = newName.trim();

    let hasFieldError = false;
    if (!/^[A-Z0-9-]{2,32}$/.test(cleanCode)) {
      setCreateCodeError('Usa de 2 a 32 caracteres: mayúsculas, números o guiones.');
      hasFieldError = true;
    } else {
      setCreateCodeError(null);
    }

    if (cleanName.length < 2 || cleanName.length > 150) {
      setCreateNameError('El nombre debe tener entre 2 y 150 caracteres.');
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
      await organizationApi.createSite({
        code: cleanCode,
        name: cleanName
      });
      setIsCreateOpen(false);
      setNewCode('');
      setNewName('');
      setSuccessMessage('Sede creada exitosamente.');
      await loadSites();
      requestAnimationFrame(() => newSiteTriggerRef.current?.focus());
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setCreateError(err.detail || err.title || 'Error al crear la sede.');
      } else {
        setCreateError('Ocurrió un error inesperado al registrar la sede.');
      }
    } finally {
      setIsCreating(false);
    }
  };

  // ── Editar Nombre de Sede ──────────────────────────────────────────────────
  const handleOpenEdit = (site: SiteResponse) => {
    setEditingSite(site);
    setEditName(site.name);
    setEditError(null);
  };

  const closeEditModal = useCallback(() => {
    if (isEditing || !editingSite) return;
    const siteId = editingSite.id;
    setEditingSite(null);
    setEditError(null);
    requestAnimationFrame(() => editSiteTriggerRefs.current[siteId]?.focus());
  }, [isEditing, editingSite]);

  const handleSaveEdit = async (e: FormEvent) => {
    e.preventDefault();
    if (!editingSite) return;
    const cleanName = editName.trim();
    if (cleanName.length < 2 || cleanName.length > 150) {
      setEditError('El nombre de la sede debe tener entre 2 y 150 caracteres.');
      return;
    }
    setIsEditing(true);
    setEditError(null);
    try {
      await organizationApi.updateSite(editingSite.id, {
        name: cleanName,
        expectedLockVersion: editingSite.lockVersion
      });
      const updatedSiteId = editingSite.id;
      setEditingSite(null);
      setSuccessMessage('Sede actualizada exitosamente.');
      await loadSites();
      onSiteUpdated?.();
      requestAnimationFrame(() => editSiteTriggerRefs.current[updatedSiteId]?.focus());
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setEditError(err.detail || err.title || 'Error al actualizar la sede.');
      } else {
        setEditError('Ocurrió un error inesperado al actualizar la sede.');
      }
    } finally {
      setIsEditing(false);
    }
  };

  // ── Conmutar Estado Activa / Inactiva ───────────────────────────────────────
  const handleToggleStatus = async (site: SiteResponse) => {
    if (site.isPrimary && site.isActive) {
      setSiteActionError('La sede principal no puede ser desactivada.');
      return;
    }

    const confirmMsg = site.isActive
      ? `¿Deseas desactivar la sede ${site.name}? No debe contener borradores abiertos ni turnos publicados vigentes o futuros.`
      : `¿Deseas activar la sede ${site.name}? Se comprobará el límite de sedes activas contratadas.`;

    if (!window.confirm(confirmMsg)) return;

    setSiteActionError(null);
    setSuccessMessage(null);
    try {
      await organizationApi.changeSiteStatus(site.id, {
        isActive: !site.isActive,
        expectedLockVersion: site.lockVersion
      });
      setSuccessMessage(`Sede ${site.isActive ? 'desactivada' : 'activada'} correctamente.`);
      await loadSites();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setSiteActionError(err.detail || err.title || 'Error al cambiar estado de la sede.');
      } else {
        setSiteActionError('Ocurrió un error inesperado al cambiar el estado de la sede.');
      }
    }
  };

  // ── Supervisores: Cargar y Guardar Scopes ───────────────────────────────────
  const handleSelectSupervisor = async (userId: string) => {
    setSelectedSupervisorUserId(userId);
    setIsSupervisorPickerOpen(false);
    setSupervisorLoaded(false);
    setSupervisorError(null);
    setSupervisorSaveSuccess(null);
    if (!userId) {
      setInitialScopeSiteIds(new Set());
      setSelectedScopeSiteIds(new Set());
      return;
    }
    setIsLoadingScopes(true);
    try {
      const res = await organizationApi.getSupervisorSiteScopes(userId);
      const loadedSet = new Set(res.scopes.map((s) => s.siteId));
      setSupervisorLoaded(true);
      setInitialScopeSiteIds(loadedSet);
      setSelectedScopeSiteIds(new Set(loadedSet));
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setSupervisorError(err.detail || err.title || 'Error al cargar los permisos del supervisor.');
      } else {
        setSupervisorError('Error al consultar permisos del supervisor.');
      }
    } finally {
      setIsLoadingScopes(false);
    }
  };

  const handleSaveSupervisorScopes = async () => {
    if (!selectedSupervisorUserId) return;
    if (selectedScopeSiteIds.size === 0) {
      setSupervisorError('Debe seleccionar al menos una sede para el supervisor.');
      return;
    }
    setIsSavingScopes(true);
    setSupervisorError(null);
    setSupervisorSaveSuccess(null);
    try {
      const res = await organizationApi.updateSupervisorSiteScopes(selectedSupervisorUserId, {
        siteIds: Array.from(selectedScopeSiteIds)
      });
      const updatedSet = new Set(res.scopes.map((s) => s.siteId));
      setInitialScopeSiteIds(updatedSet);
      setSelectedScopeSiteIds(new Set(updatedSet));
      setSupervisorSaveSuccess('Permisos del supervisor actualizados.');
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setSupervisorError(err.detail || err.title || 'Error al guardar permisos.');
      } else {
        setSupervisorError('Error al actualizar los permisos del supervisor.');
      }
    } finally {
      setIsSavingScopes(false);
    }
  };

  // ── Colaboradores: Cargar y Guardar Autorizaciones ─────────────────────────
  const handleSelectEmployee = async (empId: string) => {
    setSelectedEmployeeId(empId);
    setIsEmployeePickerOpen(false);
    setEmployeeLoaded(false);
    setEmployeeError(null);
    setEmployeeSaveSuccess(null);
    if (!empId) {
      setInitialAuthSiteIds(new Set());
      setSelectedAuthSiteIds(new Set());
      setEmployeeHomeSiteId('');
      return;
    }
    setIsLoadingAuths(true);
    try {
      const res = await organizationApi.getEmployeeSiteAuthorizations(empId);
      const loadedSet = new Set(res.authorizations.map((a) => a.siteId));
      if (res.homeSiteId) {
        loadedSet.add(res.homeSiteId);
      }
      setEmployeeLoaded(true);
      setEmployeeHomeSiteId(res.homeSiteId);
      setInitialAuthSiteIds(loadedSet);
      setSelectedAuthSiteIds(new Set(loadedSet));
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setEmployeeError(err.detail || err.title || 'Error al cargar autorizaciones.');
      } else {
        setEmployeeError('Error al consultar autorizaciones del colaborador.');
      }
    } finally {
      setIsLoadingAuths(false);
    }
  };

  const handleSaveEmployeeAuthorizations = async () => {
    if (!selectedEmployeeId) return;
    if (!selectedAuthSiteIds.has(employeeHomeSiteId)) {
      setEmployeeError('La sede principal de adscripción debe permanecer autorizada.');
      return;
    }
    setIsSavingAuths(true);
    setEmployeeError(null);
    setEmployeeSaveSuccess(null);
    try {
      const res = await organizationApi.updateEmployeeSiteAuthorizations(selectedEmployeeId, {
        siteIds: Array.from(selectedAuthSiteIds)
      });
      const updatedSet = new Set(res.authorizations.map((a) => a.siteId));
      if (res.homeSiteId) {
        updatedSet.add(res.homeSiteId);
      }
      setInitialAuthSiteIds(updatedSet);
      setSelectedAuthSiteIds(new Set(updatedSet));
      setEmployeeSaveSuccess('Autorizaciones del colaborador actualizadas.');
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setEmployeeError(err.detail || err.title || 'Error al guardar autorizaciones.');
      } else {
        setEmployeeError('Error al actualizar autorizaciones del colaborador.');
      }
    } finally {
      setIsSavingAuths(false);
    }
  };

  if (!isAdmin) {
    return null;
  }

  return (
    <section className="sites-management-section" aria-labelledby="sites-mgmt-title">
      {/* ── Cabecera de la Sección ── */}
      <div className="sites-management-section__header">
        <div className="sites-management-section__title-group">
          <div className="sites-management-section__icon-box" aria-hidden="true">
            <IconBuilding size={22} />
          </div>
          <div>
            <h2 id="sites-mgmt-title" className="sites-management-section__title">
              Sedes y autorizaciones
            </h2>
            <p className="sites-management-section__subtitle">
              Gestiona las sedes y sus permisos de acceso.
            </p>
          </div>
        </div>

      </div>

      {/* ── Banners de Estado ── */}
      {successMessage && (
        <div className="sites-banner--success" role="status">
          <IconCheck size={18} />
          <span>{successMessage}</span>
        </div>
      )}

      {/* ── Barra de Navegación y Acciones ── */}
      <div className="sites-navigation">
        <div className="sites-tabs" role="group" aria-label="Sedes y autorizaciones">
          <span className="sites-tab-btn sites-tab-btn--active" aria-current="true">
            Sedes
            {sitesStatus === 'success' && <span className="sites-tab-count">{sites.length}</span>}
          </span>
          <button
            ref={supervisorsTriggerRef}
            type="button"
            aria-haspopup="dialog"
            aria-expanded={activeAuthDialog === 'supervisors'}
            className={`sites-tab-btn ${activeAuthDialog === 'supervisors' ? 'sites-tab-btn--active' : ''}`}
            onClick={() => setActiveAuthDialog('supervisors')}
          >
            Supervisores
          </button>
          <button
            ref={employeesTriggerRef}
            type="button"
            aria-haspopup="dialog"
            aria-expanded={activeAuthDialog === 'employees'}
            className={`sites-tab-btn ${activeAuthDialog === 'employees' ? 'sites-tab-btn--active' : ''}`}
            onClick={() => setActiveAuthDialog('employees')}
          >
            Colaboradores
          </button>
        </div>
        <button
          ref={newSiteTriggerRef}
          type="button"
          className="sites-btn-primary"
          onClick={() => {
            setIsCreateOpen(true);
            setCreateCodeError(null);
            setCreateNameError(null);
            setCreateError(null);
          }}
        >
          <IconPlus size={16} />
          <span>Nueva sede</span>
        </button>
      </div>

      {/* ── Catálogo de Sedes (altura natural según filas) ── */}
      <div className="sites-table-wrapper">
          {siteActionError && (
            <div className="sites-banner--error" role="alert">
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                <IconAlertTriangle size={18} />
                <span>{siteActionError}</span>
              </div>
            </div>
          )}

          {sitesStatus === 'loading' ? (
            <p className="config-field__helper" aria-busy="true">Cargando catálogo de sedes...</p>
          ) : sitesStatus === 'error' && sitesError ? (
            <div className="sites-banner--error" role="alert">
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                {sitesError.isForbidden ? <IconLock size={18} /> : <IconAlertTriangle size={18} />}
                <span>{sitesError.message}</span>
              </div>
              {!sitesError.isForbidden && (
                <button
                  type="button"
                  className="sites-btn-action"
                  onClick={() => void loadSites()}
                  aria-label="Reintentar carga de sedes"
                >
                  <IconRefresh size={14} /> Reintentar
                </button>
              )}
            </div>
          ) : sitesStatus === 'success' && sites.length === 0 ? (
            <p className="config-field__helper">No se han registrado sedes en la organización.</p>
          ) : (
            <table className="sites-table">
              <thead>
                <tr>
                  <th scope="col">Sede</th>
                  <th>Tipo</th>
                  <th>Estado</th>
                  <th>Acciones</th>
                </tr>
              </thead>
              <tbody>
                {sites.map((site) => (
                  <tr key={site.id}>
                    <th scope="row" className="settings-catalog__identity">
                      <strong>{site.name}</strong>
                      <span>{site.code}</span>
                    </th>
                    <td>
                      {site.isPrimary ? (
                        <span className="sites-badge--primary" title="Sede operativa principal inmutable">
                          <IconLock size={12} /> Principal
                        </span>
                      ) : (
                        <span className="sites-badge--secondary">Secundaria</span>
                      )}
                    </td>
                    <td>
                      {site.isActive ? (
                        <span className="sites-badge--active">Activa</span>
                      ) : (
                        <span className="sites-badge--inactive">Inactiva</span>
                      )}
                    </td>
                    <td>
                      <div className="sites-actions">
                        <button
                          ref={(el) => {
                            editSiteTriggerRefs.current[site.id] = el;
                          }}
                          type="button"
                          className="sites-btn-action"
                          onClick={() => handleOpenEdit(site)}
                          title="Editar nombre descriptivo"
                        >
                          <IconEdit size={14} /> Editar
                        </button>
                        {(!site.isPrimary || !site.isActive) && (
                          <button type="button" className="sites-btn-action" onClick={() => handleToggleStatus(site)}>
                            {site.isActive ? 'Desactivar' : 'Activar'}
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
      </div>

      {/* ── Diálogo Superpuesto: Autorizaciones de Supervisores / Colaboradores ── */}
      {activeAuthDialog !== null && (
        <ModalBackdrop
          className="sites-modal-overlay"
          onClick={(e) => {
            if (e.target === e.currentTarget) closeAuthDialog();
          }}
        >
          <div
            className="sites-modal sites-auth-modal"
            role="dialog"
            aria-modal="true"
            aria-labelledby="sites-auth-dialog-title"
          >
            <div className="sites-modal__header">
              <div className="modal-header__heading">
                <ModalHeaderIcon>
                  <IconBuilding size={18} />
                </ModalHeaderIcon>
                <h3 id="sites-auth-dialog-title" className="sites-modal__title">
                  {activeAuthDialog === 'supervisors'
                    ? 'Autorizaciones de supervisores'
                    : 'Autorizaciones de colaboradores'}
                </h3>
              </div>
              <button
                type="button"
                className="sites-btn-action"
                onClick={closeAuthDialog}
                aria-label="Cerrar diálogo"
                autoFocus
              >
                <IconClose size={16} />
              </button>
            </div>

            <div className="sites-modal__body sites-auth-modal__body">
              {activeAuthDialog === 'supervisors' && (
        <div className="sites-tab-panel">
          <p className="config-field__helper">
            Selecciona un supervisor para configurar las sedes donde puede planificar y consultar.
          </p>

          {supervisorsStatus === 'loading' ? (
            <p className="sites-state-note" aria-busy="true">
              Cargando lista de supervisores...
            </p>
          ) : supervisorsStatus === 'error' && supervisorsError ? (
            <div className="sites-banner--error" role="alert">
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                {supervisorsError.isForbidden ? <IconLock size={18} /> : <IconAlertTriangle size={18} />}
                <span>{supervisorsError.message}</span>
              </div>
              {!supervisorsError.isForbidden && (
                <button
                  type="button"
                  className="sites-btn-action"
                  onClick={() => void loadSupervisors()}
                  aria-label="Reintentar carga de supervisores"
                >
                  <IconRefresh size={14} /> Reintentar
                </button>
              )}
            </div>
          ) : (
            <>
              <div className="sites-picker" ref={supervisorPickerRef}>
                <span className="config-field__label">Supervisor</span>
                <button
                  type="button"
                  className="sites-picker__trigger"
                  aria-expanded={isSupervisorPickerOpen}
                  aria-haspopup="listbox"
                  disabled={isSavingScopes}
                  onClick={() => setIsSupervisorPickerOpen((open) => !open)}
                >
              <span className="sites-picker__trigger-text">
                {selectedSupervisor ? (
                  <>
                    <strong>{selectedSupervisor.displayName}</strong>
                    <span className="sites-picker__trigger-sub">{selectedSupervisor.email}</span>
                  </>
                ) : (
                  <span className="sites-picker__placeholder">Selecciona un supervisor</span>
                )}
              </span>
              <IconChevronDown
                size={15}
                className={`sites-picker__chevron ${isSupervisorPickerOpen ? 'sites-picker__chevron--open' : ''}`}
              />
            </button>

            {isSupervisorPickerOpen && (
              <div className="sites-picker__dropdown">
                <div className="sites-picker__search-box">
                  <IconSearch size={14} className="sites-picker__search-icon" aria-hidden="true" />
                  <input
                    type="search"
                    className="sites-picker__search-input"
                    placeholder="Buscar por nombre o correo..."
                    value={supervisorQuery}
                    onChange={(e) => setSupervisorQuery(e.target.value)}
                    autoFocus
                  />
                </div>
                {filteredSupervisors.length === 0 ? (
                  <div className="sites-picker__empty">
                    {supervisors.length === 0
                      ? 'No hay usuarios con rol supervisor en la organización.'
                      : `Sin coincidencias para "${supervisorQuery.trim()}".`}
                  </div>
                ) : (
                  <ul className="sites-picker__list" role="listbox" aria-label="Supervisores de la organización">
                    {filteredSupervisors.map((sup) => {
                      const isSelected = sup.userId === selectedSupervisorUserId;
                      return (
                        <li key={sup.userId}>
                          <button
                            type="button"
                            role="option"
                            aria-selected={isSelected}
                            className={`sites-picker__option ${isSelected ? 'sites-picker__option--selected' : ''}`}
                            onClick={() => void handleSelectSupervisor(sup.userId)}
                          >
                            <span className="sites-picker__option-name">{sup.displayName}</span>
                            <span className="sites-picker__option-meta">{sup.email}</span>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </div>
            )}
          </div>

          {isLoadingScopes && (
            <p className="sites-state-note" aria-busy="true">
              Cargando permisos del supervisor...
            </p>
          )}

          {supervisorLoaded && !isLoadingScopes && (
            <div className="sites-permissions-panel">
              <div className="sites-permissions-panel__header">
                <span className="config-field__label">
                  Sedes autorizadas para {selectedSupervisor?.displayName || 'este supervisor'}
                </span>
                <span className="sites-permissions-panel__count">
                  {selectedScopeSiteIds.size} de {sites.length}
                </span>
              </div>

              <div className="sites-permissions-list">
                {sites.map((s) => {
                  const isChecked = selectedScopeSiteIds.has(s.id);
                  return (
                    <label key={s.id} className="sites-permission-row">
                      <input
                        type="checkbox"
                        checked={isChecked}
                        disabled={isSavingScopes}
                        onChange={(e) => {
                          const next = new Set(selectedScopeSiteIds);
                          if (e.target.checked) next.add(s.id);
                          else next.delete(s.id);
                          setSelectedScopeSiteIds(next);
                          if (supervisorSaveSuccess) setSupervisorSaveSuccess(null);
                          if (supervisorError) setSupervisorError(null);
                        }}
                      />
                      <span className="sites-permission-row__info">
                        <span className="sites-permission-row__name">{s.name}</span>
                        <span className="sites-permission-row__code">{s.code}</span>
                      </span>
                      {s.isPrimary && (
                        <span className="sites-badge--primary">Principal</span>
                      )}
                    </label>
                  );
                })}
              </div>
            </div>
          )}

          {!supervisorLoaded && supervisorError && (
            <p className="config-field__error" role="alert">
              {supervisorError}
            </p>
          )}
            </>
          )}
        </div>
      )}

      {activeAuthDialog === 'employees' && (
        <div className="sites-tab-panel">
          <p className="config-field__helper">
            Selecciona un colaborador para autorizar las sedes donde puede ser programado. Su sede principal es obligatoria.
          </p>

          {employeesStatus === 'loading' ? (
            <p className="sites-state-note" aria-busy="true">
              Cargando lista de colaboradores...
            </p>
          ) : employeesStatus === 'error' && employeesError ? (
            <div className="sites-banner--error" role="alert">
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                {employeesError.isForbidden ? <IconLock size={18} /> : <IconAlertTriangle size={18} />}
                <span>{employeesError.message}</span>
              </div>
              {!employeesError.isForbidden && (
                <button
                  type="button"
                  className="sites-btn-action"
                  onClick={() => void loadEmployees()}
                  aria-label="Reintentar carga de colaboradores"
                >
                  <IconRefresh size={14} /> Reintentar
                </button>
              )}
            </div>
          ) : (
            <>
              <div className="sites-picker" ref={employeePickerRef}>
                <span className="config-field__label">Colaborador</span>
                <button
                  type="button"
                  className="sites-picker__trigger"
                  aria-expanded={isEmployeePickerOpen}
                  aria-haspopup="listbox"
                  disabled={isSavingAuths}
                  onClick={() => setIsEmployeePickerOpen((open) => !open)}
                >
              <span className="sites-picker__trigger-text">
                {selectedEmployee ? (
                  <>
                    <strong>{selectedEmployee.displayName}</strong>
                    <span className="sites-picker__trigger-sub">{selectedEmployee.code}</span>
                  </>
                ) : (
                  <span className="sites-picker__placeholder">Selecciona un colaborador</span>
                )}
              </span>
              <IconChevronDown
                size={15}
                className={`sites-picker__chevron ${isEmployeePickerOpen ? 'sites-picker__chevron--open' : ''}`}
              />
            </button>

            {isEmployeePickerOpen && (
              <div className="sites-picker__dropdown">
                <div className="sites-picker__search-box">
                  <IconSearch size={14} className="sites-picker__search-icon" aria-hidden="true" />
                  <input
                    type="search"
                    className="sites-picker__search-input"
                    placeholder="Buscar por nombre o código..."
                    value={employeeQuery}
                    onChange={(e) => setEmployeeQuery(e.target.value)}
                    autoFocus
                  />
                </div>
                {filteredEmployees.length === 0 ? (
                  <div className="sites-picker__empty">
                    {employees.length === 0
                      ? 'No hay colaboradores activos en la organización.'
                      : `Sin coincidencias para "${employeeQuery.trim()}".`}
                  </div>
                ) : (
                  <ul className="sites-picker__list" role="listbox" aria-label="Colaboradores de la organización">
                    {filteredEmployees.map((emp) => {
                      const isSelected = emp.id === selectedEmployeeId;
                      return (
                        <li key={emp.id}>
                          <button
                            type="button"
                            role="option"
                            aria-selected={isSelected}
                            className={`sites-picker__option ${isSelected ? 'sites-picker__option--selected' : ''}`}
                            onClick={() => void handleSelectEmployee(emp.id)}
                          >
                            <span className="sites-picker__option-name">{emp.displayName}</span>
                            <span className="sites-picker__option-meta">{emp.code}</span>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </div>
            )}
          </div>

          {isLoadingAuths && (
            <p className="sites-state-note" aria-busy="true">
              Cargando autorizaciones del colaborador...
            </p>
          )}

          {employeeLoaded && !isLoadingAuths && (
            <div className="sites-permissions-panel">
              <div className="sites-permissions-panel__header">
                <span className="config-field__label">
                  Sedes donde se puede programar a {selectedEmployee?.displayName || 'este colaborador'}
                </span>
                <span className="sites-permissions-panel__count">
                  {selectedAuthSiteIds.size} de {sites.length}
                </span>
              </div>

              <div className="sites-permissions-list">
                {sites.map((s) => {
                  const isHome = s.id === employeeHomeSiteId;
                  const isChecked = selectedAuthSiteIds.has(s.id) || isHome;
                  return (
                    <label
                      key={s.id}
                      className={`sites-permission-row ${isHome ? 'sites-permission-row--locked' : ''}`}
                      title={isHome ? 'Sede principal obligatoria' : undefined}
                    >
                      <input
                        type="checkbox"
                        checked={isChecked}
                        disabled={isHome || isSavingAuths}
                        onChange={(e) => {
                          const next = new Set(selectedAuthSiteIds);
                          if (e.target.checked) next.add(s.id);
                          else next.delete(s.id);
                          setSelectedAuthSiteIds(next);
                          if (employeeSaveSuccess) setEmployeeSaveSuccess(null);
                          if (employeeError) setEmployeeError(null);
                        }}
                      />
                      <span className="sites-permission-row__info">
                        <span className="sites-permission-row__name">{s.name}</span>
                        <span className="sites-permission-row__code">{s.code}</span>
                      </span>
                      {isHome && (
                        <span className="sites-badge--primary">Sede principal</span>
                      )}
                    </label>
                  );
                })}
              </div>

            </div>
          )}

          {!employeeLoaded && employeeError && (
            <p className="config-field__error" role="alert">
              {employeeError}
            </p>
          )}
            </>
          )}
        </div>
      )}
            </div>

            <div className="sites-modal__footer sites-auth-modal__footer">
              <div className="sites-auth-modal__footer-status">
                {activeAuthDialog === 'supervisors' && supervisorLoaded && !isLoadingScopes && (
                  <>
                    {supervisorError && (
                      <p className="config-field__error" role="alert">
                        {supervisorError}
                      </p>
                    )}
                    {supervisorSaveSuccess && !supervisorError && (
                      <p className="sites-inline-success" role="status" aria-live="polite">
                        <IconCheck size={14} aria-hidden="true" />
                        <span>{supervisorSaveSuccess}</span>
                      </p>
                    )}
                  </>
                )}
                {activeAuthDialog === 'employees' && employeeLoaded && !isLoadingAuths && (
                  <>
                    {employeeError && (
                      <p className="config-field__error" role="alert">
                        {employeeError}
                      </p>
                    )}
                    {employeeSaveSuccess && !employeeError && (
                      <p className="sites-inline-success" role="status" aria-live="polite">
                        <IconCheck size={14} aria-hidden="true" />
                        <span>{employeeSaveSuccess}</span>
                      </p>
                    )}
                  </>
                )}
              </div>
              <div className="sites-auth-modal__footer-actions">
                <button type="button" className="config-btn-cancel" onClick={closeAuthDialog}>
                  Cerrar
                </button>
                {activeAuthDialog === 'supervisors' && supervisorLoaded && !isLoadingScopes && (
                  <button
                    type="button"
                    className="config-btn-save sites-permissions-save"
                    onClick={handleSaveSupervisorScopes}
                    disabled={isSavingScopes || !isScopeDirty || selectedScopeSiteIds.size === 0}
                  >
                    {isSavingScopes ? 'Guardando...' : 'Guardar cambios'}
                  </button>
                )}
                {activeAuthDialog === 'employees' && employeeLoaded && !isLoadingAuths && (
                  <button
                    type="button"
                    className="config-btn-save sites-permissions-save"
                    onClick={handleSaveEmployeeAuthorizations}
                    disabled={isSavingAuths || !isAuthDirty}
                  >
                    {isSavingAuths ? 'Guardando...' : 'Guardar cambios'}
                  </button>
                )}
              </div>
            </div>
          </div>
        </ModalBackdrop>
      )}

      {/* ── Modal: Crear Sede ── */}
      {isCreateOpen && (() => {
        const cleanCreateCode = newCode.trim().toUpperCase();
        const cleanCreateName = newName.trim();
        const isCreateValid =
          /^[A-Z0-9-]{2,32}$/.test(cleanCreateCode) &&
          cleanCreateName.length >= 2 &&
          cleanCreateName.length <= 150;

        return (
          <ModalBackdrop
            tone="violet"
            className="sites-modal-overlay"
            onClose={closeCreateModal}
            onClick={(e) => {
              if (e.target === e.currentTarget) closeCreateModal();
            }}
          >
            <div
              className="sites-modal sites-create-modal"
              role="dialog"
              aria-modal="true"
              aria-labelledby="modal-create-title"
            >
              <div className="sites-modal__header">
                <div className="modal-header__heading">
                  <ModalHeaderIcon>
                    <IconBuilding size={18} />
                  </ModalHeaderIcon>
                  <h3 id="modal-create-title" className="sites-modal__title">
                    Nueva sede administrativa
                  </h3>
                </div>
                <button
                  type="button"
                  className="sites-btn-action sites-modal__close"
                  onClick={closeCreateModal}
                  disabled={isCreating}
                  aria-label="Cerrar modal"
                >
                  <IconClose size={16} />
                </button>
              </div>
              <form onSubmit={handleCreateSite}>
                <div className="sites-modal__body sites-create-modal__body">
                  {createError && (
                    <div className="sites-banner--error" role="alert">
                      <span>{createError}</span>
                    </div>
                  )}

                  <div className="sites-create-fields">
                    <div className="sites-create-field">
                      <label htmlFor="create-site-code" className="config-field__label">
                        Código de sede
                      </label>
                      <input
                        id="create-site-code"
                        type="text"
                        className="config-field__input"
                        placeholder="Ej. LIM-02"
                        value={newCode}
                        onChange={(e) => {
                          setNewCode(e.target.value.toUpperCase());
                          if (createCodeError) setCreateCodeError(null);
                        }}
                        maxLength={32}
                        required
                        autoFocus
                        disabled={isCreating}
                        aria-invalid={createCodeError ? 'true' : 'false'}
                        aria-describedby={createCodeError ? 'create-site-code-error' : 'create-site-code-help'}
                      />
                      <p id="create-site-code-help" className="config-field__helper" style={{ margin: 0 }}>
                        2–32 caracteres (mayúsculas, números o guiones). Queda fijo al crear la sede.
                      </p>
                      {createCodeError && (
                        <p id="create-site-code-error" className="config-field__error" role="alert">
                          {createCodeError}
                        </p>
                      )}
                    </div>

                    <div className="sites-create-field">
                      <label htmlFor="create-site-name" className="config-field__label">
                        Nombre de la sede
                      </label>
                      <input
                        id="create-site-name"
                        type="text"
                        className="config-field__input"
                        placeholder="Ej. Sede Lima Norte"
                        value={newName}
                        onChange={(e) => {
                          setNewName(e.target.value);
                          if (createNameError) setCreateNameError(null);
                        }}
                        maxLength={150}
                        required
                        disabled={isCreating}
                        aria-invalid={createNameError ? 'true' : 'false'}
                        aria-describedby={createNameError ? 'create-site-name-error' : undefined}
                      />
                      {createNameError && (
                        <p id="create-site-name-error" className="config-field__error" role="alert">
                          {createNameError}
                        </p>
                      )}
                    </div>
                  </div>
                </div>
                <div className="sites-modal__footer sites-modal__footer--create">
                  <button
                    type="button"
                    className="config-btn-cancel sites-modal__btn"
                    onClick={closeCreateModal}
                    disabled={isCreating}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="config-btn-save sites-modal__btn"
                    disabled={isCreating || !isCreateValid}
                  >
                    {isCreating ? (
                      <>
                        <span className="config-btn-spinner" aria-hidden="true" />
                        <span>Creando...</span>
                      </>
                    ) : (
                      <span>Crear sede</span>
                    )}
                  </button>
                </div>
              </form>
            </div>
          </ModalBackdrop>
        );
      })()}

      {/* ── Modal: Editar Sede ── */}
      {editingSite && (() => {
        const cleanEditName = editName.trim();
        const isEditDirty = cleanEditName !== editingSite.name;
        const isEditValid = cleanEditName.length >= 2 && cleanEditName.length <= 150;

        return (
          <ModalBackdrop
            tone="violet"
            className="sites-modal-overlay"
            onClose={closeEditModal}
            onClick={(e) => {
              if (e.target === e.currentTarget) closeEditModal();
            }}
          >
            <div
              className="sites-modal sites-edit-modal"
              role="dialog"
              aria-modal="true"
              aria-labelledby="modal-edit-title"
            >
              <div className="sites-modal__header sites-modal__header--edit">
                <div className="modal-header__heading">
                  <ModalHeaderIcon>
                    <IconBuilding size={18} />
                  </ModalHeaderIcon>
                  <div className="sites-modal__title-block">
                    <h3 id="modal-edit-title" className="sites-modal__title">
                      Editar sede
                    </h3>
                    <span className="sites-edit-modal__code-badge">{editingSite.code}</span>
                  </div>
                </div>
                <button
                  type="button"
                  className="sites-btn-action sites-modal__close"
                  onClick={closeEditModal}
                  disabled={isEditing}
                  aria-label="Cerrar modal"
                >
                  <IconClose size={16} />
                </button>
              </div>
              <form onSubmit={handleSaveEdit}>
                <div className="sites-modal__body sites-create-modal__body">
                  <div className="sites-create-field">
                    <label htmlFor="edit-site-name" className="config-field__label">
                      Nombre de la sede
                    </label>
                    <input
                      id="edit-site-name"
                      type="text"
                      className="config-field__input"
                      value={editName}
                      onChange={(e) => {
                        setEditName(e.target.value);
                        if (editError) setEditError(null);
                      }}
                      maxLength={150}
                      required
                      autoFocus
                      disabled={isEditing}
                      aria-invalid={editError ? 'true' : 'false'}
                      aria-describedby={editError ? 'edit-site-name-error' : undefined}
                    />
                    {editError && (
                      <p id="edit-site-name-error" className="config-field__error" role="alert">
                        {editError}
                      </p>
                    )}
                  </div>
                </div>
                <div className="sites-modal__footer sites-modal__footer--create">
                  <button
                    type="button"
                    className="config-btn-cancel sites-modal__btn"
                    onClick={closeEditModal}
                    disabled={isEditing}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="config-btn-save sites-modal__btn"
                    disabled={isEditing || !isEditDirty || !isEditValid}
                  >
                    {isEditing ? (
                      <>
                        <span className="config-btn-spinner" aria-hidden="true" />
                        <span>Guardando…</span>
                      </>
                    ) : (
                      <span>Guardar cambios</span>
                    )}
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
