import { cpSync, existsSync, lstatSync, mkdirSync, mkdtempDisposableSync, readdirSync, readFileSync, renameSync } from 'node:fs'
import { join } from 'node:path'
import { createHash } from 'node:crypto'
import { prepare, desktop, root, npm } from './prepare-runtime.mjs'

const windows = process.platform === 'win32'
const bundle = windows ? 'nsis' : 'app'
const output = join(desktop, 'src-tauri', 'target', 'release', 'bundle')
const dist = join(root, 'distribution', 'dist')
const version = JSON.parse(readFileSync(join(desktop, 'src-tauri', 'tauri.conf.json'), 'utf8')).version

prepare()
npm(desktop, 'run', 'tauri', '--', 'build', '--ci', '--no-sign', '--no-binary-patching',
    '--config', '../distribution/packaged.conf.json', '--features', 'packaged', '--bundles', bundle, '--', '--locked')
mkdirSync(dist, { recursive: true })
if (!lstatSync(dist).isDirectory()) throw new Error('Expected a local output directory')
const built = windows
  ? readdirSync(join(output, 'nsis')).find(file => file === 'Olympus_' + version + '_x64-setup.exe')
  : 'Olympus.app'
if (!built) throw new Error('Missing installer')
const target = join(dist, built)
using staging = mkdtempDisposableSync(join(dist, '.stage-'))
const candidate = join(staging.path, built)
cpSync(join(output, windows ? 'nsis' : 'macos', built), candidate, { recursive: true })
if (!windows) {
  const resources = join(candidate, 'Contents', 'Resources', 'runtime')
  const expected = readFileSync(join(desktop, 'src-tauri', 'target', 'olympus', 'runtime', 'manifest.json'))
  if (!expected.equals(readFileSync(join(resources, 'manifest.json')))) throw new Error('Incorrect runtime manifest')
  const manifest = JSON.parse(expected.toString('utf8'))
  const allowed = new Set(['Contents/MacOS/olympus-desktop', 'Contents/Resources/icon.icns', 'Contents/Info.plist',
    'Contents/Resources/runtime/manifest.json', ...manifest.files.map(file => 'Contents/Resources/runtime/' + file.path)])
  for (const name of readdirSync(candidate, { recursive: true })) {
    const stat = lstatSync(join(candidate, name))
    if (stat.isDirectory()) continue
    if (!stat.isFile() || !allowed.delete(name)) throw new Error('Unexpected bundle entry ' + name)
  }
  if (allowed.size > 0) throw new Error('Incomplete app bundle')
  for (const file of manifest.files) {
    const hash = createHash('sha256').update(readFileSync(join(resources, file.path))).digest('hex')
    if (hash !== file.digest) throw new Error('Unexpected final resource contents')
  }
}
// Replace only a complete build. Keep the previous artifact recoverable if the second rename fails.
const previous = staging.path + '-previous'
if (existsSync(target)) {
  if (!(windows ? lstatSync(target).isFile() : lstatSync(target).isDirectory())) {
    throw new Error('Unexpected output type')
  }
  renameSync(target, previous)
}
try {
  renameSync(candidate, target)
} catch (error) {
  if (existsSync(previous)) renameSync(previous, target)
  throw error
}
if (existsSync(previous)) renameSync(previous, join(staging.path, 'previous'))
console.info('Built unsigned private package at', target)
