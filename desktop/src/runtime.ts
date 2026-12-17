import { invoke, isTauri } from '@tauri-apps/api/core'

export type Action =
  | { type: 'spawn' | 'remove' | 'inspect' | 'stop' | 'resumeAgent' | 'setHome' | 'home'; agent: string }
  | { type: 'mode'; agent: string; mode: 'manual' | 'assisted' | 'autonomous' | 'civilization' }
  | { type: 'priority'; agent: string; priority: 'balanced' | 'wood' | 'stone' | 'tools' }
  | { type: 'profile'; profile: 'eco' | 'balanced' | 'maximum' | 'auto' }
  | { type: 'gather'; agent: string; count: number }
  | { type: 'craft'; agent: string; recipe: string; times: number }
  | { type: 'follow'; agent: string; player: string }
  | { type: 'combat'; agent: string; allowed: boolean }
  | { type: 'base' | 'build'; leader: string; left: string; right: string }
  | { type: 'design'; width: number; depth: number; wood: string; turns: number }
  | { type: 'preview'; file: string }
  | { type: 'stopAll' | 'resume' | 'list' | 'status' }

export interface Backup {
  id: string
  createdAt: number
  bytes: number
  files: number
  includesMemory: boolean
}

export interface Launch {
  model: string | null
  profile: 'eco' | 'balanced' | 'maximum'
  performance: 'eco' | 'balanced' | 'maximum' | 'auto'
}

export interface Maintenance {
  backupOnStop: boolean
  background: boolean
}

export interface ServerStatus {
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
  metrics: { cpuPercent: number; usedMemoryBytes: number; totalMemoryBytes: number } | null
}

export const isNative = (): boolean => isTauri()
export const status = (): Promise<ServerStatus> => invoke('server_status')
export const startServer = (): Promise<void> => invoke('start_server')
export const stopServer = (): Promise<void> => invoke('stop_server')
/** Resolves on delivery to the server's input stream. Verify results using the next snapshot. */
export const sendAction = (action: Action): Promise<void> => invoke('send_action', { action })
export const backupWorld = (): Promise<Backup> => invoke('backup_world')
/** Returns a verified rollback copy of the world as it was before the restore. */
export const restoreWorld = (id: string): Promise<Backup> => invoke('restore_world', { id })
export const openEula = (): Promise<void> => invoke('open_eula')
export const acceptEula = (): Promise<void> => invoke('accept_eula', { accepted: true })
export const saveLaunch = (settings: Launch): Promise<void> => invoke('save_launch', { settings })
export const saveMaintenance = (settings: Maintenance): Promise<void> => invoke('save_maintenance', { settings })
export const listLocalModels = (): Promise<string[]> => invoke('list_local_models')
