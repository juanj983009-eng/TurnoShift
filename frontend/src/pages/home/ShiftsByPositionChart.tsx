import { useEffect, useId, useState } from 'react';
import { Cell, Pie, PieChart, ResponsiveContainer, Tooltip } from 'recharts';

export interface ShiftPositionInput {
  positionId?: string | null;
  positionNameSnapshot?: string | null;
}

export interface PositionSlice {
  key: string;
  name: string;
  count: number;
  percentage: number;
  color: string;
}

export const POSITION_DONUT_PALETTE = [
  '#5d5fef', // Violeta principal
  '#38a39d', // Verde azulado
  '#f46b94', // Rosa coral
  '#7c8cf8', // Índigo suave
  '#a78bfa', // Lavanda
  '#6094e8'  // Azul sereno
] as const;

const percentFormat = new Intl.NumberFormat('es-PE', { maximumFractionDigits: 1 });

export function buildShiftsByPositionData(shifts: readonly ShiftPositionInput[]): {
  total: number;
  slices: PositionSlice[];
} {
  const counts = new Map<string, { name: string; count: number }>();

  for (const shift of shifts) {
    const rawName = shift.positionNameSnapshot?.trim();
    const name = rawName && rawName.length > 0 ? rawName : 'Sin puesto';
    const key = (shift.positionId?.trim() || name).toLowerCase();
    const existing = counts.get(key);
    if (existing) {
      existing.count += 1;
    } else {
      counts.set(key, { name, count: 1 });
    }
  }

  const total = shifts.length;
  const sorted = Array.from(counts.entries())
    .sort((a, b) => b[1].count - a[1].count || a[1].name.localeCompare(b[1].name, 'es'));

  const slices: PositionSlice[] = sorted.map(([key, item], index) => ({
    key,
    name: item.name,
    count: item.count,
    percentage: total > 0 ? (item.count / total) * 100 : 0,
    color: POSITION_DONUT_PALETTE[index % POSITION_DONUT_PALETTE.length]
  }));

  return { total, slices };
}

function usePrefersReducedMotion(): boolean {
  const [reduced, setReduced] = useState(() =>
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(prefers-reduced-motion: reduce)').matches
      : false
  );

  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mediaQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
    const handleChange = (event: MediaQueryListEvent) => setReduced(event.matches);
    mediaQuery.addEventListener('change', handleChange);
    return () => mediaQuery.removeEventListener('change', handleChange);
  }, []);

  return reduced;
}

interface CustomTooltipProps {
  active?: boolean;
  payload?: Array<{ payload: PositionSlice }>;
}

function PositionTooltip({ active, payload }: CustomTooltipProps) {
  if (!active || !payload || payload.length === 0) return null;
  const item = payload[0]?.payload;
  if (!item) return null;

  return (
    <div className="ops-home__chart-tooltip" role="status">
      <div className="ops-home__chart-tooltip-header">
        <span className="ops-home__chart-tooltip-date">{item.name}</span>
      </div>
      <div className="ops-home__chart-tooltip-value">
        <span
          className="ops-home__chart-tooltip-dot"
          style={{ backgroundColor: item.color }}
          aria-hidden="true"
        />
        <strong>{item.count === 1 ? '1 turno' : `${item.count} turnos`}</strong>
        <span className="ops-home__chart-tooltip-hint">
          {percentFormat.format(item.percentage)}% del total
        </span>
      </div>
    </div>
  );
}

interface ShiftsByPositionChartProps {
  shifts: readonly ShiftPositionInput[];
  chartKey: string;
}

export function ShiftsByPositionChart({ shifts, chartKey }: ShiftsByPositionChartProps) {
  const prefersReducedMotion = usePrefersReducedMotion();
  const patternPrefix = useId().replace(/:/g, '');
  const { total, slices } = buildShiftsByPositionData(shifts);
  const [hoveredKey, setHoveredKey] = useState<string | null>(null);
  const [focusedKey, setFocusedKey] = useState<string | null>(null);

  const activeKey = hoveredKey ?? focusedKey;
  const focusedSlice = focusedKey ? slices.find((s) => s.key === focusedKey) ?? null : null;

  return (
    <div className="ops-home__donut-layout">
      <div className="ops-home__donut-stage">
        <div className="ops-home__donut-canvas" aria-hidden="true">
          <ResponsiveContainer width="100%" height="100%">
            <PieChart key={chartKey}>
              <defs>
                {slices.map((slice, index) => (
                  <pattern
                    key={slice.key}
                    id={`${patternPrefix}-stripe-${index}`}
                    width="7"
                    height="7"
                    patternUnits="userSpaceOnUse"
                    patternTransform="rotate(45)"
                  >
                    <rect width="7" height="7" fill={slice.color} />
                    <line
                      x1="0"
                      y1="0"
                      x2="0"
                      y2="7"
                      stroke="rgba(255, 255, 255, 0.11)"
                      strokeWidth="1"
                    />
                  </pattern>
                ))}
              </defs>
              <Pie
                data={slices}
                dataKey="count"
                nameKey="name"
                cx="50%"
                cy="50%"
                innerRadius="60%"
                outerRadius="88%"
                paddingAngle={slices.length > 1 ? 3 : 0}
                cornerRadius={slices.length > 1 ? 5 : 0}
                isAnimationActive={!prefersReducedMotion}
                animationBegin={0}
                animationDuration={500}
                animationEasing="ease-out"
                onMouseEnter={(_, index) => setHoveredKey(slices[index]?.key ?? null)}
                onMouseLeave={() => setHoveredKey(null)}
              >
                {slices.map((slice, index) => {
                  const isSelected = activeKey === slice.key;
                  const isDimmed = activeKey !== null && !isSelected;
                  return (
                    <Cell
                      key={slice.key}
                      fill={`url(#${patternPrefix}-stripe-${index})`}
                      fillOpacity={isDimmed ? 0.5 : 1}
                      stroke={isSelected ? slice.color : 'none'}
                      strokeWidth={isSelected ? 1.5 : 0}
                      style={{
                        transition: prefersReducedMotion ? 'none' : 'fill-opacity 150ms ease'
                      }}
                    />
                  );
                })}
              </Pie>
              <Tooltip
                content={<PositionTooltip />}
                wrapperStyle={{ zIndex: 20, maxWidth: 'calc(100vw - 48px)' }}
              />
            </PieChart>
          </ResponsiveContainer>
        </div>

        <div className="ops-home__donut-center">
          <strong>{total}</strong>
          <span>{total === 1 ? 'turno' : 'turnos'}</span>
        </div>

        {focusedSlice && !hoveredKey && (
          <div className="ops-home__donut-focus-tooltip" role="status">
            <span
              className="ops-home__chart-tooltip-dot"
              style={{ backgroundColor: focusedSlice.color }}
              aria-hidden="true"
            />
            <span>
              <strong>{focusedSlice.name}:</strong>{' '}
              {focusedSlice.count === 1 ? '1 turno' : `${focusedSlice.count} turnos`} (
              {percentFormat.format(focusedSlice.percentage)}%)
            </span>
          </div>
        )}
      </div>

      <ul className="ops-home__donut-legend" aria-label="Distribución de turnos por puesto">
        {slices.map((slice) => {
          const isSelected = activeKey === slice.key;
          return (
            <li key={slice.key}>
              <button
                type="button"
                className={isSelected ? 'ops-home__donut-legend-btn is-active' : 'ops-home__donut-legend-btn'}
                onMouseEnter={() => setHoveredKey(slice.key)}
                onMouseLeave={() => setHoveredKey(null)}
                onFocus={() => setFocusedKey(slice.key)}
                onBlur={() => setFocusedKey(null)}
                aria-label={`${slice.name}: ${slice.count === 1 ? '1 turno' : `${slice.count} turnos`}, ${percentFormat.format(slice.percentage)}% del total`}
              >
                <span
                  className="ops-home__donut-swatch"
                  style={{ backgroundColor: slice.color }}
                  aria-hidden="true"
                />
                <span className="ops-home__donut-name" title={slice.name}>
                  {slice.name}
                </span>
                <strong className="ops-home__donut-count">{slice.count}</strong>
              </button>
            </li>
          );
        })}
      </ul>

      <ol className="ops-home__sr-only" aria-label="Resumen de turnos publicados por puesto">
        {slices.map((slice) => (
          <li key={slice.key}>
            {slice.name}: {slice.count === 1 ? '1 turno' : `${slice.count} turnos`} (
            {percentFormat.format(slice.percentage)}%)
          </li>
        ))}
      </ol>
    </div>
  );
}
