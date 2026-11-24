import { useId, useMemo, useRef, useState } from 'react';
import { Button, type ButtonProps } from 'antd';

export type TrendPoint = {
  day: string;
  count: number;
  failed: number;
};

function smoothPath(points: Array<{ x: number; y: number }>): string {
  if (points.length === 0) return '';
  if (points.length === 1) return `M ${points[0].x} ${points[0].y}`;

  let path = `M ${points[0].x} ${points[0].y}`;
  for (let index = 0; index < points.length - 1; index += 1) {
    const p0 = points[index - 1] ?? points[index];
    const p1 = points[index];
    const p2 = points[index + 1];
    const p3 = points[index + 2] ?? p2;
    const cp1x = p1.x + (p2.x - p0.x) / 6;
    const cp1y = p1.y + (p2.y - p0.y) / 6;
    const cp2x = p2.x - (p3.x - p1.x) / 6;
    const cp2y = p2.y - (p3.y - p1.y) / 6;
    path += ` C ${cp1x} ${cp1y}, ${cp2x} ${cp2y}, ${p2.x} ${p2.y}`;
  }
  return path;
}

export function TraceTrendChart({ points }: { points: TrendPoint[] }) {
  const gradientId = useId().replace(/:/g, '');
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const width = 840;
  const height = 280;
  const pad = { top: 24, right: 28, bottom: 38, left: 44 };
  const innerWidth = width - pad.left - pad.right;
  const innerHeight = height - pad.top - pad.bottom;
  const maxCount = Math.max(...points.map((point) => point.count), 1);

  const chartPoints = useMemo(
    () =>
      points.map((point, index) => ({
        x: pad.left + (points.length === 1 ? innerWidth / 2 : (index / (points.length - 1)) * innerWidth),
        y: pad.top + innerHeight - (point.count / maxCount) * innerHeight
      })),
    [points, innerHeight, innerWidth, maxCount]
  );

  const linePath = smoothPath(chartPoints);
  const areaPath =
    chartPoints.length > 0
      ? `${linePath} L ${chartPoints[chartPoints.length - 1].x} ${pad.top + innerHeight} L ${chartPoints[0].x} ${pad.top + innerHeight} Z`
      : '';
  const ticks = Array.from({ length: 4 }, (_, index) => Math.round((maxCount / 3) * index));
  const labelIndexes = Array.from(
    new Set([0, Math.floor((points.length - 1) / 2), points.length - 1].filter((index) => index >= 0))
  );
  const activePoint = activeIndex == null ? null : chartPoints[activeIndex];
  const activeData = activeIndex == null ? null : points[activeIndex];

  return (
    <div
      className="trace-trend-chart"
      onMouseMove={(event) => {
        if (points.length === 0) return;
        const rect = event.currentTarget.getBoundingClientRect();
        const x = ((event.clientX - rect.left) / rect.width) * width;
        const ratio = Math.min(1, Math.max(0, (x - pad.left) / innerWidth));
        setActiveIndex(Math.round(ratio * Math.max(0, points.length - 1)));
      }}
      onMouseLeave={() => setActiveIndex(null)}
    >
      <svg viewBox={`0 0 ${width} ${height}`} role="img" aria-label="请求趋势图">
        <defs>
          <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="var(--accent)" stopOpacity="0.34" />
            <stop offset="100%" stopColor="var(--accent)" stopOpacity="0.02" />
          </linearGradient>
        </defs>

        {ticks.map((tick) => {
          const y = pad.top + innerHeight - (tick / maxCount) * innerHeight;
          return (
            <g key={tick}>
              <line
                x1={pad.left}
                x2={width - pad.right}
                y1={y}
                y2={y}
                stroke="var(--line-subtle)"
                strokeDasharray="4 6"
              />
              <text x={pad.left - 10} y={y + 4} textAnchor="end" className="trace-chart-axis">
                {tick}
              </text>
            </g>
          );
        })}

        {areaPath && <path d={areaPath} fill={`url(#${gradientId})`} />}
        {linePath && (
          <path
            d={linePath}
            fill="none"
            stroke="var(--accent)"
            strokeWidth="2.4"
            strokeLinecap="round"
          />
        )}

        {activePoint && activeData && (
          <g>
            <line
              x1={activePoint.x}
              x2={activePoint.x}
              y1={pad.top}
              y2={pad.top + innerHeight}
              stroke="var(--accent)"
              strokeDasharray="3 5"
              opacity="0.55"
            />
            <circle
              cx={activePoint.x}
              cy={activePoint.y}
              r="5"
              fill="var(--surface-card)"
              stroke="var(--accent)"
              strokeWidth="2.5"
            />
          </g>
        )}

        {labelIndexes.map((index) => (
          <text
            key={points[index]?.day}
            x={chartPoints[index]?.x}
            y={height - 12}
            textAnchor="middle"
            className="trace-chart-axis"
          >
            {points[index]?.day.slice(5)}
          </text>
        ))}
      </svg>

      {activePoint && activeData && (
        <div
          className="trace-trend-tooltip"
          style={{
            left: `${(activePoint.x / width) * 100}%`,
            top: `${(activePoint.y / height) * 100}%`
          }}
        >
          <strong>{activeData.day}</strong>
          <span>请求 {activeData.count.toLocaleString('zh-CN')}</span>
          {activeData.failed > 0 && <span>失败 {activeData.failed.toLocaleString('zh-CN')}</span>}
        </div>
      )}
    </div>
  );
}

export type DonutSegment = {
  label: string;
  value: number;
  color: string;
};

export function TraceDonutChart({
  segments,
  centerValue
}: {
  segments: DonutSegment[];
  centerValue: string;
}) {
  const total = segments.reduce((sum, segment) => sum + segment.value, 0);
  const radius = 66;
  const circumference = 2 * Math.PI * radius;
  let accumulated = 0;

  return (
    <div className="trace-donut">
      <div className="trace-donut__chart">
        <svg viewBox="0 0 180 180" role="img" aria-label="请求状态分布">
          <circle
            cx="90"
            cy="90"
            r={radius}
            fill="none"
            stroke="var(--line-subtle)"
            strokeWidth="17"
          />
          {segments.map((segment) => {
            const length = total > 0 ? (segment.value / total) * circumference : 0;
            const offset = accumulated;
            accumulated += length;
            return (
              <circle
                key={segment.label}
                cx="90"
                cy="90"
                r={radius}
                fill="none"
                stroke={segment.color}
                strokeWidth="17"
                strokeLinecap="round"
                strokeDasharray={`${length} ${circumference - length}`}
                strokeDashoffset={-offset}
                transform="rotate(-90 90 90)"
              />
            );
          })}
          <text x="90" y="86" textAnchor="middle" className="trace-donut__value">
            {centerValue}
          </text>
          <text x="90" y="106" textAnchor="middle" className="trace-donut__label">
            成功率
          </text>
        </svg>
      </div>

      <div className="trace-donut__legend">
        {segments.map((segment) => (
          <div key={segment.label} className="trace-donut__legend-item">
            <span className="trace-donut__dot" style={{ background: segment.color }} />
            <span>{segment.label}</span>
            <strong>{segment.value.toLocaleString('zh-CN')}</strong>
            <small>{total > 0 ? `${Math.round((segment.value / total) * 100)}%` : '0%'}</small>
          </div>
        ))}
      </div>
    </div>
  );
}

export function MagneticButton({ children, className, ...props }: ButtonProps) {
  const ref = useRef<HTMLButtonElement>(null);
  const reset = () => {
    if (ref.current) ref.current.style.transform = '';
  };

  return (
    <Button
      {...props}
      ref={ref}
      className={`trace-magnetic-button ${className ?? ''}`}
      onMouseMove={(event) => {
        props.onMouseMove?.(event);
        const rect = event.currentTarget.getBoundingClientRect();
        const x = ((event.clientX - rect.left) / rect.width - 0.5) * 2;
        const y = ((event.clientY - rect.top) / rect.height - 0.5) * 2;
        event.currentTarget.style.transform = `translate(${x * 3}px, ${y * 3}px)`;
      }}
      onMouseLeave={(event) => {
        props.onMouseLeave?.(event);
        reset();
      }}
    >
      {children}
    </Button>
  );
}
