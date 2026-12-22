import { useEffect, useRef, type ReactNode } from 'react';
import { Anvil, ArrowUpRight, Axe, Bone, BowArrow, Check, ChevronRight, CircleDot, Compass, Earth, Feather, Flame, Footprints, Hammer,
  Landmark, Leaf, Moon, Pickaxe, Shield, Sun, Swords, Waves, Wheat, X, type LucideIcon } from 'lucide-react';
import type { Monitor } from './monitor';
import type { Profile } from './data';

const marks: Record<string, [LucideIcon, string]> = {
  Atlas: [Earth, '#90c3ad'], Athena: [Landmark, '#d9b681'], Apollo: [Sun, '#dca265'],
  Hephaestus: [Anvil, '#c18e76'], Hades: [Moon, '#b3a8d7'], Demeter: [Wheat, '#adbf7e'],
  Artemis: [BowArrow, '#83baab'], Ares: [Swords, '#d6887b'], Hermes: [Feather, '#94b0cf'], Poseidon: [Waves, '#81baca'],
  Iris: [Compass, '#c9a1dc'], Daedalus: [Hammer, '#dbb583'], Persephone: [Leaf, '#87c486'],
  Orion: [Pickaxe, '#9eb6e1'], Hestia: [Flame, '#eea482'],
  bot16: [Hammer, '#9cb8ce'], bot17: [Axe, '#83bd91'], bot18: [Pickaxe, '#b4b3af'],
  bot19: [Landmark, '#e3cc8e'], bot20: [Footprints, '#8db8e4'], bot21: [Wheat, '#e3a368'],
  bot22: [Hammer, '#ca9585'], bot23: [Compass, '#99cacf'], bot24: [Anvil, '#d3b3d9'],
  bot25: [Pickaxe, '#b7d582'],
};
export const hue = (slot: string) => marks[slot]?.[1] ?? '#becad1';
export function Mark({ slot, large = false }: { slot: string; large?: boolean }) {
  const Icon = marks[slot]?.[0] ?? Compass;
  const color = hue(slot);
  return <span className={'mark' + (large ? ' large' : '')} style={{ color, backgroundColor: color + '17' }}>
    <Icon size={large ? 26 : 16} />
  </span>;
}

export function StateTag({ text, tone = '' }: { text: string; tone?: string }) {
  return <span className={'tag ' + tone}><i />{text}</span>;
}

export function ServerState({ monitor: m }: { monitor: Monitor }) {
  if (m.file) return <StateTag text="Snapshot" tone="amber" />;
  if (!m.native) return <StateTag text="Read only" />;
  if (m.fault) return <StateTag text="Unavailable" tone="danger" />;
  if (m.host?.phase === 'external') return <StateTag text="External" tone="amber" />;
  if (m.active) return <StateTag text="Online" tone="good" />;
  if (m.host?.phase === 'running') return <StateTag text="Waiting for data" tone="amber" />;
  const phase = m.host?.phase;
  return <StateTag text={phase === 'stopped' ? 'Offline' : phase ?? 'Connecting'}
    tone={phase === 'failed' ? 'danger' : phase !== 'stopped' ? 'amber' : ''} />;
}

export function AgentStatus({ profile }: { profile: Profile }) {
  if (profile.online == null) return <StateTag text="Unknown" />;
  return <StateTag text={profile.online ? 'Online' : 'Offline'} tone={profile.online ? 'good' : ''} />;
}

export function EventIcon({ detail, status }: { detail: string; status: string }) {
  const task = detail.toLowerCase();
  const Icon = status === 'failed' ? X : /gather|harvest/.test(task) ? Axe : /craft|build|place/.test(task) ? Hammer
    : /survival|combat/.test(task) ? Shield : /food|eat/.test(task) ? Leaf : /join|spawn/.test(task) ? ArrowUpRight
    : /death|died/.test(task) ? Bone : /heat|smelt/.test(task) ? Flame : /follow|move/.test(task) ? Footprints
    : status === 'succeeded' ? Check : CircleDot;
  return <span className={'event-icon ' + (status === 'failed' ? 'danger' : status === 'succeeded' ? 'good' : '')}><Icon size={15} /></span>;
}

export function More({ children, onClick }: { children: ReactNode; onClick: () => void }) {
  return <button className="more" onClick={onClick}>{children}<ChevronRight size={14} /></button>;
}

export function Modal({ title, children, close, drawer = false, busy = false }: {
  title: string; children: ReactNode; close: () => void; drawer?: boolean; busy?: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return <dialog ref={ref} className={drawer ? 'drawer' : ''} aria-label={title}
    onCancel={event => { event.preventDefault(); if (!busy) close(); }}
    onClick={event => { if (event.target === ref.current && !busy) close(); }}>
    <div className="dialog-body">
      <div className="panel-title"><h2>{title}</h2><button className="icon" aria-label="Close" disabled={busy} onClick={close}><X /></button></div>
      {children}
    </div>
  </dialog>;
}

export function Empty({ icon: Icon, title, children }: { icon: LucideIcon; title: string; children: ReactNode }) {
  return <div className="empty"><Icon size={27} /><strong>{title}</strong><div>{children}</div></div>;
}

/** Original pen-and-ink mountain illustration for the unconnected state. No simulated map data. */
export function Mountain() {
  const ridges = [
    [[0, 230], [125, 158], [187, 187], [301, 86], [375, 149], [441, 104], [537, 168], [620, 113], [720, 192]],
    [[0, 209], [152, 172], [241, 188], [341, 124], [410, 44], [437, 80], [466, 94], [538, 176], [597, 204], [720, 157]],
    [[0, 238], [71, 195], [188, 203], [262, 179], [331, 213], [386, 190], [437, 212], [610, 135], [720, 220]],
    [[0, 280], [77, 209], [191, 217], [254, 199], [284, 219], [393, 247], [486, 218], [526, 241], [720, 208]],
  ];
  return <svg className="mountain" viewBox="0 0 720 296" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
    <defs>
      <pattern id="grain" width="13" height="13" patternUnits="userSpaceOnUse"><circle cx="1" cy="1" r=".55" fill="#ceba8b" opacity=".5" /></pattern>
      <linearGradient id="veil"><stop stopColor="#191b1c" /><stop offset="1" stopColor="#191b1c" stopOpacity="0" /></linearGradient>
    </defs>
    <rect width="720" height="296" fill="#1c2020" /><rect width="720" height="296" fill="url(#grain)" />
    <g fill="none" stroke="#d1af71" strokeWidth=".7">
      {[56, 65, 89, 119].map((r, i) => <circle key={r} cx="509" cy="116" r={r} opacity={.48 - i * .105} />)}
      {Array.from({ length: 34 }, (_, n) => {
        const y = n * 3 - 48, dx = Math.sqrt(Math.max(0, 2401 - y * y));
        return <path key={n} d={`M${509 - dx} ${116 + y}h${2 * dx}`} opacity=".56"/>;
      })}
      <path d="M509 8v46m-4-28h10m-5-6 1 5 5 1-5 1-1 5-1-5-5-1 5-1zM278 116h407" opacity=".7" />
    </g>
    {ridges.map((points, layer) => {
      const coords: string[] = [];
      for (let x = 0, seg = 0; x <= 720; x += 2) {
        if (x > points[seg + 1]![0]!) seg++;
        const [a, b] = points[seg]! as [number, number], [c, d] = points[seg + 1]! as [number, number];
        const y = b + (d - b) * (x - a) / (c - a) + Math.sin(x * .17) * 1.4 + Math.cos(x * 1.9) * 1.9 + Math.sin(x * .52);
        coords.push(x + ',' + y.toFixed(1));
      }
      return <g key={layer}><polygon fill={['#303230', '#262825', '#202523', '#171b1c'][layer]}
        points={coords.join(' ') + ' 720,300 0,300'} />
        {Array.from({ length: layer === 1 ? 33 : 23 }, (_, n) =>
          <polyline key={n} points={coords.join(' ')} transform={`translate(${-n * 1.8} ${n * 3.2})`}
            stroke={layer < 2 ? '#eac685' : '#8dada1'} fill="none" strokeWidth={n === 0 ? '.9' : '.65'}
            opacity={n === 0 ? .72 : .34 - n / 100} />)}
      </g>;
    })}
    <rect x="0" width="360" height="296" fill="url(#veil)" />
  </svg>;
}
