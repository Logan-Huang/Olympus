import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useInbox } from './useInbox';
import { appendSample, fresh, LaunchSchema, lifecycle, MaintenanceSchema, matchingMemory, RulesSchema,
  snapshot, worldScope, type Profile, type Sample, type Snapshot } from './data';
import { acceptEula, backupWorld, isNative, restoreWorld, saveLaunch, saveMaintenance, saveRules, sendAction, startServer, status, stopServer,
  type Action, type Launch, type Maintenance, type Rules, type ServerStatus } from './runtime';

export type Control = Action | { type: 'startServer' } | { type: 'stopServer' } | { type: 'backup' } | { type: 'restore'; id: string };
export type Page = 'Overview' | 'Agents' | 'Messages' | 'World' | 'Projects' | 'Design studio' | 'AI providers' | 'Performance' | 'Settings';
export type Monitor = ReturnType<typeof useMonitor>;
const native = isNative();

function message(error: unknown) {
  if (error instanceof Error) return error.message;
  return typeof error === 'string' ? error.slice(0, 350) : 'The desktop runtime did not respond.';
}

export function useMonitor() {
  const [host, setHost] = useState<ServerStatus | null>(null);
  const [current, setCurrent] = useState<Snapshot | null>(null);
  const [file, setFile] = useState<Snapshot | null>(null);
  const [history, setHistory] = useState<Sample[]>([]);
  const [fault, setFault] = useState('');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState('');
  const [now, setNow] = useState(Date.now);
  const refreshing = useRef(false);
  const prev = useRef<Snapshot | null>(null);
  const running = useRef(false);

  const refresh = useCallback(async () => {
    if (!native || refreshing.current) return;
    refreshing.current = true;
    try {
      const server = await status();
      const time = Date.now();
      setHost(server);
      setNow(time);
      let value = server.live == null ? null : snapshot(server.live);
      if (worldScope(prev.current) !== worldScope(value)) setHistory([]);
      else if (value?.timestamp === prev.current?.timestamp) value = prev.current;
      setCurrent(value);
      const live = value !== prev.current && fresh(value, time) ? value : null;
      prev.current = value;
      const system = server.metrics;
      if (live || system) {
        setHistory(rows => appendSample(rows, {
          time, tps: live?.tps, mspt: live?.mspt, heap: live?.heapMiB,
          pathMillis: live?.pathMillis, activeTasks: live?.activeTasks, loadedChunks: live?.loadedChunks,
          cpu: system?.cpuPercent, memory: system ? system.usedMemoryBytes / (1024 ** 3) : undefined,
          gpu: system?.gpu?.percent, vram: system?.gpu?.vramUsedBytes == null ? undefined : system.gpu.vramUsedBytes / (1024 ** 3),
        }));
      }
      setFault('');
    } catch (error) {
      if (message(error) === 'Another desktop operation is in progress') return;
      setCurrent(null);
      setFault(message(error));
    } finally {
      refreshing.current = false;
    }
  }, []);

  useEffect(() => {
    if (!native) return;
    void refresh();
    const poll = window.setInterval(() => { setNow(Date.now()); void refresh(); }, 1500);
    return () => clearInterval(poll);
  }, [refresh]);
  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(''), 6000);
    return () => clearTimeout(timer);
  }, [notice]);

  const data = file ?? current;
  const active = !file && !fault && fresh(current, now);
  const managed = !!host && !file && !fault && host.phase === 'running';
  const memory = useMemo(() => managed && current?.controller === 'ready'
    ? matchingMemory(host?.memory, current, now) : null, [managed, current, host?.memory, now]);
  const canSend = active && managed && !busy;
  const inbox = useInbox(managed ? current?.worldId : undefined, host?.startedAt,
    !!(canSend && current?.controller === 'ready' && !current.stopped));
  const { stopped, canStart, canBackup, canStop, canHalt, canAccept, canConfigure, needsSetup } = lifecycle(host, busy || !!file, !!fault);

  async function updateSettings(allowed: boolean, save: () => Promise<void>, success: string) {
    if (!native || running.current || !allowed) throw new Error('Local settings are unavailable.');
    running.current = true;
    setBusy(true);
    try {
      await save();
      setNotice(success);
      await refresh();
    } catch (error) {
      throw new Error(message(error));
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  async function configure(settings: Launch) {
    const checked = LaunchSchema.safeParse(settings);
    if (!checked.success) throw new Error('Check the local model and profile settings.');
    await updateSettings(canConfigure, () => saveLaunch(checked.data), 'Settings saved locally for the next server launch.');
  }

  async function perform(action: Control): Promise<void> {
    if (running.current || !native || file) throw new Error('Desktop controls are unavailable.');
    running.current = true;
    setBusy(true);
    try {
      let result = 'Request delivered. Check the next server update for its outcome.';
      if (action.type === 'startServer' && canStart) {
        await startServer(); result = 'Startup requested. Follow the lifecycle log in Performance.';
      } else if (action.type === 'stopServer' && canStop) {
        await stopServer(); result = 'Shutdown requested. The server will save the world.';
      } else if (action.type === 'stopAll' && canHalt) {
        await sendAction(action);
      } else if (action.type === 'backup' && canBackup) {
        const saved = await backupWorld(); result = 'Backup saved with ' + saved.files + ' files.';
      } else if (action.type === 'restore' && canBackup) {
        const saved = await restoreWorld(action.id); result = 'World restored. Rollback copy saved as ' + saved.id + '.';
      } else if (canSend && action.type !== 'startServer' && action.type !== 'stopServer' && action.type !== 'backup' && action.type !== 'restore') {
        await sendAction(action);
      } else throw new Error('The server state changed. Review it and try again.');
      setNotice(result);
      await refresh();
    } catch (error) {
      throw new Error(message(error));
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  async function loadFile(input: File) {
    try {
      if (input.size > 2 * 1024 * 1024) throw new Error('Choose a snapshot smaller than 2 MiB.');
      const raw: unknown = JSON.parse(await input.text());
      setFile(snapshot(raw));
    } catch (error) {
      setNotice(error instanceof SyntaxError ? 'The selected file is not valid JSON.' : message(error));
    }
  }

  const agents: Profile[] = data?.agents ?? host?.roster.map(member => stopped ? { ...member, online: false } : member) ?? [];
  return { native, host, data, file, memory, active, managed, inbox, canSend, canHalt, canStart, canStop, canBackup, busy, notice,
    fault, now, perform, canAccept, canConfigure, stopped, needsSetup, loadFile, refresh,
    configure, saveAcceptance: () => updateSettings(canAccept, acceptEula,
      'Minecraft EULA acceptance saved locally. The server remains stopped.'),
    savePreferences: (settings: Maintenance) => updateSettings(canConfigure, () => saveMaintenance(MaintenanceSchema.parse(settings)),
      'Desktop preferences saved locally.'),
    saveWorldOptions: (settings: Rules) => updateSettings(canConfigure, () => saveRules(RulesSchema.parse(settings)),
      'Local world settings saved for next launch.'),
    closeFile: () => setFile(null), dismiss: () => setNotice(''),
    emergency: () => { void perform({ type: 'stopAll' }).catch(error => setNotice(message(error))); },
    history: file ? [] : history, agents };
}
