/**
 * TurnoShift — Títulos centralizados por ruta para la pestaña del navegador y cabecera.
 */

export const APP_BRAND_NAME = 'TurnoShift';

export interface RouteTitleEntry {
  readonly path: string;
  readonly section: string;
}

export const ROUTE_SECTION_TITLES: readonly RouteTitleEntry[] = [
  { path: '/acceso', section: 'Iniciar sesión' },
  { path: '/login', section: 'Iniciar sesión' },
  { path: '/setup', section: 'Configurar acceso' },
  { path: '/acceso-restringido', section: 'Acceso restringido' },
  { path: '/app/inicio', section: 'Inicio' },
  { path: '/app/planificacion', section: 'Planificación' },
  { path: '/app/asistencia', section: 'Asistencia' },
  { path: '/app/turnos-abiertos', section: 'Turnos abiertos' },
  { path: '/app/ausencias', section: 'Ausencias' },
  { path: '/app/solicitudes-ausencia', section: 'Ausencias' },
  { path: '/app/intercambios', section: 'Intercambios' },
  { path: '/app/indisponibilidades', section: 'Indisponibilidades' },
  { path: '/app/puestos', section: 'Puestos' },
  { path: '/app/equipo', section: 'Equipo' },
  { path: '/app/configuracion', section: 'Configuración' },
  { path: '/app/mi-horario', section: 'Mi horario' },
] as const;

function normalizeRoutePath(rawPath: string): string {
  const clean = rawPath.split('?')[0].split('#')[0].trim();
  if (clean.length > 1 && clean.endsWith('/')) {
    return clean.slice(0, -1);
  }
  return clean || '/';
}

/**
 * Obtiene el nombre de sección asociado a una ruta del proyecto, o null si no hay coincidencia.
 */
export function getRouteSectionTitle(rawPath: string): string | null {
  const normalized = normalizeRoutePath(rawPath);
  const match = ROUTE_SECTION_TITLES.find(
    (entry) => normalized === entry.path || normalized.startsWith(`${entry.path}/`)
  );
  return match ? match.section : null;
}

/**
 * Construye el título de la pestaña con formato «Sección · TurnoShift»,
 * o «TurnoShift» como valor por defecto.
 */
export function getDocumentTitle(rawPath: string): string {
  const section = getRouteSectionTitle(rawPath);
  return section ? `${section} · ${APP_BRAND_NAME}` : APP_BRAND_NAME;
}
