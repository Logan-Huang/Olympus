import { useState, type ReactNode } from 'react';
import { Archive, ChartLine, CircleHelp, DatabaseBackup, HardDrive, RefreshCw, RotateCcw, Save,
  Settings2, ShieldCheck, Terminal } from 'lucide-react';
import type { Ask } from './Controls';
import { Agreement } from './Agreement';
import type { Monitor } from './monitor';
import type { Maintenance } from './runtime';
import { bytes, dateTime, humanize, timeOf, type Sample } from './data';
import { Empty } from './ui';
import { ServerBudget } from './Profiles';
import { Dependency, WorldOptions } from './Setup';

function Facts({ entries }: { entries: [string, ReactNode][] }) {
  return <dl className="facts">{entries.map(([name, value]) => <div key={name}><dt>{name}</dt><dd>{value}</dd></div>)}</dl>;
}

type Metric = Exclude<keyof Sample, 'time'>;
function Chart({ label, value, name, history, unit, min = 1 }: {
  label: string; value?: number; name: Metric; history: Sample[]; unit: string; min?: number;
}) {
  const rows = history.flatMap(row => {
    const v = row[name];
    return v === undefined ? [] : [{ time: row.time, value: v }];
  });
  const first = rows.at(0)?.time ?? 0, last = rows.at(-1)?.time ?? 0;
  const max = Math.max(min, ...rows.map(row => row.value));
  const precision = name === 'loadedChunks' || name === 'activeTasks' ? 0 : name === 'pathMillis' ? 2 : 1;
  const path = last === first ? '' : rows.map((row, i) => {
    const start = !i || row.time - rows[i - 1]!.time > 6000;
    return (start ? 'M' : 'L') + ((row.time - first) * 440 / (last - first)).toFixed(1) + ' ' + (110 - row.value * 104 / max).toFixed(1);
  }).join(' ');
  return <section className="panel chart">
    <div className="row spread"><h2>{label}</h2><strong>{value == null ? '—' : value.toFixed(precision)} <small>{unit}</small></strong></div>
    {path ? <>
      <div className="plot"><svg viewBox="0 0 440 116" preserveAspectRatio="none" role="img" aria-label={label + ' history'}>
        <path d="M0 6H440M0 32H440M0 58H440M0 84H440M0 110H440" stroke="var(--line)" />
        <path d={path} fill="none" stroke="var(--amber)" strokeWidth="1.7" strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
      </svg><span>{max.toFixed(precision)}</span></div>
      <div className="row spread"><time>{timeOf(first)}</time><time>{timeOf(last)}</time></div>
    </> : <p className="chart-note">{value == null ? 'No data available' : 'One reading · history requires live sampling'}</p>}
  </section>;
}

export function Performance({ monitor: m }: { monitor: Monitor }) {
  const [duration, choose] = useState(5);
  const [term, search] = useState('');
  const rows = m.history.filter(s => s.time >= m.now - duration * 60_000);
  const system = !m.file && m.host?.metrics;
  const logs = m.host?.logs.filter(line => line.toLowerCase().includes(term.toLowerCase())) ?? [];
  return <>
    <ServerBudget monitor={m}/>
    <div className="row spread"><span className="row muted"><ChartLine size={16} />{m.file ? 'Recorded readings' : 'Current desktop session'}</span>
      {!m.file && m.native && <select aria-label="History window" value={duration} onChange={event => choose(Number(event.target.value))}>
        {[1, 5, 15].map(n => <option key={n} value={n}>Last {n} min</option>)}</select>}</div>
    {!m.data && !system && <section className="panel blank"><Empty icon={ChartLine} title="No samples available">
      Performance history is collected while the desktop app is open.</Empty></section>}
    <div className="charts">
      {m.data && <>
        <Chart name="tps" label="Tick rate" unit="TPS" min={20} history={rows} value={m.data.tps}/>
        <Chart name="mspt" label="Mean tick duration" unit="ms" history={rows} value={m.data.mspt}/>
        <Chart name="heap" label="Java heap" unit="MiB" min={m.data.maxHeapMiB} history={rows} value={m.data.heapMiB}/>
        {m.data.pathMillis != null && <Chart name="pathMillis" label="Pathfinding" unit="ms / sample" history={rows} value={m.data.pathMillis}/>}
        {m.data.loadedChunks != null && <Chart name="loadedChunks" label="Loaded chunks" unit="" history={rows} value={m.data.loadedChunks}/>}
        {m.data.activeTasks != null && <Chart name="activeTasks" label="Active tasks" unit="" history={rows} value={m.data.activeTasks}/>}
      </>}
      {system && <>
        <Chart name="cpu" label="Host CPU" unit="%" min={100} history={rows} value={system.cpuPercent}/>
        <Chart name="memory" label="Host memory" unit="GiB" min={system.totalMemoryBytes / (1024 ** 3)} history={rows} value={system.usedMemoryBytes / (1024 ** 3)}/>
        {system.gpu && <Chart name="gpu" label={system.gpu.source === 'NVIDIA 0' ? 'NVIDIA GPU 0' : 'Host GPU'} unit="%" min={100} history={rows} value={system.gpu.percent}/>}
        {system.gpu?.vramUsedBytes != null && system.gpu.vramTotalBytes != null &&
          <Chart name="vram" label="GPU 0 memory" unit="GiB" history={rows}
            min={system.gpu.vramTotalBytes / (1024 ** 3)} value={system.gpu.vramUsedBytes / (1024 ** 3)}/>}
      </>}
    </div>
    {system && <small>Host counters include other apps.{system.gpu ? (system.gpu.source === 'IOAccelerator'
      ? ' The first system accelerator reports utilization only.' : ' Graphics readings cover NVIDIA device 0.')
      : ' No recent GPU counter from the driver.'}</small>}
    {m.native && !m.file && <section className="panel"><div className="panel-title"><h2><Terminal size={16}/>Lifecycle log</h2>
      <input type="search" placeholder="Find in log" aria-label="Filter lifecycle log" value={term} onChange={event => search(event.target.value)} /></div>
      <pre className="logs">{logs.toReversed().join('\n') || (term ? 'No matches.' : 'Waiting for server output.')}</pre></section>}
  </>;
}

function Preferences({ monitor: m, saved }: { monitor: Monitor; saved: Maintenance }) {
  const [draft, update] = useState(saved);
  const [error, fail] = useState('');
  const changed = draft.backupOnStop !== saved.backupOnStop || draft.background !== saved.background ||
    draft.keepAutomatic !== saved.keepAutomatic;
  async function save() {
    if (!changed || !m.canConfigure) return;
    fail('');
    try {
      await m.savePreferences(draft);
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'Could not save desktop preferences.');
    }
  }
  return <section className="panel padded preferences">
    <div className="row spread wrap">
      <h2><Settings2 size={17}/>Desktop preferences</h2>
      <div className="row wrap">
        {!m.stopped && <small>Stop the server to edit.</small>}
        <button disabled={!m.canConfigure || !changed} className="primary" onClick={() => void save()}>
          <Save size={14}/>Save preferences</button>
      </div>
    </div>
    <label>
      <input type="checkbox" checked={draft.backupOnStop} disabled={!m.canConfigure}
        onChange={event => update({ ...draft, backupOnStop: event.currentTarget.checked })}/>
      <span>Back up after every clean server stop
        <small>Includes this world and all controller memories across worlds, when present. The default keeps every copy.</small>
      </span>
    </label>
    {draft.backupOnStop && <label>
      <select aria-label="Automatic backup retention" disabled={!m.canConfigure} value={draft.keepAutomatic ?? 0}
        onChange={event => update({ ...draft, keepAutomatic: Number(event.currentTarget.value) })}>
        <option value="0">Keep all</option>
        {[3,7,14,30,60,100].map(n => <option key={n} value={n}>Keep last {n}</option>)}
      </select>
      <span>Automatic backups
        <small>{draft.keepAutomatic ? 'After a new verified backup, permanently delete older automatic copies beyond this count. ' : ''}
          Manual, upgrade and rollback copies are always kept.</small>
      </span>
    </label>}
    <label>
      <input type="checkbox" checked={draft.background} disabled={!m.canConfigure}
        onChange={event => update({ ...draft, background: event.currentTarget.checked })}/>
      <span>Keep Olympus running when I close the window
        <small>The server stays online. Use the system tray or macOS menu bar to reopen Olympus or stop the server and quit.</small>
      </span>
    </label>
    {error && <div role="alert" className="alert">{error}</div>}
  </section>;
}

export function Settings({ monitor: m, ask }: { monitor: Monitor; ask: Ask }) {
  const host = m.file ? null : m.host;
  return <>
    {host?.prerequisiteError && <div role="alert" className="alert">{host.prerequisiteError}</div>}
    {host?.prerequisiteError?.includes('JDK 25') && <div className="row wrap"><Dependency name="jdk"/>
      <small>Choose JDK 25 for this computer. Restart Olympus after installation.</small></div>}
    <Agreement key={host?.eulaPath} monitor={m} />
    {host?.rules && host.phase !== 'external' && <WorldOptions key={host.rules.revision + String(host.rules.seed == null)}
      monitor={m} rules={host.rules}/>}
    <div className="split">
      <section className="panel padded">
        <h2><ShieldCheck size={17} />Local server</h2>
        {host && <p>Join from Minecraft Java 26.4 using Multiplayer → Direct Connection. The default is <code>127.0.0.1:25565</code>.</p>}
        <Facts entries={[
          ['Connection', m.file ? 'Imported snapshot' : m.native ? 'Loopback only' : 'Browser viewer'],
          ['Management', host && host.phase !== 'external' ? 'Desktop' : 'Read only'],
          ['Configured agents', m.agents.length || '—'],
          ['Protected areas', m.data?.protectedAreas.length ?? '—'],
          ...(host ? [['Olympus', host.appVersion], ['Runtime', host.runtimeId],
            ['Minecraft EULA', host.eulaAccepted ? 'Accepted' : 'Action required'],
            ['Controller build', host.controllerBuilt ? 'Available' : 'Missing'],
            ['Launcher process', host.pid ? 'PID ' + host.pid : 'Inactive'],
            ['Started', host.startedAt ? dateTime(host.startedAt) : '—']] as [string, string][] : []),
        ]}/>
        {host?.eulaAccepted && <p className="wraptext">{host.eulaPath}</p>}
      </section>
      <section className="panel padded"><h2><CircleHelp size={17}/>Data and privacy</h2>
        <p>Only terrain observed by players is included in the map. A snapshot contains coordinates, player identifiers, inventories and task history. Keep it private.</p>
        <p>Imported files are read locally. They cannot issue commands or start a server.</p>
        {host && <button onClick={() => void m.refresh()}><RefreshCw size={14}/>Refresh status</button>}
      </section>
    </div>
    {host?.maintenance && host.phase !== 'external' &&
      <Preferences key={JSON.stringify(host.maintenance)} monitor={m} saved={host.maintenance}/>}
    <section className="panel">
      <div className="panel-title"><h2><DatabaseBackup size={16}/>World backups</h2>
        {host && <div className="row wrap">
          <small className="row"><HardDrive size={14}/>{host.diskFreeBytes == null ? 'Free space unavailable' : bytes(host.diskFreeBytes) + ' free'}</small>
          <button onClick={() => ask({ type: 'backup' })} disabled={!m.canBackup}><Archive size={15} />Create backup</button>
        </div>}</div>
      <div className="padded">
        <p>{host ? 'Stop the server before backing up or restoring. Each backup includes the world and, when present, the entire controller memory database across all worlds.' : 'Backup and restore are available for stopped servers managed in the desktop app.'}</p>
        {host && (host.backups.length ? <div className="table-scroll"><table><thead><tr><th>Created</th><th>Type</th><th>Contents</th><th>Files</th><th>Size</th><th /></tr></thead>
          <tbody>{host.backups.map(b => <tr key={b.id}><td>{dateTime(b.createdAt)}</td><td>{humanize(b.kind ?? 'manual')}</td><td>{b.includesMemory ? 'World + all memories' : 'World'}</td>
            <td>{b.files}</td><td>{bytes(b.bytes)}</td><td><button disabled={!m.canBackup}
              onClick={() => ask({ type: 'restore', id: b.id })}><RotateCcw size={14}/>Restore</button></td></tr>)}</tbody></table></div>
          : <Empty icon={HardDrive} title="No backups yet">Saved copies will appear here.</Empty>)}
      </div>
    </section>
  </>;
}
