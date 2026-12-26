import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { chmodSync, copyFileSync, cpSync, existsSync, lstatSync, mkdirSync, mkdtempDisposableSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { nativeLicenses } from './native-licenses.mjs'

export const root = fileURLToPath(new URL('../', import.meta.url))
export const desktop = join(root, 'desktop')
const staging = join(desktop, 'src-tauri', 'target', 'olympus')
const runtime = join(staging, 'runtime')
const cache = join(staging, 'downloads')
const windows = process.platform === 'win32'
export const cross = process.argv.slice(2).includes('--windows-gnu')
if (cross && process.platform !== 'darwin') throw new Error('Cross compilation requires the macOS build host')
export const triple = cross ? 'x86_64-pc-windows-gnu' : undefined
const winTarget = windows || cross
const nodeVersion = '24.24.0'
// Official archive checksums from https://nodejs.org/en/blog/release/v24.24.0
const targets = {
  'darwin-arm64': 'a729e07b7a04780eaf657544ab0a6d6c25a64a06f835cbc4caf50d9fe4126e14',
  'darwin-x64': '584e8ea7a28ae61bd74d550c23883026b6febf7c0def35588a0ff62128875272',
  'win-x64': '97cde0e6f2bfc44422cdb37ea507ca06f257b8bd70852ee532d44684e46561fc',
}
const platform = cross ? 'win-x64' : (windows ? 'win' : process.platform) + '-' + process.arch
if (!Object.hasOwn(targets, platform)) throw new Error('Build on macOS arm64/x64 or Windows x64')

function digest(file) {
  return createHash('sha256').update(readFileSync(file)).digest('hex')
}

export function npm(cwd, ...args) {
  // Script-owned argument lists only. A Windows npm installation includes npm.cmd.
  const executable = windows ? process.env.ComSpec ?? 'cmd.exe' : 'npm'
  const options = windows ? ['/d', '/c', 'npm.cmd', ...args] : args
  execFileSync(executable, options, { cwd, stdio: 'inherit', windowsHide: true })
}

function verifiedDownload(url, name, expected) {
  const target = join(cache, name)
  if (!existsSync(target)) {
    const temporary = target + '.partial'
    execFileSync(windows ? 'curl.exe' : 'curl', [
      '--fail', '--silent', '--show-error', '--location', '--proto', '=https', '--retry', '3',
      '--max-time', '300', '--output', temporary, url,
    ], { stdio: 'inherit' })
    if (digest(temporary) !== expected) throw new Error('Bad download digest for ' + name)
    renameSync(temporary, target)
  }
  if (digest(target) !== expected) throw new Error('Invalid cached file ' + name)
  return target
}

function put(source, destination) {
  if (!lstatSync(source).isFile()) throw new Error('Expected a regular input file')
  const file = join(runtime, destination)
  mkdirSync(dirname(file), { recursive: true })
  copyFileSync(source, file)
}

function walk(dir, visit, prefix = '') {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const file = join(dir, entry.name)
    const name = prefix + entry.name
    if (entry.isDirectory()) walk(file, visit, name + '/')
    else if (entry.isFile()) visit(file, name)
    else throw new Error('Unexpected link in runtime sources')
  }
}

// Cross builds cannot execute Windows binaries. Check their PE signature and CPU
// alongside the pinned distribution hash and leave the boot check to the target OS.
export function verifyPE(path, machine) {
  const data = readFileSync(path)
  const offset = data.readUInt32LE(60)
  if (data.readUInt16LE(0) !== 0x5a4d || offset < 64 || offset + 24 > data.length
      || data.readUInt32LE(offset) !== 0x4550 || data.readUInt16LE(offset + 4) !== machine) {
    throw new Error('Invalid Windows binary or architecture')
  }
}

function nodeBinary(tmp) {
  const base = 'node-v' + nodeVersion + '-' + platform
  const name = base + (winTarget ? '.zip' : '.tar.gz')
  const archive = verifiedDownload('https://nodejs.org/dist/v' + nodeVersion + '/' + name, name, targets[platform])
  const binary = base + (winTarget ? '/node.exe' : '/bin/node')
  execFileSync(windows ? 'tar.exe' : 'tar', ['-xf', archive, '-C', tmp, binary, base + '/LICENSE'])
  const source = join(tmp, binary)
  if (cross) {
    verifyPE(source, 0x8664)
  } else {
    if (!windows) chmodSync(source, 0o700)
    const version = execFileSync(source, ['--version'], { encoding: 'utf8', env: { ...process.env, NODE_OPTIONS: '' } }).trim()
    if (version !== 'v' + nodeVersion) throw new Error('Unexpected Node version')
  }
  put(source, winTarget ? 'bin/node.exe' : 'bin/node')
  put(join(tmp, base, 'LICENSE'), 'licenses/node.txt')
}

function controller(tmp) {
  const dir = join(tmp, 'controller')
  mkdirSync(dir)
  for (const item of ['src', 'package.json', 'package-lock.json', 'tsconfig.json']) {
    cpSync(join(root, 'controller', item), join(dir, item), { recursive: true })
  }
  npm(dir, 'ci', '--ignore-scripts', '--no-audit', '--no-fund', ...(cross ? ['--os=win32', '--cpu=x64'] : []))
  npm(dir, 'run', 'build')
  put(join(dir, 'package.json'), 'controller/package.json')
  const drawingData = new Set(['blocks.json', 'examples/cottage.json', 'examples/lodge.json'])
  walk(join(dir, 'build', 'src'), (file, name) => {
    if (drawingData.has(name) || (name.endsWith('.js') && name !== 'credential.js')) put(file, 'controller/build/src/' + name)
  })
  // Only the platform's locked OS-vault binding is needed by optional ChatGPT sign-in.
  const target = winTarget ? 'win32-x64-msvc' : platform
  const binding = join(dir, 'node_modules', '@napi-rs', 'keyring-' + target)
  put(join(binding, 'keyring.' + target + '.node'), 'controller/build/src/plan-keyring.node')
  put(join(dir, 'node_modules', '@napi-rs', 'keyring', 'LICENSE'), 'licenses/keyring.txt')
  put(join(binding, 'LICENSE.third-party.md'), 'licenses/keyring-third-party.txt')
  walk(join(dir, 'node_modules', 'undici'), (file, name) => {
    if (name === 'LICENSE' || name === 'package.json' || name === 'index.js'
        || name.startsWith('lib/') && (name.endsWith('.js') || name.endsWith('/LICENSE'))) put(file, 'controller/node_modules/undici/' + name)
  })
  walk(join(dir, 'node_modules', 'zod'), (file, name) => {
    if (name === 'LICENSE' || name === 'package.json' || name === 'index.js'
        || name.startsWith('v4/') && name.endsWith('.js')) put(file, 'controller/node_modules/zod/' + name)
  })
}

function server() {
  const wrapper = 'gradle/wrapper/gradle-wrapper.jar'
  if (digest(join(root, wrapper)) !== '621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8') {
    throw new Error('Unexpected Gradle wrapper')
  }
  const license = verifiedDownload('https://raw.githubusercontent.com/gradle/gradle/v9.9.4/LICENSE',
    'gradle-9.9.4.LICENSE', '0d542e0c8804e39aa7f37eb00da5a762149dc682d7829451287e11b938e94594')
  put(license, 'licenses/gradle.txt')
  for (const file of [
    wrapper, 'gradle/wrapper/gradle-wrapper.properties', 'gradle/verification-metadata.xml',
    'gradlew', 'gradlew.bat', 'gradle.properties', 'settings.gradle', 'server/build.gradle', 'server/run.gradle',
    'server/src/main/resources/fabric.mod.json', 'server/src/main/resources/olympus.mixins.json',
  ]) put(join(root, file), file)
  walk(join(root, 'server/src/main/java/dev/olympus'), (file, name) => {
    if (name.endsWith('.java')) put(file, 'server/src/main/java/dev/olympus/' + name)
  })
}

// Keep attribution for the components embedded in the Vite production bundle.
function frontendLicenses() {
  for (const [name, source] of Object.entries({
    inter: '@fontsource-variable/inter/LICENSE',
    'jetbrains-mono': '@fontsource-variable/jetbrains-mono/LICENSE',
    'lucide-react': 'lucide-react/LICENSE',
    react: 'react/LICENSE',
    'react-dom': 'react-dom/LICENSE',
    scheduler: 'scheduler/LICENSE',
    'tauri-api-mit': '@tauri-apps/api/LICENSE-MIT',
    'tauri-api-apache': '@tauri-apps/api/LICENSE-APACHE-2.0',
  })) put(join(desktop, 'node_modules', source), 'licenses/' + name + '.txt')
}

function manifest() {
  const files = []
  walk(runtime, (file, path) => {
    if (path.endsWith('.jar') && path !== 'gradle/wrapper/gradle-wrapper.jar') throw new Error('Unexpected jar')
    files.push({ path, digest: digest(file), bytes: lstatSync(file).size })
  })
  files.sort((a, b) => a.path < b.path ? -1 : a.path > b.path ? 1 : 0)
  writeFileSync(join(runtime, 'manifest.json'), JSON.stringify({ version: 1, files }) + '\n')
  console.info('Prepared %d runtime files for %s with Node %s', files.length, platform, nodeVersion)
}

export function prepare() {
  mkdirSync(cache, { recursive: true })
  using tmp = mkdtempDisposableSync(join(staging, 'work-'))
  rmSync(runtime, { recursive: true, force: true })
  nodeBinary(tmp.path)
  controller(tmp.path)
  server()
  frontendLicenses()
  nativeLicenses(join(desktop, 'src-tauri'), join(runtime, 'licenses'), verifiedDownload, triple)
  manifest()
}

if (import.meta.main) prepare()
