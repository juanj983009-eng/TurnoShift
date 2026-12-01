/**
 * TurnoShift — Schedule Planning API (I3.1-c)
 * Métodos para consulta de semana, ciclo de vida de borradores, validación,
 * publicación atómica y consulta personal de horario publicado.
 * Utiliza exclusivamente apiClient y los contratos OpenAPI 3.1.
 */

import { apiClient, downloadBlob } from './client';
import { generateIdempotencyKey } from '../utils/idempotency';
import type {
  WeeklyScheduleStateResponse,
  ScheduleDraftResponse,
  ScheduleDraftDetailResponse,
  CreateScheduleDraftRequest,
  DiscardDraftRequest,
  AddDraftAssignmentRequest,
  UpdateDraftAssignmentRequest,
  RemoveDraftAssignmentRequest,
  ScheduleValidationResponse,
  PublicationPreviewResponse,
  PublishScheduleDraftRequest,
  SchedulePublicationResponse,
  MyWeeklyScheduleResponse,
  PlanningTemplateHeaderResponse,
  PlanningTemplateDetailResponse,
  CreatePlanningTemplateRequest
} from '../types/schedule';

export const scheduleApi = {
  /**
   * Consulta el estado de planificación semanal para la sede especificada.
   * GET /api/v1/schedules/week?weekStart=YYYY-MM-DD&siteId=UUID
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getWeeklySchedule(weekStart: string, siteId: string): Promise<WeeklyScheduleStateResponse> {
    const params = new URLSearchParams({ weekStart, siteId });
    return apiClient<WeeklyScheduleStateResponse>(
      `/schedules/week?${params.toString()}`,
      { method: 'GET' }
    );
  },

  /**
   * Descarga el horario oficial publicado en formato Excel (.xlsx) para la semana y sede indicadas.
   * GET /api/v1/schedules/week/export?weekStart=YYYY-MM-DD&siteId=UUID[&expectedPublicationId=UUID]
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async exportWeeklySchedule(weekStart: string, siteId: string, expectedPublicationId?: string): Promise<void> {
    const params = new URLSearchParams({ weekStart, siteId });
    if (expectedPublicationId) {
      params.set('expectedPublicationId', expectedPublicationId);
    }
    return downloadBlob(
      `/schedules/week/export?${params.toString()}`,
      `horario-semanal-${weekStart}.xlsx`
    );
  },

  /**
   * Consulta el detalle completo de un borrador y sus asignaciones.
   * GET /api/v1/schedule-drafts/{draftId}
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getScheduleDraft(draftId: string): Promise<ScheduleDraftDetailResponse> {
    return apiClient<ScheduleDraftDetailResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}`,
      { method: 'GET' }
    );
  },

  /**
   * Crea un nuevo borrador de planificación semanal.
   * POST /api/v1/schedules/week/drafts
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async createScheduleDraft(
    request: CreateScheduleDraftRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ScheduleDraftResponse> {
    return apiClient<ScheduleDraftResponse>('/schedules/week/drafts', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Descarta de forma terminal un borrador abierto.
   * POST /api/v1/schedule-drafts/{draftId}/discard
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async discardScheduleDraft(
    draftId: string,
    request: DiscardDraftRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ScheduleDraftResponse> {
    return apiClient<ScheduleDraftResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/discard`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Añade una asignación de turno al borrador abierto.
   * POST /api/v1/schedule-drafts/{draftId}/assignments
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async addDraftAssignment(
    draftId: string,
    request: AddDraftAssignmentRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ScheduleDraftDetailResponse> {
    return apiClient<ScheduleDraftDetailResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/assignments`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Modifica una asignación existente en el borrador abierto.
   * PUT /api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async updateDraftAssignment(
    draftId: string,
    draftAssignmentId: string,
    request: UpdateDraftAssignmentRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ScheduleDraftDetailResponse> {
    return apiClient<ScheduleDraftDetailResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/assignments/${encodeURIComponent(draftAssignmentId)}`,
      {
        method: 'PUT',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Elimina una asignación del borrador abierto.
   * POST /api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}/remove
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async removeDraftAssignment(
    draftId: string,
    draftAssignmentId: string,
    request: RemoveDraftAssignmentRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<ScheduleDraftDetailResponse> {
    return apiClient<ScheduleDraftDetailResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/assignments/${encodeURIComponent(draftAssignmentId)}/remove`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Ejecuta la validación determinista del borrador.
   * POST /api/v1/schedule-drafts/{draftId}/validate
   * Requiere rol ADMINISTRADOR o SUPERVISOR y CSRF.
   */
  async validateScheduleDraft(draftId: string): Promise<ScheduleValidationResponse> {
    return apiClient<ScheduleValidationResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/validate`,
      {
        method: 'POST'
      }
    );
  },

  /**
   * Previsualiza la publicación del borrador calculando huella SHA-256 y advertencias.
   * POST /api/v1/schedule-drafts/{draftId}/publication-preview
   * Requiere rol ADMINISTRADOR o SUPERVISOR y CSRF.
   */
  async previewSchedulePublication(draftId: string): Promise<PublicationPreviewResponse> {
    return apiClient<PublicationPreviewResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/publication-preview`,
      {
        method: 'POST'
      }
    );
  },

  /**
   * Publica atómicamente el borrador convirtiéndolo en la publicación vigente.
   * POST /api/v1/schedule-drafts/{draftId}/publish
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async publishScheduleDraft(
    draftId: string,
    request: PublishScheduleDraftRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<SchedulePublicationResponse> {
    return apiClient<SchedulePublicationResponse>(
      `/schedule-drafts/${encodeURIComponent(draftId)}/publish`,
      {
        method: 'POST',
        headers: {
          'Idempotency-Key': idempotencyKey
        },
        body: request
      }
    );
  },

  /**
   * Consulta el horario semanal personal del colaborador autenticado.
   * GET /api/v1/my/schedule?weekStart=YYYY-MM-DD
   * Accesible para ADMINISTRADOR, SUPERVISOR y COLABORADOR (requiere employeeId vinculado).
   */
  async getMyWeeklySchedule(weekStart: string): Promise<MyWeeklyScheduleResponse> {
    return apiClient<MyWeeklyScheduleResponse>(
      `/my/schedule?weekStart=${encodeURIComponent(weekStart)}`,
      { method: 'GET' }
    );
  },

  /**
   * Descarga el horario personal publicado en formato iCalendar (.ics).
   * GET /api/v1/my/schedule/calendar.ics?weekStart=YYYY-MM-DD
   * Accesible para ADMINISTRADOR, SUPERVISOR y COLABORADOR (requiere employeeId vinculado).
   */
  async downloadMyScheduleIcs(weekStart: string): Promise<void> {
    const params = new URLSearchParams({ weekStart });
    return downloadBlob(
      `/my/schedule/calendar.ics?${params.toString()}`,
      `mi-horario-${weekStart}.ics`
    );
  },

  /**
   * Consulta las plantillas de planificación semanal disponibles para la sede especificada.
   * GET /api/v1/planning/templates?siteId=UUID
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getPlanningTemplates(siteId: string): Promise<PlanningTemplateHeaderResponse[]> {
    const params = new URLSearchParams({ siteId });
    return apiClient<PlanningTemplateHeaderResponse[]>(
      `/planning/templates?${params.toString()}`,
      { method: 'GET' }
    );
  },

  /**
   * Consulta el detalle y los turnos de una plantilla de planificación.
   * GET /api/v1/planning/templates/{id}
   * Accesible para ADMINISTRADOR y SUPERVISOR.
   */
  async getPlanningTemplate(id: string): Promise<PlanningTemplateDetailResponse> {
    return apiClient<PlanningTemplateDetailResponse>(
      `/planning/templates/${encodeURIComponent(id)}`,
      { method: 'GET' }
    );
  },

  /**
   * Guarda la distribución de una semana publicada como nueva plantilla.
   * POST /api/v1/planning/templates
   * Requiere rol ADMINISTRADOR o SUPERVISOR, CSRF e Idempotency-Key.
   */
  async createPlanningTemplate(
    request: CreatePlanningTemplateRequest,
    idempotencyKey: string = generateIdempotencyKey()
  ): Promise<PlanningTemplateHeaderResponse> {
    return apiClient<PlanningTemplateHeaderResponse>('/planning/templates', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey
      },
      body: request
    });
  },

  /**
   * Elimina una plantilla de planificación.
   * DELETE /api/v1/planning/templates/{id}
   * Requiere rol ADMINISTRADOR o SUPERVISOR y CSRF.
   */
  async deletePlanningTemplate(id: string): Promise<void> {
    return apiClient<void>(
      `/planning/templates/${encodeURIComponent(id)}`,
      { method: 'DELETE' }
    );
  }
};
