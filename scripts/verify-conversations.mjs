// Node 24.15+. Run after "npm run build" in controller. Only --local enables Ollama.
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { cpSync, existsSync, mkdirSync, mkdtempSync, mkdtempDisposableSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../', import.meta.url))
const args = process.argv.slice(2)
const house = args[0] === '--house'
const crew = args[0] === '--fifteen' ? 15 : args[0] === '--ten' ? 10 : 3
if (house || crew > 3) args.shift()
let completed
if (args.length && (args[0] !== '--local' || args.length > 3)) throw new Error('Usage: [--house | --ten | --fifteen] [--local [ATLAS_MODEL [ATHENA_MODEL]]]')
const models = args.length ? { Atlas: args[1] ?? 'qwen3:0.6b', Athena: args[2] ?? 'qwen2.5:1.5b' } : {}
const others = ['Hermes', 'Hephaestus', 'Hades', 'Demeter', 'Artemis', 'Ares', 'Apollo', 'Poseidon',
  'Iris', 'Daedalus', 'Persephone', 'Orion', 'Hestia'].slice(0, crew - 2)
if (crew > 3 && args.length) others.forEach((name, i) => { models[name] = i % 2 ? models.Athena : models.Atlas })
const cli = join(root, 'controller/build/src/cli.js')
assert.ok(existsSync(cli), 'Build controller first')
const acceptance = readFileSync(join(root, 'server/run/eula.txt'), 'utf8')
assert.match(acceptance, /^eula=true\s*$/m, 'This test requires prior Minecraft EULA acceptance in the development installation')

using instance = mkdtempDisposableSync(join(tmpdir(), 'olympus-inbox-'))
const run = join(instance.path, 'server/run')
mkdirSync(run, { recursive: true, mode: 0o700 })
writeFileSync(join(run, 'eula.txt'), acceptance)
writeFileSync(join(run, 'server.properties'), [
  'server-ip=127.0.0.1', 'server-port=0', 'online-mode=true', 'gamemode=survival',
  'enable-rcon=false', 'enable-query=false', 'management-server-enabled=false',
  'level-seed=1', 'difficulty=normal', 'view-distance=5', 'simulation-distance=4',
  'pause-when-empty-seconds=-1', '',
].join('\n'))
const env = Object.fromEntries(Object.entries(process.env).filter(([key]) => !/^OLYMPUS_/i.test(key)))
env.OLYMPUS_INSTANCE_DIR = instance.path
if (args.length) env.OLYMPUS_MODELS = JSON.stringify(models)

const child = spawn(process.execPath, [cli, 'dev', '--offline'], { cwd: root, env, stdio: 'pipe' })
const closed = once(child, 'close')
let logs = ''
for (const stream of [child.stdout, child.stderr]) stream.on('data', data => { logs += data.toString() })
child.stdin.on('error', () => {}) // a startup failure can close stdin before the first snapshot
function read(name) {
  const file = join(run, 'olympus-' + name + '.json')
  if (existsSync(file)) return JSON.parse(readFileSync(file, 'utf8'))
}

async function until(label, check, limit = 55_000) {
  const end = Date.now() + limit
  while (Date.now() < end && child.exitCode === null && !child.signalCode) {
    const result = check()
    if (result) return result
    await delay(50)
  }
  const live = read('live')
  console.error('Last frame', live?.controller, live?.agents.filter(a => a.online).map(a => [a.alias, a.state]))
  console.error(logs.split('\n').filter(line => /ERROR|failed|error:|event=reply|Exception|BUILD /.test(line)).slice(-12).join('\n'))
  throw new Error('Timed out or process exited during ' + label)
}

const send = line => child.stdin.write(line + '\n')
const privateText = []
const timings = []
let worldId
function message(alias, body, purpose = 'talk', extra = '') {
  const nonce = randomUUID()
  const encoded = Buffer.from(body).toString('base64url')
  privateText.push(body, encoded)
  send(['olympus inbox', alias, nonce, worldId, purpose, encoded].join(' ') + extra)
  return until(alias + ' ' + purpose, () => {
    const frame = read('inbox')
    if (!frame || frame.worldId !== worldId) return
    const reply = frame.replies.find(r => r.nonce === nonce)
    if (reply && reply.status !== 'pending') {
      assert.equal(reply.alias, alias)
      assert.equal(reply.purpose, purpose)
      console.info(alias, purpose, reply.status, reply.source, reply.elapsedMs + 'ms')
      if (reply.status === 'succeeded') {
        privateText.push(reply.text)
        if (reply.source === 'ollama') timings.push(reply.elapsedMs)
      }
      return reply
    }
  })
}

try {
  worldId = await until('startup', () => {
    const live = read('live')
    return live?.online && live.controller === 'ready' && live.worldId
  }, 180_000)
  const names = ['Atlas', 'Athena', 'Hermes']
  // Preserve the isolated reference inventory and keep autonomous builds out of preview checks.
  function joinForOrders(name) {
    send('olympus mode ' + name + ' manual')
    send('olympus spawn ' + name)
  }
  for (const name of names) joinForOrders(name)
  await until('three logins', () => read('live').agents.filter(a => a.online && names.includes(a.alias)).length === 3)
  console.info('Three survival profiles online', models)
  // A work order must survive delivery of a concurrent private response.
  if (!house) send('olympus gather Atlas 64')
  const flows = await Promise.all(names.map(alias => message(alias, 'How are you?')))
  for (const reply of flows) {
    assert.equal(reply.status, 'succeeded')
    assert.ok(reply.text.length > 0)
    assert.equal(reply.source, models[reply.alias] ? 'ollama' : 'deterministic')
  }
  if (!house) await until('independent work', () => read('live').agents.find(a => a.alias === 'Atlas' && a.state !== 'idle'), 5_000)
  const preview = await message('Hermes', 'Design a spacious Nordic longhouse in spruce 7x6, rotate 90', 'design')
  assert.equal(preview.status, 'succeeded')
  const project = await until('project', () => read('live')?.project)
  assert.equal(project.completed, 0)
  assert.equal(project.blocks.length, project.total)
  assert.equal(project.workers.length, 0)
  assert.ok(project.materials.spruce_stairs > 0 && project.materials.spruce_slab > 0 && project.materials.spruce_fence > 0)
  assert.equal(Math.max(...project.blocks.map(b => b.x)), 5)
  assert.equal(Math.max(...project.blocks.map(b => b.z)), 6)
  console.info('Preview verified', project.name, project.total, 'blocks')
  const lodge = await message('Athena', 'Design a Forest House in spruce with automatic terrain alignment.', 'design')
  assert.equal(lodge.status, 'succeeded')
  assert.equal(lodge.source, 'deterministic')
  const hall = await until('forest lodge', () => {
    const plan = read('live')?.project
    return plan?.name === 'Forest lodge' && plan
  })
  assert.equal(hall.terrainRotation, true)
  assert.equal(Math.max(...hall.blocks.map(b => b.x)), 14)
  assert.equal(Math.max(...hall.blocks.map(b => b.z)), 8)
  assert.equal(hall.materials.torch, 5)
  assert.ok(hall.materials.spruce_stairs > 0 && hall.materials.oak_planks > 0)
  assert.equal(hall.completed, 0)
  assert.equal(hall.workers.length, 0)
  console.info('Preview verified', hall.name, hall.total, 'blocks')
  const cancelled = await message('Hermes', 'What do you remember about the west gate?', 'talk', '\nolympus stop Hermes')
  assert.equal(cancelled.status, 'cancelled')
  const paused = await message('Hermes', 'How are you doing?')
  assert.equal(paused.status, 'failed')
  send('olympus resume Hermes')
  if (args.length) {
    for (const body of ['What should we do before sunset?', 'How can we share wood?', 'Which tool do we need for stone?', 'How can you help Athena?']) {
      const replies = await Promise.all(['Atlas', 'Athena'].map(alias => message(alias, body)))
      for (const reply of replies) assert.equal(reply.source, 'ollama')
    }
    const ai = await message('Athena', 'Design a 5x5 medieval oak house.', 'design')
    assert.equal(ai.status, 'succeeded')
    assert.equal(ai.source, 'ollama')
    assert.match(ai.text, /5 × 5 medieval house in oak/)
    await until('model-selected architecture', () => read('live')?.project?.name === 'Medieval house')
    timings.sort((a, b) => a - b)
    const midpoint = Math.floor(timings.length / 2)
    const median = (timings[midpoint] + timings[Math.ceil(timings.length / 2) - 1]) / 2
    console.info('Local inference', timings.length, 'requests. Median', median, 'ms, max', timings.at(-1), 'ms')
  }
  if (crew > 3) {
    for (const name of others.slice(1)) joinForOrders(name)
    const all = ['Atlas', 'Athena', ...others]
    await until(crew + ' logins', () => read('live').agents.filter(a => a.online && all.includes(a.alias)).length === crew)
    const start = performance.now()
    const burst = await Promise.all(all.map(name => message(name, 'How are you feeling?')))
    const elapsed = performance.now() - start
    for (const reply of burst) {
      assert.equal(reply.status, 'succeeded')
      assert.ok(reply.text.length > 0)
      assert.equal(reply.source, args.length ? 'ollama' : 'deterministic')
    }
    const times = burst.map(r => r.elapsedMs).sort((a, b) => a - b)
    const mid = Math.floor(times.length / 2)
    console.info(crew, 'simultaneous replies. Median', (times[mid] + times[times.length - 1 - mid]) / 2, 'ms, max', times.at(-1),
      'ms, wall including polling', Math.round(elapsed), 'ms')
    const custom = await message('Athena', 'Design a beautiful Forest House with terrain alignment.', 'design')
    assert.equal(custom.status, 'succeeded')
    assert.equal(custom.source, args.length ? 'ollama' : 'deterministic')
    assert.match(custom.text, /15 × 9/)
    await until('model-planned lodge', () => {
      const project = read('live')?.project
      return project?.name === 'Forest lodge' && project.terrainRotation && project.total === 500
        && project.workers.length === 0 && project.completed === 0
    })
    const design = await message('Athena', 'Design a beautiful house near a mountain lake with terrain alignment.', 'design')
    assert.equal(design.status, 'succeeded')
    assert.equal(design.source, args.length ? 'ollama' : 'deterministic')
    console.info('Open brief', design.text)
    await until('terrain-aligned preview', () => {
      const project = read('live')?.project
      return project?.terrainRotation && project.workers.length === 0 && project.completed === 0 &&
        project.total > 0 && project.total === project.blocks.length
    })
  }
  if (house) {
    if (!args.length) {
      const pick = await message('Athena', 'Design a 5x5 medieval oak house.', 'design')
      assert.equal(pick.status, 'succeeded')
    }
    const plan = await until('valid preview', () => {
      const live = read('live')
      return live.project?.name === 'Medieval house' && live
    })
    assert.equal(plan.project.terrainRotation, true)
    for (const agent of plan.agents.filter(a => a.online)) assert.equal(agent.inventory.length, 0)
    console.info('Starting a three-player job on normal terrain with no supplies')
    send('olympus build Atlas Hermes Athena')
    let stage
    const progress = () => {
      const live = read('live')
      const project = live.project
      if (!project || project.workers.length !== 3) return
      const state = project.status + ' ' + project.completed + '/' + project.total
      if (stage !== state) console.info('World tick', live.time, state)
      stage = state
      if (project.status.startsWith('halted')) {
        console.error('Crew positions', live.agents.filter(a => a.online).map(a => [a.alias, a.x, a.y, a.z, a.state]))
        console.error('Site', project.x, project.y, project.z)
        console.error(logs.split('\n').filter(line => line.includes('event=') && !line.includes('event=reply')).slice(-12).join('\n'))
        assert.fail(project.status)
      }
      return live
    }
    await until('crew', progress, 10_000)
    const replies = await Promise.all(['Atlas', 'Athena'].map(name => message(name, 'What are you working on?')))
    for (const reply of replies) assert.equal(reply.source, args.length ? 'ollama' : 'deterministic')
    const result = await until('completed survival project', () => {
      const live = progress()
      return live?.project.status.startsWith('built ') && live
    }, 610_000)
    const { project } = result
    assert.equal(project.completed, project.total)
    assert.equal(project.placedIndices.length, project.total)
    assert.equal(new Set(project.placedIndices).size, project.total)
    assert.equal(result.buildings.length, 1)
    assert.equal(result.day, 0)
    assert.ok(result.time < 12_000)
    completed = result
  }
  for (const value of privateText) {
    assert.ok(!JSON.stringify(read('live')).includes(value) && !logs.includes(value), 'Private content in shared telemetry or console')
  }
} finally {
  if (child.exitCode === null) send('stop')
  const timer = setTimeout(() => child.kill('SIGTERM'), 45_000)
  try { await closed } finally { clearTimeout(timer) }
}
assert.equal(child.exitCode, 0)
assert.equal(read('inbox').replies.length, 0)
console.info('Verified privacy, cancellation, shutdown and cleared inbox')
if (completed) {
  const folder = join(root, '.work')
  mkdirSync(folder, { recursive: true })
  const saved = mkdtempSync(join(folder, 'crew-'))
  // Keep the measured world and public telemetry only. No consent file or inbox is transferred.
  cpSync(join(run, 'world'), join(saved, 'world'), { recursive: true })
  writeFileSync(join(saved, 'completed.json'), JSON.stringify(completed), { mode: 0o600 })
  console.info('Survival playtest saved in', saved)
}
