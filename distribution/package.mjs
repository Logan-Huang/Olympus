import { execFileSync } from 'node:child_process'
import { cpSync, existsSync, lstatSync, mkdirSync, mkdtempDisposableSync, readdirSync, readFileSync, renameSync } from 'node:fs'
import { join } from 'node:path'
import { createHash } from 'node:crypto'
import { prepare, desktop, root, npm, triple, verifyPE } from './prepare-runtime.mjs'

const windows = !!triple || process.platform === 'win32'
const bundle = windows ? 'nsis' : 'app'
const output = join(desktop, 'src-tauri', 'target', triple ?? '', 'release', 'bundle')
const dist = join(root, 'distribution', 'dist')
const version = JSON.parse(readFileSync(join(desktop, 'src-tauri', 'tauri.conf.json'), 'utf8')).version

prepare()
npm(desktop, 'run', 'tauri', '--', 'build', '--ci', '--no-sign', '--no-binary-patching',
    '--config', '../distribution/packaged.conf.json', '--features', 'packaged', ...(triple ? ['--target', triple] : []), '--bundles', bundle, '--', '--locked')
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
if (windows) {
  const release = join(output, '..')
  verifyPE(join(release, 'olympus-desktop.exe'), 0x8664)
  verifyPE(candidate, 0x014c) // NSIS uses a 32-bit stub for both native and cross builds.
  if (lstatSync(candidate).size < 10_000_000) throw new Error('Incomplete NSIS payload')
  if (triple) {
    const copy = join(staging.path, 'unpacked')
    execFileSync('7zz', ['x', '-y', '-o' + copy, candidate], { stdio: 'inherit' })
    for (const file of ['olympus-desktop.exe', 'WebView2Loader.dll']) {
      verifyPE(join(copy, file), 0x8664)
      if (!readFileSync(join(release, file)).equals(readFileSync(join(copy, file)))) {
        throw new Error('Incorrect Windows executable ' + file)
      }
    }
    const installerFiles = ['System.dll', 'modern-wizard.bmp', 'nsDialogs.dll', 'nsis_tauri_utils.dll', 'StartMenu.dll']
    verifyFiles(copy, 'runtime/', ['olympus-desktop.exe', 'WebView2Loader.dll', 'uninstall.exe',
      ...installerFiles.map(file => '$PLUGINSDIR/' + file)])
  }
} else {
  verifyFiles(candidate, 'Contents/Resources/runtime/',
    ['Contents/MacOS/olympus-desktop', 'Contents/Resources/icon.icns', 'Contents/Info.plist'])
}

function verifyFiles(directory, prefix, platformFiles) {
  const resources = join(directory, prefix)
  const expected = readFileSync(join(desktop, 'src-tauri', 'target', 'olympus', 'runtime', 'manifest.json'))
  if (!expected.equals(readFileSync(join(resources, 'manifest.json')))) throw new Error('Incorrect runtime manifest')
  const manifest = JSON.parse(expected.toString('utf8'))
  const allowed = new Set([...platformFiles, prefix + 'manifest.json', ...manifest.files.map(file => prefix + file.path)])
  for (const name of readdirSync(directory, { recursive: true })) {
    const stat = lstatSync(join(directory, name))
    if (stat.isDirectory()) continue
    if (!stat.isFile() || !allowed.delete(name)) throw new Error('Unexpected bundle entry ' + name)
  }
  if (allowed.size > 0) throw new Error('Incomplete app bundle')
  for (const file of manifest.files) {
    const hash = createHash('sha256').update(readFileSync(join(resources, file.path))).digest('hex')
    if (hash !== file.digest) throw new Error('Unexpected final resource contents')
  }
  console.info('Verified %d runtime file hashes in the final bundle', manifest.files.length)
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
