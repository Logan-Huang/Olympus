import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useInbox } from './useInbox';
import { blueprintPayload, previewOutcome, type PreviewCheck } from './blueprintImport';
import {matchingArea, type PreviewArea} from './houseSize';
import {matchingReview, type StudioReview} from './studioHandoff';
import { BlueprintFile } from './data';
import { importBlueprint } from './runtime';
import { planAccount, type Accounts } from './runtime';
import { designGrant, designProfile } from './astra';
import { appendSample, fresh, LaunchSchema, lifecycle, MaintenanceSchema, matchingMemory, RulesSchema,
  snapshot, worldScope, type Profile, type Sample, type Snapshot } from './data';
import { type PlanLaunch, acceptEula, backupWorld, isNative, restoreWorld, saveLaunch, saveMaintenance, saveRules, sendAction, startServer, status, stopServer,
  type Action, type Launch, type Maintenance, type Rules, type ServerStatus } from './runtime';

export type Control = Action | { type: 'startServer' } | { type: 'stopServer' } | { type: 'backup' } | { type: 'restore'; id: string };
export type Page = 'Overview' | 'Agents' | 'Messages' | 'World' | 'Discoveries' | 'Projects' | 'Design studio' | 'AI providers' | 'Performance' | 'Settings';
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
  const [previewCheck, setPreviewCheck] = useState<PreviewCheck | null>(null);
  const [area,suggestArea]=useState<PreviewArea>();
  const [review,reviewStudio]=useState<StudioReview>();
  const [now, setNow] = useState(Date.now);
  const refreshing = useRef(false);
  const prev = useRef<Snapshot | null>(null);
  const running = useRef(false);
  const [accounts,setAccounts] = useState<Accounts['accounts']>();
  const [preferred,setPreferred] = useState(()=>localStorage.getItem('olympus.designProfile'));
  const [automatic,setAutomatic] = useState(()=>localStorage.getItem('olympus.autoAstra'));
  const profile = designProfile(accounts ?? [], preferred);
  const autoAstra = automatic !== 'off';
  function selectProfile(id:string) {
    localStorage.setItem('olympus.designProfile', id);
    setPreferred(id);
  }
  function enableAstra(on:boolean) {
    const value=on?'on':'off';
    localStorage.setItem('olympus.autoAstra',value);
    setAutomatic(value);
  }
  const canReadAccounts = native && !!host && !host.plan;
  useEffect(()=>{
    if (!canReadAccounts) { setAccounts(undefined); return; }
    let cancelled=false;
    void planAccount({type:'accounts'}).then(result=>{
      if (!cancelled) setAccounts(result.accounts);
    }).catch(()=>{
      if (!cancelled) {setAccounts([]);setNotice('Could not load ChatGPT profiles. Check AI providers.');}
    });
    return ()=>{cancelled=true;};
  },[canReadAccounts]);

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
    !!(canSend && current?.controller === 'ready' && !current.stopped),
    !!host && host.phase==='stopped' && !file && !fault);
  const { stopped, canStart: readyToStart, canBackup, canStop, canHalt, canAccept, canConfigure, needsSetup } = lifecycle(host, busy || !!file, !!fault);
  const canStart = readyToStart && (!canReadAccounts || accounts !== undefined);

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
        if (autoAstra && profile) selectProfile(profile.id);
        await startServer(autoAstra && profile ? designGrant(profile.id) : undefined);
        result = 'Startup requested. Follow the lifecycle log in Performance.';
      } else if (action.type === 'stopServer' && canStop) {
        await stopServer(); result = 'Shutdown requested. The server will save the world.';
      } else if (action.type === 'stopAll' && canHalt) {
        await sendAction(action);
      } else if (action.type === 'backup' && canBackup) {
        const saved = await backupWorld(); result = 'Backup saved with ' + saved.files + ' files.';
      } else if (action.type === 'restore' && canBackup) {
        const { rollback, retained } = await restoreWorld(action.id);
        result = 'World restored.';
        if (rollback) result += ' Rollback copy saved as ' + rollback.id + '.';
        if (retained) result += (rollback ? ' Temporary files remain in ' : ' Previous data kept in ') + 'server/run/' + retained + '.';
      } else if (canSend && action.type !== 'startServer' && action.type !== 'stopServer' && action.type !== 'backup' && action.type !== 'restore') {
        const since = Date.now();
        await sendAction(action);
        if (['build','hallCrew','preview','design','house'].includes(action.type)) suggestArea(undefined);
        if (action.type === 'preview') {
          setPreviewCheck({ file: action.file, since, session: host.startedAt });
          result = 'Sent ' + action.file + ' to the local server for review.';
        } else if (['build', 'hallCrew', 'house', 'design', 'base'].includes(action.type)) setPreviewCheck(null);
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

  const canImport = native && !file && !fault && !busy && !!host
    && (managed || host.phase === 'stopped' || host.phase === 'failed');
  async function copyBlueprint(input: File) {
    if (!canImport || running.current) throw new Error('The local library is unavailable.');
    running.current = true;
    setBusy(true);
    try {
      const saved = await importBlueprint(await blueprintPayload(input));
      if (!BlueprintFile.safeParse(saved).success) throw new Error('Unexpected blueprint identifier.');
      setPreviewCheck(null);
      await refresh();
      return saved;
    } catch (error) {
      throw new Error(message(error));
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  async function loadFile(input: File) {
    try {
      if (input.size > 8 * 1024 * 1024) throw new Error('Choose a snapshot of 8 MiB or less.');
      const raw: unknown = JSON.parse(await input.text());
      setFile(snapshot(raw));
    } catch (error) {
      setNotice(error instanceof SyntaxError ? 'The selected file is not valid JSON.' : message(error));
    }
  }

  const agents: Profile[] = data?.agents ?? host?.roster.map(member => stopped ? { ...member, online: false } : member) ?? [];
  const studio = managed && !file ? matchingReview(review,data?.project,worldScope(data),host?.startedAt) : undefined;
  return { native, host, data, file, memory, active, managed, inbox, canSend, canHalt, canStart, canStop, canBackup, busy, notice,
    accounts, setAccounts, profile, selectProfile, autoAstra, enableAstra,
    fault, now, perform, canAccept, canConfigure, stopped, needsSetup, loadFile, refresh, canImport, copyBlueprint, suggestArea,
    reviewStudio, studioPlan:studio?.plan,
    studioArea:data?.project?.schematic ? (data.project.status==='preview ready'?studio?.area:undefined) : matchingArea(area,data),
    previewCheck, previewResult: previewOutcome(previewCheck, current, host?.startedAt, now),
    startWithPlan: (plan:PlanLaunch) => updateSettings(canStart, () => startServer(plan),
      'Starting the server with your selected ChatGPT plan settings for this launch.'),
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
