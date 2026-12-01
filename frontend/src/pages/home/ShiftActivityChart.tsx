import { useEffect, useState } from 'react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  LabelList,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis
} from 'recharts';

export interface ShiftActivityDay {
  date: string;
  dayName: string;
  dayShort: string;
  dayNumber: string;
  dayIndex: number;
  count: number;
}

interface ShiftActivityChartProps {
  days: ShiftActivityDay[];
  todayDate: string;
  chartKey: string;
}

export interface ChartDatum extends ShiftActivityDay {
  isToday: boolean;
  barColor: string;
  fullDateLabel: string;
  shiftsLabel: string;
}

/**
 * Paleta estable por día dentro de la familia lila / violeta / índigo / azul suave.
 * El color es puramente visual por columna y no codifica categorías ni estados.
 * El violeta intenso (#5d5fef) se reserva exclusivamente para el día actual («Hoy»).
 */
export const DAY_PALETTE = [
  '#b9aaf2', // Lun: lavanda
  '#95a4f4', // Mar: índigo suave
  '#8ab6f2', // Mié: azul suave
  '#a796eb', // Jue: violeta suave
  '#9eaef5', // Vie: azul índigo
  '#c5b8f6', // Sáb: lavanda claro
  '#8fb1ec'  // Dom: azul sereno
] as const;

export const TODAY_BAR_COLOR = '#5d5fef';

function formatFullSpanishDate(dateStr: string): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  if (!y || !m || !d) return dateStr;
  const formatted = new Intl.DateTimeFormat('es-PE', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    timeZone: 'UTC'
  }).format(new Date(Date.UTC(y, m - 1, d, 12, 0, 0)));
  return formatted.charAt(0).toUpperCase() + formatted.slice(1);
}

export function formatShiftsCountLabel(count: number): string {
  return count === 1 ? '1 turno' : `${count} turnos`;
}

export function getDayBarColor(dayIndex: number, isToday: boolean): string {
  if (isToday) return TODAY_BAR_COLOR;
  const normalized = ((dayIndex % DAY_PALETTE.length) + DAY_PALETTE.length) % DAY_PALETTE.length;
  return DAY_PALETTE[normalized];
}

export function buildShiftActivityChartData(
  days: ShiftActivityDay[],
  todayDate: string
): ChartDatum[] {
  return days.map((day) => {
    const isToday = day.date === todayDate;
    return {
      ...day,
      isToday,
      barColor: getDayBarColor(day.dayIndex, isToday),
      fullDateLabel: formatFullSpanishDate(day.date),
      shiftsLabel: formatShiftsCountLabel(day.count)
    };
  });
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

interface CustomBarShapeProps {
  x?: number;
  y?: number;
  width?: number;
  height?: number;
  fill?: string;
  payload?: ChartDatum;
}

function ShiftBarShape({
  x = 0,
  y = 0,
  width = 0,
  height = 0,
  fill = DAY_PALETTE[0],
  payload
}: CustomBarShapeProps) {
  const count = payload?.count ?? 0;
  const isToday = Boolean(payload?.isToday);

  if (count <= 0 || height <= 0) {
    // Marcador discreto sobre la línea base para días con 0 turnos (ninguna barra con altura positiva)
    const markerWidth = Math.min(12, Math.max(8, width * 0.32));
    const markerX = x + (width - markerWidth) / 2;
    const markerY = y - 2;
    return (
      <rect
        x={markerX}
        y={markerY}
        width={markerWidth}
        height={2.5}
        rx={1.25}
        fill={isToday ? TODAY_BAR_COLOR : '#c8c3e2'}
        opacity={isToday ? 0.85 : 0.9}
      />
    );
  }

  const barWidth = Math.min(34, Math.max(16, width * 0.78));
  const barX = x + (width - barWidth) / 2;
  const radius = Math.min(10, barWidth / 2, height);

  const path = [
    `M ${barX},${y + height}`,
    `L ${barX},${y + radius}`,
    `Q ${barX},${y} ${barX + radius},${y}`,
    `L ${barX + barWidth - radius},${y}`,
    `Q ${barX + barWidth},${y} ${barX + barWidth},${y + radius}`,
    `L ${barX + barWidth},${y + height}`,
    'Z'
  ].join(' ');

  return <path d={path} fill={fill} />;
}

interface CustomTickProps {
  x?: number;
  y?: number;
  payload?: { value: string };
  dataByDate: Map<string, ChartDatum>;
}

function ShiftDayTick({ x = 0, y = 0, payload, dataByDate }: CustomTickProps) {
  const item = payload?.value ? dataByDate.get(payload.value) : undefined;
  if (!item) return null;

  return (
    <g transform={`translate(${x},${y})`}>
      {item.isToday && (
        <>
          <rect
            x={-18}
            y={1}
            width={36}
            height={30}
            rx={8}
            fill="#ededfc"
            stroke="#c7c8fa"
            strokeWidth={1}
          />
          <circle cx={0} cy={35} r={2.2} fill={TODAY_BAR_COLOR} />
        </>
      )}
      <text
        x={0}
        y={13}
        textAnchor="middle"
        fill={item.isToday ? '#3730a3' : '#4a4668'}
        fontSize={11}
        fontWeight={item.isToday ? 700 : 600}
      >
        <tspan x={0} dy={0}>
          {item.dayShort}
        </tspan>
        <tspan x={0} dy={12.5} fontSize={10.5} fill={item.isToday ? '#4f46e5' : '#5e5a7a'}>
          {item.dayNumber}
        </tspan>
      </text>
    </g>
  );
}

interface CustomValueLabelProps {
  x?: number | string;
  y?: number | string;
  width?: number | string;
  value?: unknown;
  index?: number;
  data: ChartDatum[];
}

function ShiftValueLabel({ x = 0, y = 0, width = 0, value, index = 0, data }: CustomValueLabelProps) {
  const numX = Number(x);
  const numY = Number(y);
  const numW = Number(width);
  const item = data[index];
  const count = Number(value ?? item?.count ?? 0);
  const isToday = Boolean(item?.isToday);

  return (
    <text
      x={numX + numW / 2}
      y={count === 0 ? numY - 7 : numY - 6}
      textAnchor="middle"
      fontSize={10.5}
      fontWeight={isToday || count > 0 ? 700 : 600}
      fill={count === 0 ? (isToday ? '#4f46e5' : '#8581a1') : isToday ? '#3730a3' : '#4a4668'}
      style={{ fontVariantNumeric: 'tabular-nums' }}
    >
      {count}
    </text>
  );
}

interface CustomTooltipProps {
  active?: boolean;
  payload?: Array<{ payload: ChartDatum }>;
}

function ShiftActivityTooltip({ active, payload }: CustomTooltipProps) {
  if (!active || !payload || payload.length === 0) return null;
  const item = payload[0]?.payload;
  if (!item) return null;

  return (
    <div className="ops-home__chart-tooltip" role="status">
      <div className="ops-home__chart-tooltip-header">
        <span className="ops-home__chart-tooltip-date">{item.fullDateLabel}</span>
        {item.isToday && <span className="ops-home__chart-tooltip-badge">Hoy</span>}
      </div>
      <div className="ops-home__chart-tooltip-value">
        <span
          className="ops-home__chart-tooltip-dot"
          style={{ backgroundColor: item.count === 0 ? '#c8c3e2' : item.barColor }}
          aria-hidden="true"
        />
        <strong>{item.shiftsLabel}</strong>
        <span className="ops-home__chart-tooltip-hint">
          {item.count === 0 ? 'Sin inicios programados' : 'publicados'}
        </span>
      </div>
    </div>
  );
}

export function ShiftActivityChart({ days, todayDate, chartKey }: ShiftActivityChartProps) {
  const prefersReducedMotion = usePrefersReducedMotion();
  const data = buildShiftActivityChartData(days, todayDate);
  const dataByDate = new Map(data.map((d) => [d.date, d]));
  const maxCount = Math.max(0, ...data.map((d) => d.count));

  return (
    <div className="ops-home__recharts-shell">
      <div
        key={chartKey}
        className={
          prefersReducedMotion
            ? 'ops-home__recharts-canvas'
            : 'ops-home__recharts-canvas ops-home__recharts-canvas--animate'
        }
        aria-hidden="true"
      >
        <ResponsiveContainer width="100%" height="100%">
          <BarChart
            data={data}
            margin={{ top: 20, right: 6, left: -18, bottom: 10 }}
            barCategoryGap="16%"
          >
            <CartesianGrid
              vertical={true}
              horizontal={true}
              stroke="#eceaf8"
              strokeDasharray="3 3"
            />
            <XAxis
              dataKey="date"
              axisLine={{ stroke: '#e3e1f1' }}
              tickLine={false}
              interval={0}
              height={38}
              tick={(tickProps) => (
                <ShiftDayTick
                  x={Number(tickProps.x)}
                  y={Number(tickProps.y)}
                  payload={tickProps.payload}
                  dataByDate={dataByDate}
                />
              )}
            />
            <YAxis
              allowDecimals={false}
              axisLine={false}
              tickLine={false}
              width={40}
              tick={{ fill: '#6b6787', fontSize: 10.5 }}
              domain={[0, maxCount <= 1 ? 2 : Math.ceil(maxCount * 1.15)]}
            />
            <Tooltip
              cursor={{ fill: 'rgba(93, 95, 239, 0.06)', radius: 8 }}
              content={<ShiftActivityTooltip />}
              allowEscapeViewBox={{ x: false, y: true }}
              wrapperStyle={{ zIndex: 20, maxWidth: 'calc(100vw - 48px)' }}
            />
            <Bar
              dataKey="count"
              isAnimationActive={!prefersReducedMotion}
              animationBegin={0}
              animationDuration={460}
              animationEasing="ease-out"
              shape={(shapeProps: unknown) => <ShiftBarShape {...(shapeProps as CustomBarShapeProps)} />}
            >
              {data.map((entry) => (
                <Cell key={entry.date} fill={entry.barColor} />
              ))}
              <LabelList
                dataKey="count"
                content={(labelProps) => (
                  <ShiftValueLabel
                    x={labelProps.x}
                    y={labelProps.y}
                    width={labelProps.width}
                    value={labelProps.value}
                    index={labelProps.index}
                    data={data}
                  />
                )}
              />
            </Bar>
          </BarChart>
        </ResponsiveContainer>
      </div>

      {/* Resumen accesible para lectores de pantalla */}
      <ol className="ops-home__sr-only" aria-label="Resumen diario de turnos publicados">
        {data.map((day) => (
          <li key={day.date}>
            {day.fullDateLabel}
            {day.isToday ? ' (hoy)' : ''}: {day.shiftsLabel}
          </li>
        ))}
      </ol>
    </div>
  );
}
