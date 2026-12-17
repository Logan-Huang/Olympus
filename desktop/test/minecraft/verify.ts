/** Optional JDK integration check. Run with Node 24 after :server:extractLibraries. */
import { spawnSync } from 'node:child_process'
import { globSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { delimiter, join, resolve } from 'node:path'
import { facades, gardens, Palette, skylines } from '../../src/studio/brief.ts'
import { generate } from '../../src/studio/generate.ts'
import { schematicBytes } from '../../src/studio/schematic.ts'
import { themes } from '../../src/studio/types.ts'

const libraries = resolve(import.meta.dirname, '../../../server/build/libraries/META-INF')
const jars = ['versions', 'libraries'].flatMap(folder =>
  globSync('**/*.jar', { cwd: join(libraries, folder) }).map(path => join(libraries, folder, path)))
if (!jars.length) throw new Error('Run the Gradle :server:extractLibraries task first')
const dir = mkdtempSync(join(tmpdir(), 'olympus-check-'))
try {
  let seed = 753
  for (const theme of themes) for (const tower of Palette.shape.tower.options) {
    for (const garden of gardens) {
      for (const facade of facades) for (const skyline of skylines) {
        const plan = generate({ theme, tower, garden, facade, skyline, seed: seed++ })
        const file = join(dir, [theme, tower, garden, facade, skyline].join('-'))
        writeFileSync(file + '.json', JSON.stringify(plan))
        writeFileSync(file + '.schem', await schematicBytes(plan))
      }
    }
  }
  for (const [i, file] of process.argv.slice(2).entries()) {
    const stat = statSync(file)
    if (!file.endsWith('.schem') || !stat.isFile() || stat.size > 4 * 1024 * 1024) throw new Error('Invalid sample')
    writeFileSync(join(dir, 'sample-' + i + '.schem'), readFileSync(file))
  }
  const check = spawnSync('java', ['-Xmx384m', '-cp', jars.join(delimiter), join(import.meta.dirname, 'VerifyStudio.java')], {
    cwd: dir, stdio: 'inherit', timeout: 120_000,
  })
  if (check.error) throw check.error
  if (check.status !== 0) throw new Error('Minecraft did not validate the Studio exports')
} finally {
  rmSync(dir, { recursive: true, force: true })
}
