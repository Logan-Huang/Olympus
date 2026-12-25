import { invoke, isTauri } from '@tauri-apps/api/core'
import type { StudioPlan } from './types.ts'

import { encode } from '../../../controller/src/sponge.ts'
export { MAX_VOLUME, MAX_PALETTE, vanilla } from '../../../controller/src/sponge.ts'

/** The blueprint library file for a Studio design: an ASCII name of at most 40 characters plus .schem. */
export function blueprintName(name: string): string {
  const tail = name.normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-zA-Z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '').slice(0, 33).replace(/-+$/, '')
  return 'Studio-' + (tail || 'design') + '.schem'
}

/** A complete, gzip-compressed .schem for browser downloads or offline Node 24 tools. */
export async function schematicBytes(plan: StudioPlan): Promise<Uint8Array<ArrayBuffer>> {
  const input = new Blob([encode(plan)]).stream()
  const gzip = input.pipeThrough(new CompressionStream('gzip'))
  return new Uint8Array(await new Response(gzip).arrayBuffer())
}

function base64(bytes: Uint8Array): string {
  let binary = ''
  for (let offset = 0; offset < bytes.length; offset += 8192) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192))
  }
  return btoa(binary)
}

/** Called only by the explicit Studio save action. No path or server command crosses the bridge. */
export async function exportSchematic(plan: StudioPlan): Promise<string> {
  const name = plan.name.normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-zA-Z0-9]+/g, '-').slice(0, 72)
    .replace(/^-+|-+$/g, '') || 'Design'
  if (isTauri()) {
    // Native gzip also works on older WebKit installations without CompressionStream.
    return invoke<string>('save_schematic', { name, data: base64(encode(plan)) })
  }
  const bytes = await schematicBytes(plan)
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'Olympus-' + name + '.schem'
  try {
    document.body.append(link)
    link.click()
    return link.download
  } finally {
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30_000)
  }
}
