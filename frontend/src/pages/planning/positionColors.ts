export interface PositionTone {
  id: string;
  background: string;
  backgroundHover: string;
  border: string;
  stripBackground: string;
  stripBorder: string;
  dotColor: string;
}

const POSITION_TONES: readonly PositionTone[] = [
  {
    id: 'indigo',
    background: 'linear-gradient(135deg, #686bf7 0%, #5557eb 100%)',
    backgroundHover: 'linear-gradient(135deg, #5c5ff4 0%, #494be0 100%)',
    border: 'rgba(67, 56, 202, 0.25)',
    stripBackground: 'rgba(93, 95, 239, 0.11)',
    stripBorder: 'rgba(93, 95, 239, 0.34)',
    dotColor: '#5557eb'
  },
  {
    id: 'teal',
    background: 'linear-gradient(135deg, #2ca9a2 0%, #1f8e88 100%)',
    backgroundHover: 'linear-gradient(135deg, #259b94 0%, #197f79 100%)',
    border: 'rgba(15, 118, 110, 0.25)',
    stripBackground: 'rgba(31, 142, 136, 0.11)',
    stripBorder: 'rgba(31, 142, 136, 0.34)',
    dotColor: '#1f8e88'
  },
  {
    id: 'rose',
    background: 'linear-gradient(135deg, #ef6693 0%, #dc4a7b 100%)',
    backgroundHover: 'linear-gradient(135deg, #e75585 0%, #cb3b6c 100%)',
    border: 'rgba(190, 24, 93, 0.25)',
    stripBackground: 'rgba(220, 74, 123, 0.11)',
    stripBorder: 'rgba(220, 74, 123, 0.34)',
    dotColor: '#dc4a7b'
  },
  {
    id: 'amber',
    background: 'linear-gradient(135deg, #e58d24 0%, #cc720e 100%)',
    backgroundHover: 'linear-gradient(135deg, #d98018 0%, #ba6508 100%)',
    border: 'rgba(180, 83, 9, 0.25)',
    stripBackground: 'rgba(204, 114, 14, 0.11)',
    stripBorder: 'rgba(204, 114, 14, 0.34)',
    dotColor: '#cc720e'
  },
  {
    id: 'violet',
    background: 'linear-gradient(135deg, #9878f6 0%, #7d5ae8 100%)',
    backgroundHover: 'linear-gradient(135deg, #8b68f3 0%, #6f4bdb 100%)',
    border: 'rgba(109, 40, 217, 0.25)',
    stripBackground: 'rgba(125, 90, 232, 0.11)',
    stripBorder: 'rgba(125, 90, 232, 0.34)',
    dotColor: '#7d5ae8'
  },
  {
    id: 'cobalt',
    background: 'linear-gradient(135deg, #4b83eb 0%, #346ad8 100%)',
    backgroundHover: 'linear-gradient(135deg, #3e76e3 0%, #2b5ec9 100%)',
    border: 'rgba(29, 78, 216, 0.25)',
    stripBackground: 'rgba(52, 106, 216, 0.11)',
    stripBorder: 'rgba(52, 106, 216, 0.34)',
    dotColor: '#346ad8'
  }
];

export const NEUTRAL_GROUP_TONE: PositionTone = {
  id: 'neutral',
  background: 'linear-gradient(135deg, #525874 0%, #3d425c 100%)',
  backgroundHover: 'linear-gradient(135deg, #474d68 0%, #333850 100%)',
  border: 'rgba(61, 66, 92, 0.28)',
  stripBackground: 'rgba(82, 88, 116, 0.09)',
  stripBorder: 'rgba(82, 88, 116, 0.30)',
  dotColor: '#525874'
};

function hashKey(value: string): number {
  let hash = 2166136261;
  for (let i = 0; i < value.length; i++) {
    hash ^= value.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  return hash >>> 0;
}

/**
 * Construye un mapa estable y libre de colisiones de tonos por ID de puesto.
 */
export function buildPositionToneMap(positions: Iterable<{ id: string }>): Map<string, PositionTone> {
  const sortedIds = Array.from(new Set(Array.from(positions, (p) => p.id.trim()).filter(Boolean))).sort();
  const map = new Map<string, PositionTone>();
  sortedIds.forEach((id, index) => {
    map.set(id, POSITION_TONES[index % POSITION_TONES.length]);
  });
  return map;
}

/**
 * Devuelve un tono de color estable de la paleta de TurnoShift para un puesto dado.
 */
export function getPositionTone(
  positionId?: string | null,
  fallbackName?: string | null,
  toneMap?: ReadonlyMap<string, PositionTone>
): PositionTone {
  const trimmedId = positionId?.trim();
  if (trimmedId && toneMap?.has(trimmedId)) {
    return toneMap.get(trimmedId)!;
  }
  const key = (trimmedId || fallbackName?.trim() || 'default').toLowerCase();
  const index = hashKey(key) % POSITION_TONES.length;
  return POSITION_TONES[index];
}
