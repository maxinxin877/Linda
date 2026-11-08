/** 活动状态图标。几何取自对话页同一套 Lucide 路径，保证两处视觉一致 */
export type WorkStatus = 'reasoning' | 'searching' | 'using_tool';

const ICONS: Record<WorkStatus, { paths: string[]; circles?: Array<[number, number, number]> }> = {
  reasoning: {
    paths: [
      'M12 13h4',
      'M12 18h6a2 2 0 0 1 2 2v1',
      'M12 8h8',
      'M12 9a4.17 4.17 0 0 1-3 4',
      'M16 8V5a2 2 0 0 1 2-2',
      'M6 18a4 4 0 0 1-2-7.465',
      'M6.004 5.125a4 4 0 0 0-2.526 5.77',
      'M6.294 6.294A3 3 0 1 1 12 5v13a4 4 0 1 1-7.967-.518'
    ],
    circles: [
      [16, 13, 0.5],
      [18, 3, 0.5],
      [20, 21, 0.5],
      [20, 8, 0.5]
    ]
  },
  searching: {
    paths: [
      'M12 5v16',
      'M20.001 19A2 2 0 0 0 22 17V5a2 2 0 0 0-1.999-2L16 3.002A5 5 0 0 0 12 5a5 5 0 0 0-4-2H4a2 2 0 0 0-2 2v12a2 2 0 0 0 1.999 2H8a5 5 0 0 1 4 2 5 5 0 0 1 4-2z'
    ]
  },
  using_tool: {
    paths: [
      'M6.3 20.3a2.4 2.4 0 0 0 3.4 0L12 18l-6-6-2.3 2.3a2.4 2.4 0 0 0 0 3.4Z',
      'm2 22 3-3',
      'M7.5 13.5 10 11',
      'M10.5 16.5 13 14',
      'm18 3-4 4h6l-4 4'
    ]
  }
};

export function WorkStatusIcon({ status }: { status: WorkStatus }) {
  const icon = ICONS[status];
  return (
    <svg
      className="preview-status-icon"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {icon.paths.map((path) => (
        <path key={path} d={path} />
      ))}
      {icon.circles?.map(([cx, cy, r]) => (
        <circle key={`${cx}-${cy}`} cx={cx} cy={cy} r={r} fill="currentColor" stroke="none" />
      ))}
    </svg>
  );
}

/** 进行中的图标会有一道沿描边流动的光，静态图标看不出「还在跑」 */
export function AnimatedStatusIcon({
  status,
  animated
}: {
  status: WorkStatus;
  animated: boolean;
}) {
  const icon = ICONS[status];

  return (
    <span className={`preview-status-wrap${animated ? ' preview-status-wrap--active' : ''}`}>
      <WorkStatusIcon status={status} />
      {animated && (
        <svg
          className="preview-status-pulse"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          {icon.paths.map((path) => (
            <path key={path} d={path} />
          ))}
        </svg>
      )}
    </span>
  );
}
