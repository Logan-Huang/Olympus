import { execFileSync } from 'node:child_process'
import { lstatSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'

// These published crates identify a license but omit the text from their archive.
// Use the upstream commit referenced by the crate or the SPDX license list.
function supplemental(pkg, download) {
  const spdx = 'https://raw.githubusercontent.com/spdx/license-list-data/v3.27.0/text/'
  const file = (url, name, hash) => [download(url, name, hash)]
  switch (pkg.repository) {
    case 'https://github.com/madsmtm/objc2':
      // LICENSE.md is byte-identical across all five objc2 project revisions in this build.
      return [
        ...file('https://raw.githubusercontent.com/madsmtm/objc2/d7d2fa23ceaa5e6096c923b081040e5d81b3b9df/LICENSE.md',
          'objc2-notice.md', '7f976f7e9cb2d87df7230606feb932c3f21ac0e664045a775b600046ff850c54'),
        ...file(spdx + 'MIT.txt', 'spdx-MIT.txt', 'b05785f9f18e6716bab63424b11454513b9943a222595b70411009202fc592b5'),
      ]
    case 'https://github.com/dropbox/rust-alloc-no-stdlib':
      return file('https://raw.githubusercontent.com/dropbox/rust-alloc-no-stdlib/0a81fd6928ea3b33c8cd484aa4575d50ffb98012/LICENSE',
        'alloc-stdlib-LICENSE.txt', 'c0c56f26d9c051cac4d200c34c84e7ae9aaa853e01a982a1df08b09931e518ae')
    case 'https://github.com/wravery/webview2-rs':
      return file('https://raw.githubusercontent.com/wravery/webview2-rs/edc2caf886175ccaebe86078c9cfe1ae2a187328/LICENSE',
        'webview2-rs.txt', '0dcf41516e608bbcb6cdc5229feb7b86fe4a643b85e7df251133c93408fdac73')
    case 'https://github.com/servo/stylo':
      return file(spdx + 'MPL-2.0.txt', 'spdx-MPL-2.0.txt', '66a3107d5ad6a058aab753eaac2047ccb2ed0e39465dd0fe5844da3e300d5172')
    default:
      throw new Error('Missing upstream license for ' + pkg.id)
  }
}

// Walk normal target dependencies in the locked, feature-resolved Cargo graph.
// The compiler also links the standard library, with its own upstream notices.
export function nativeLicenses(cwd, dest, download, target) {
  const run = (command, ...args) => execFileSync(command, args, {
    cwd, encoding: 'utf8', maxBuffer: 32 * 1024 * 1024,
  }).trim()
  const host = target ?? run('rustc', '-vV').match(/^host: (.+)$/m)?.[1]
  if (!host) throw new Error('Cannot determine the native build target')
  const config = JSON.parse(run('cargo', 'metadata', '--locked', '--format-version', '1',
    '--features', 'packaged', '--filter-platform', host))
  const packages = new Map(config.packages.map(pkg => [pkg.id, pkg]))
  const nodes = new Map(config.resolve.nodes.map(node => [node.id, node]))
  const graph = new Set([config.resolve.root])
  for (const id of graph) {
    for (const dep of nodes.get(id).deps) {
      if (dep.dep_kinds.some(kind => kind.kind === null)
          && !packages.get(dep.pkg).targets.some(target => target.kind.includes('proc-macro'))) {
        graph.add(dep.pkg)
      }
    }
  }
  graph.delete(config.resolve.root)
  const sections = ['Olympus native dependencies for ' + host,
    'Unmodified upstream sources are available at the exact crate archive links listed below.']
  for (const id of [...graph].sort()) {
    const pkg = packages.get(id)
    const dir = dirname(pkg.manifest_path)
    const paths = readdirSync(dir).filter(name => /^(licen[cs]e|copying|unlicense|notice|copyright)/i.test(name))
      .filter(name => lstatSync(join(dir, name)).isFile()).sort().map(name => join(dir, name))
    if (pkg.name === 'winapi-x86_64-pc-windows-gnu' && paths.length === 0) {
      // The import library crate omits notices. Use its locked sibling from the same upstream project.
      const source = [...graph].map(key => packages.get(key))
        .find(other => other.name === 'winapi' && other.repository === pkg.repository)
      if (!source) throw new Error('Missing Windows API notices')
      paths.push(...['LICENSE-MIT', 'LICENSE-APACHE'].map(file => join(dirname(source.manifest_path), file)))
    }
    if (paths.length === 0) paths.push(...supplemental(pkg, download))
    const archive = 'https://crates.io/api/v1/crates/' + pkg.name + '/' + pkg.version + '/download'
    const notices = paths.map(file => new TextDecoder('utf-8', { fatal: true }).decode(readFileSync(file)).trim())
    if (notices.some(text => !text)) throw new Error('Empty license for ' + id)
    sections.push([pkg.name + ' ' + pkg.version, pkg.license, ...pkg.authors, archive, ...notices].join('\n'))
  }
  writeFileSync(join(dest, 'rust-crates.txt'), sections.join('\n\n') + '\n')
  const standard = join(run('rustc', '--print', 'sysroot'), 'share', 'doc', 'rust', 'COPYRIGHT-library.html')
  writeFileSync(join(dest, 'rust-library.html'), readFileSync(standard))
  console.info('Collected notices for the Rust standard library and %d native crates', graph.size)
}
