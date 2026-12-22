// Generate an unmodified Studio export for the disposable schematic smoke server.
import { writeFile } from 'node:fs/promises'
import { designConcept } from '../src/studio/concept.ts'
import { checkedConcept } from '../src/studio/designer.ts'
import { schematicBytes } from '../src/studio/schematic.ts'

const [, , destination, size = '7', variant = '9'] = process.argv
const width = Number(size), seed = Number(variant)
if (!destination || !Number.isInteger(width) || width < 7 || width > 64 || !Number.isInteger(seed))
  throw Error('Expected an output file, optional plot width and optional seed')
const concept = designConcept('a cozy cottage', width, width, seed)
const { plan, audit } = checkedConcept(concept,
  { theme: 'hearth', tower: 'left', garden: 'rose', seed }, width, width, 'oak')
if (!audit.reachableBeds || !audit.rooms.length) throw Error('Missing furnished bedroom')
console.log(plan.name, plan.blocks.length, 'blocks', audit.rooms.map(r => r.label))
await writeFile(destination, await schematicBytes(plan))
