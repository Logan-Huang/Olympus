import { useState } from 'react';
import { Check, Gauge, Save } from 'lucide-react';
import { humanize, InferenceProfile, ServerProfile } from './data';
import type { Monitor } from './monitor';
import type { Launch } from './runtime';
import { StateTag } from './ui';

type Tier = Launch['profile'];
type Mode = Launch['performance'];

export function Choices<T extends string>({ label, options, selected, choose, disabled }: {
  label: string; options: readonly T[]; selected: T; choose: (choice: T) => void; disabled: boolean;
}) {
  return <div role="group" aria-label={label} className="choices">
    {options.map(choice => <button key={choice} type="button" disabled={disabled} aria-pressed={choice === selected}
      onClick={() => choose(choice)}>{humanize(choice)}</button>)}
  </div>;
}

const limits: Record<Tier, [number, number, number, number, number]> = {
  eco: [1, 15, 2000, 4096, 0], balanced: [2, 16, 50, 4096, 600], maximum: [3, 32, 20, 8192, 900],
};
export function InferenceLimits({ selected, choose, disabled }: {
  selected: Tier; choose: (choice: Tier) => void; disabled: boolean;
}) {
  const [concurrency, capacity, spacing, context, keep] = limits[selected];
  return <>
    <h3>Inference profile</h3>
    <Choices label="Inference profile" options={InferenceProfile.options} selected={selected} choose={choose} disabled={disabled} />
    <dl className="facts">
      <div><dt>Concurrent / total jobs</dt><dd>{concurrency} / {capacity}</dd></div>
      <div><dt>Minimum spacing</dt><dd>{spacing.toLocaleString()} ms</dd></div>
      <div><dt>Context size</dt><dd>{context.toLocaleString()} tokens</dd></div>
      <div><dt>Keep model loaded</dt><dd>{keep ? (keep / 60) + ' min' : 'Unload after use'}</dd></div>
      <div><dt>Warm on startup</dt><dd>{keep ? 'Up to ' + concurrency + ' models' : 'Off'}</dd></div>
    </dl>
  </>;
}

const budgets: Record<Tier, [number, number, number]> = {
  eco: [2, 1, 100], balanced: [10, 3, 20], maximum: [16, 5, 10],
};
function Workload({ selected }: { selected: Mode }) {
  if (selected === 'auto') return <p>Starts in Balanced. Three high-load samples switch to Eco. Twenty low-load samples restore Balanced.</p>;
  const [rays, expansions, ticks] = budgets[selected];
  return <p>{rays} map rays per tick · {expansions} path search {expansions === 1 ? 'step' : 'steps'} per tick · idle decisions every {ticks} ticks</p>;
}

export function ServerBudget({ monitor: m }: { monitor: Monitor }) {
  const saved = m.file ? undefined : m.host?.launch;
  const current = m.data?.profile;
  const selected = current ?? saved?.performance;
  if (!selected) return null;
  return <ProfileSetting key={(current ? 'session' : 'startup') + selected + saved?.targetMspt} monitor={m} selected={selected} launch={saved} />;
}

function ProfileSetting({ monitor: m, selected, launch }: { monitor: Monitor; selected: Mode; launch?: Launch }) {
  const [draft, choose] = useState<Mode>(selected);
  const [targetMspt, threshold] = useState(launch?.targetMspt ?? 38);
  const [error, fail] = useState('');
  const session = !!m.data?.profile;
  const effective = m.data?.effectiveProfile;
  const editable = session ? m.canSend : m.canConfigure;
  const changed = selected !== draft || (!session && targetMspt !== (launch?.targetMspt ?? 38));
  const viewOnly = m.file || !launch || m.host?.phase === 'external';
  async function apply() {
    if (!editable || !changed || !launch) return;
    fail('');
    try {
      if (session) await m.perform({ type: 'profile', profile: draft });
      else await m.configure({ ...launch, performance: draft, targetMspt });
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'Could not apply the server profile.');
    }
  }
  return <section className="panel padded budget">
    <div className="row spread wrap">
      <h2><Gauge size={17}/>Server profile</h2>
      <div className="row wrap">
        <small>{session ? 'Configured' : 'Next launch'} · {humanize(selected)}</small>
        {effective && <StateTag tone="amber" text={'Effective · ' + humanize(effective)} />}
      </div>
    </div>
    {!viewOnly && <div className="row spread wrap">
      <Choices label="Server profile" options={ServerProfile.options} selected={draft} choose={choose} disabled={!editable} />
      <button className="primary" disabled={!editable || !changed} onClick={() => void apply()}>
        {session ? <><Check size={15}/>Apply to session</> : <><Save size={15}/>Save for next launch</>}
      </button>
    </div>}
    <Workload selected={draft}/>
    {!viewOnly && draft === 'auto' && <label className="load-limit">High load · {targetMspt} ms per tick or 90% heap
      {!session && <input type="range" aria-label="High load in milliseconds per tick" min={10} max={50} step={1}
        value={targetMspt} disabled={!editable} onChange={e => threshold(Number(e.currentTarget.value))}/>}
    </label>}
    {!viewOnly && session && <small>Session changes leave the next launch set to {humanize(launch.performance)}. Survival reflexes and existing tasks continue.</small>}
    {error && <div role="alert" className="alert">{error}</div>}
  </section>;
}
