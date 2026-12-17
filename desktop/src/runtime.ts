import { invoke, isTauri } from '@tauri-apps/api/core'
import type { Choices } from './studio/brief'

export type Action =
  | { type: 'group'; task: GroupTask }
  | { type: 'spawn' | 'remove' | 'inspect' | 'stop' | 'resumeAgent' | 'setHome' | 'home' | 'equip'; agent: string }
  | { type: 'join'; agents: string[] }
  | { type: 'inbox'; agent: string; world: string; nonce: string; purpose: 'talk' | 'design'; text: string }
  | { type: 'mode'; agent: string; mode: 'manual' | 'assisted' | 'autonomous' | 'civilization' }
  | { type: 'priority'; agent: string; priority: 'balanced' | 'wood' | 'stone' | 'tools' }
  | { type: 'profile'; profile: 'eco' | 'balanced' | 'maximum' | 'auto' }
  | { type: 'gather'; agent: string; count: number }
  | { type: 'craft'; agent: string; recipe: string; times: number }
  | { type: 'follow'; agent: string; player: string }
  | { type: 'combat'; agent: string; allowed: boolean }
  | { type: 'base' | 'build'; leader: string; left: string; right: string }
  | { type: 'design'; width: number; depth: number; wood: string; turns: number }
  | { type: 'house'; style: string; width: number; depth: number; wood: string; turns: number }
  | { type: 'preview'; file: string }
  | { type: 'expand'; count: number }
  | { type: 'works'; agent: string; kind: string; x: number; y: number; z: number; direction: string; length: number }
  | { type: 'stopAll' | 'resume' | 'list' | 'status' }

export type GroupTask =
  | { type: 'mode'; mode: 'manual' | 'assisted' | 'autonomous' | 'civilization' }
  | { type: 'priority'; priority: 'balanced' | 'wood' | 'stone' | 'tools' }
  | { type: 'follow'; player: string }
  | { type: 'home' | 'resume' }

export interface Backup {
  kind?: 'automatic' | 'manual' | 'upgrade' | 'rollback'
  id: string
  createdAt: number
  bytes: number
  files: number
  includesMemory: boolean
}

export interface Launch {
  targetMspt?: number
  model: string | null
  models?: Partial<Record<string, string | null>>
  profile: 'eco' | 'balanced' | 'maximum'
  performance: 'eco' | 'balanced' | 'maximum' | 'auto'
}

export interface Maintenance {
  backupOnStop: boolean
  background: boolean
  keepAutomatic?: number
}

export interface Rules {
  revision: string
  viewDistance: number
  simulationDistance: number
  maxPlayers: number
  seed: string | null
}

export interface ServerStatus {
  rules: Rules | null
  appVersion: string
  runtimeId: string
  upgradePending: boolean
  launch: Launch
  maintenance: Maintenance
  diskFreeBytes: number | null
  blueprintFiles: string[]
  phase: 'stopped' | 'starting' | 'running' | 'stopping' | 'failed' | 'external'
  /** PID of the managed launcher. The game runs in a separate JVM. */
  pid: number | null
  startedAt: number | null
  exitCode: number | null
  eulaPath: string
  eulaAccepted: boolean
  packaged: boolean
  prerequisiteError: string | null
  controllerBuilt: boolean
  roster: { slot: string; alias: string }[]
  logs: string[]
  live: unknown
  memory: unknown | null
  backups: Backup[]
  metrics: { cpuPercent: number; usedMemoryBytes: number; totalMemoryBytes: number;
    gpu: { source: 'IOAccelerator' | 'NVIDIA 0'; percent: number; vramUsedBytes: number | null; vramTotalBytes: number | null } | null
  } | null
}

export const isNative = (): boolean => isTauri()
export const status = (): Promise<ServerStatus> => invoke('server_status')
export const startServer = (): Promise<void> => invoke('start_server')
export const stopServer = (): Promise<void> => invoke('stop_server')
/** Resolves on delivery to the server's input stream. Verify results using the next snapshot. */
export const sendAction = (action: Action): Promise<void> => invoke('send_action', { action })
export const readInbox = (world: string): Promise<unknown> => invoke('read_inbox', { world })
export const backupWorld = (): Promise<Backup> => invoke('backup_world')
/** Returns a verified rollback copy of the world as it was before the restore. */
export const restoreWorld = (id: string): Promise<Backup> => invoke('restore_world', { id })
export const openEula = (): Promise<void> => invoke('open_eula')
export const openDependency = (name: 'jdk' | 'ollama'): Promise<void> => invoke('open_dependency', { name })
export const saveRules = (settings: Rules): Promise<void> => invoke('save_rules', { settings })
export const acceptEula = (): Promise<void> => invoke('accept_eula', { accepted: true })
export const saveLaunch = (settings: Launch): Promise<void> => invoke('save_launch', { settings })
export const saveMaintenance = (settings: Maintenance): Promise<void> => invoke('save_maintenance', { settings })
export const listLocalModels = (): Promise<string[]> => invoke('list_local_models')

/** The native host checks the requested slot and model against current launcher settings. */
export const studioBrief = (request: { slot:string; model:string; brief:string; seed:number; locked:Partial<Choices> }): Promise<unknown> =>
  invoke('studio_brief', { request })
