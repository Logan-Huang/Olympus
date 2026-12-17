/** Rebuild the three gallery plans with the same code used by Design studio. */
import { mkdirSync, writeFileSync } from 'node:fs'
import { generate } from '../desktop/src/studio/generate.ts'
import { schematicBytes } from '../desktop/src/studio/schematic.ts'

const folder = new URL('../distribution/dist/Schematics/', import.meta.url)
mkdirSync(folder, { recursive: true })
for (const brief of [
  { theme:'tide', tower:'right', garden:'rose', seed:827, facade:'clock', skyline:'grand' },
  { theme:'briar', tower:'left', garden:'lavender', seed:3289, facade:'rose', skyline:'twin' },
  { theme:'hearth', tower:'right', garden:'meadow', seed:7155, facade:'timber', skyline:'country' },
]) {
  const plan = generate(brief)
  const path = new URL(plan.name.replaceAll(' ', '-') + '.schem', folder)
  writeFileSync(path, await schematicBytes(plan))
  console.log(plan.name, plan.width, plan.height, plan.depth, plan.blocks.length, 'occupied cells, seed', brief.seed)
}
