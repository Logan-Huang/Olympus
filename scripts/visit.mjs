// Development installation only. The measured source world is immutable. No bundled user or game data.
import { strict as assert } from 'node:assert'
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { cpSync, existsSync, mkdirSync, mkdtempDisposableSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { createInterface } from 'node:readline'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { tmpdir } from 'node:os'

const root = fileURLToPath(new URL('../', import.meta.url))
const options = process.argv.slice(2)
assert.ok(options.every(flag => ['--lodge', '--check'].includes(flag)), 'Unknown visit option')
const check = options.includes('--check')
const lodge = options.includes('--lodge')
const work = join(root, '.work')
const saved = join(work, lodge ? 'lodge-trial/world' : 'ai-house/world')
const players = ['Atlas', 'Hermes', 'Athena']
const models = { Atlas: 'qwen3:0.6b', Hermes: 'qwen3:0.6b', Athena: 'qwen2.5:1.5b' }
const port = check ? 0 : 25565
const eula = readFileSync(join(root, 'server/run/eula.txt'), 'utf8')
assert.match(eula, /^eula=true\s*$/m, 'Requires prior acceptance in the private development installation')
assert.ok(existsSync(join(saved, 'olympus-project.json')), 'Restore the original private test world first')
const source = JSON.parse(readFileSync(join(saved, 'olympus-project.json'), 'utf8'))
const door = source.cells.find(c => c.role.toLowerCase() === 'door')
assert.ok(door && source.state === 'built')
using session = mkdtempDisposableSync(join(check ? tmpdir() : work, 'olympus-visit-'))
const instance = check ? join(session.path, 'check') : join(work, lodge ? 'lodge-lab' : 'house-lab')
if (!existsSync(instance)) {
  const staging = join(session.path, 'staging')
  const target = join(staging, 'server/run')
  mkdirSync(target, { recursive: true, mode: 0o700 })
  cpSync(saved, join(target, 'world'), { recursive: true })
  writeFileSync(join(target, 'eula.txt'), eula, { mode: 0o600 })
  writeFileSync(join(target, 'server.properties'), [
    'server-ip=127.0.0.1', 'server-port=' + port, 'online-mode=true', 'gamemode=survival',
    'enable-rcon=false', 'enable-query=false', 'management-server-enabled=false', ...(lodge ? [
      'level-seed=20261217', 'level-type=minecraft:flat', 'generate-structures=false',
    ] : ['level-seed=1']),
    'difficulty=normal', 'view-distance=6', 'simulation-distance=5', 'pause-when-empty-seconds=-1', '',
  ].join('\n'))
  renameSync(staging, instance)
}
const run = join(instance, 'server/run')
assert.ok(existsSync(join(run, 'world/level.dat')), 'Private visit save missing. Preserve its directory for recovery.')
const env = Object.fromEntries(Object.entries(process.env).filter(([key]) => !/^OLYMPUS_/i.test(key)))
env.OLYMPUS_INSTANCE_DIR = instance
env.OLYMPUS_MODELS = JSON.stringify(models)
const start = Date.now()
if (lodge) console.info('Forest lodge • flat test world • planted timber, exposed stone and mob spawning off')
console.info('Opening the private Olympus world. The saved original will stay unchanged.')
const server = spawn(process.execPath, [join(root, 'controller/build/src/cli.js'), 'dev', '--offline'],
  { cwd: root, env, stdio: ['pipe', 'pipe', 'pipe'] })
let diagnostic = ''
for (const stream of [server.stdout, server.stderr]) stream.on('data', data => {
  diagnostic = (diagnostic + data.toString()).slice(-15000)
})
server.stdin.on('error', () => {})
const close = once(server, 'close')
const send = line => server.stdin.write(line + '\n')
let stopped = false
function stop() {
  if (stopped) return
  stopped = true
  if (server.exitCode === null) send('stop')
}
process.on('SIGINT', stop)
process.on('SIGTERM', stop)
process.on('SIGHUP', stop)
function read(name) {
  const file = join(run, 'olympus-' + name + '.json')
  if (existsSync(file)) {
    const value = JSON.parse(readFileSync(file, 'utf8'))
    if (value.timestamp >= start) return value
  }
}
async function until(label, condition, ms) {
  const limit = Date.now() + ms
  while (!stopped && server.exitCode === null && !server.signalCode && Date.now() < limit) {
    const result = condition()
    if (result) return result
    await delay(100)
  }
  if (!stopped) throw new Error('Could not complete ' + label + '. Check JDK 25, the saved world and the local port.')
}
const pending = new Set()
async function ask(alias, text, world) {
  if (pending.has(alias)) return console.info(alias + ' is still replying.')
  pending.add(alias)
  try {
    const id = randomUUID()
    const purpose = /^design\s/i.test(text) ? 'design' : 'talk'
    send(['olympus inbox', alias, id, world, purpose, Buffer.from(text).toString('base64url')].join(' '))
    const reply = await until('reply', () => read('inbox')?.replies.find(r =>
      r.nonce === id && r.alias === alias && r.status !== 'pending'), 50_000)
    if (!reply) return
    if (check) assert.equal(reply.source, 'ollama')
    const answer = check ? reply.status : reply.text.replace(/[\p{Cc}\p{Cf}]/gu, '')
    console.info(alias + '  ·  ' + (reply.source === 'ollama' ? models[alias] : reply.source)
      + '  ·  ' + reply.elapsedMs + ' ms\n' + answer + '\n')
  } finally {
    pending.delete(alias)
  }
}
try {
  const frame = await until('startup', () => {
    const state = read('live')
    return state?.online && state.controller === 'ready' && state.worldId && state
  }, 180_000)
  if (frame) {
    for (const name of players) send('olympus spawn ' + name)
    const live = await until('login', () => {
      const state = read('live')
      return state && players.every(alias => state.agents.some(a => a.alias === alias && a.online)) && state
    }, 30_000)
    if (live) {
      console.info('Atlas, Hermes and Athena are online. The original entrance is at',
        source.x + door.x, source.y + door.y, source.z + door.z)
      if (check) {
        assert.equal(live.project.completed, source.cells.length)
        await Promise.all(players.map(name => ask(name, 'How are you?', live.worldId)))
      } else {
        console.info('Minecraft Java 26.4  ·  Direct Connection  ·  127.0.0.1:25565')
        console.info('Try “@Athena What would you build next?” or “@crew How are you?”')
        console.info('Type status to check on the builders. Type stop to save and quit.')
        const input = createInterface({ input: process.stdin, terminal: !!process.stdin.isTTY })
        void close.then(() => input.close())
        const halt = () => input.close()
        process.on('SIGTERM', halt)
        input.on('SIGINT', halt)
        for await (const line of input) {
          const text = line.trim()
          if (text === 'stop') break
          if (text === 'status') {
            for (const p of read('live')?.agents.filter(a => a.online) ?? []) {
              console.info(p.alias, p.health + ' HP', p.state, Math.floor(p.x), Math.floor(p.y), Math.floor(p.z))
            }
            continue
          }
          const match = /^@(Atlas|Hermes|Athena|crew)\s+(.{1,512})$/i.exec(text)
          if (!match || /^\s*\//.test(match[2].normalize('NFKC')) || /[\p{Cc}\p{Cf}]/u.test(match[2])) {
            console.info('Use @name followed by a short question, status or stop.')
            continue
          }
          const names = players.filter(name => [name.toLowerCase(), 'crew'].includes(match[1].toLowerCase()))
          if (names.length > 1 && /^design\s/i.test(match[2])) {
            console.info('Choose one designer per preview.')
            continue
          }
          for (const name of names) void ask(name, match[2], live.worldId).catch(() => console.info('Reply unavailable.'))
        }
      }
    }
  }
} finally {
  stop()
  const timer = setTimeout(() => server.kill('SIGTERM'), 45_000)
  try { await close } finally { clearTimeout(timer) }
  if (server.exitCode !== 0) {
    console.error(diagnostic.split('\n').filter(line => /ERROR|FAILED|port|Exception/.test(line)).slice(-5).join('\n'))
    throw new Error('Check the local server logs in ' + run)
  }
}
console.info('Private server stopped.')
