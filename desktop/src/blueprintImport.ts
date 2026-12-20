import { BlueprintFile, type Snapshot } from './data.ts';

export const blueprintExtensions = '.schem,.litematic,.nbt,.json';
const formats = new Set(blueprintExtensions.split(','));

/** Only the identifier reaches the native host. UTF-8 user filenames may include spaces or accents. */
export function libraryName(filename: string) {
  if (!filename || filename.length > 512 || /[\\/:<>"|?*\p{Cc}\p{Cf}]/u.test(filename))
    throw new Error('Choose a file with a simple name.');
  const split = filename.lastIndexOf('.');
  const extension = filename.slice(split).toLowerCase();
  if (split <= 0 || !formats.has(extension))
    throw new Error('Choose a .schem, .litematic, .nbt or .json blueprint.');
  const stem = filename.slice(0, split).normalize('NFKD').replace(/\p{M}+/gu, '')
    .replace(/[^A-Za-z0-9_-]+/g, '-').replace(/^[-_]+/, '').slice(0, 48).replace(/[-_]+$/, '') || 'Blueprint';
  const clean = BlueprintFile.safeParse(stem + extension);
  return clean.success ? clean.data : BlueprintFile.parse('Blueprint-' + stem + extension);
}

export async function blueprintPayload(input: Pick<File, 'name' | 'size' | 'arrayBuffer'>) {
  const name = libraryName(input.name);
  // Binary structures match the server's 8 MiB general schematic limit. Olympus JSON stays small.
  const kib = name.endsWith('.json') ? 48 : 8192;
  if (!input.size) throw new Error('This blueprint is empty.');
  if (input.size > kib * 1024) throw new Error('Choose a blueprint up to ' + (kib >= 1024 ? kib / 1024 + ' MiB.' : kib + ' KiB.'));
  const bytes = new Uint8Array(await input.arrayBuffer());
  if (bytes.length !== input.size) throw new Error('The blueprint changed. Select it again.');
  let binary = '';
  for (let offset = 0; offset < bytes.length; offset += 8192)
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192));
  return { name, data: btoa(binary) };
}

export type PreviewCheck = { file: string; since: number; session: number | null };

export function previewOutcome(request: PreviewCheck | null, data: Pick<Snapshot, 'events' | 'project' | 'timestamp'> | null,
  session: number | null | undefined, now: number) {
  if (!request || session !== request.session) return null;
  const project = data?.project;
  const rejected = data?.events.findLast(e => e.timestamp >= request.since && e.agent === 'Olympus'
    && e.status === 'rejected' && e.detail.startsWith('Blueprint rejected.'));
  if (project?.status.startsWith('preview') && project.name === request.file && data!.timestamp > request.since) {
    return project.status === 'preview ready'
      ? { kind: 'ready', text: 'The server approved this preview. Review the plan before assigning a crew.' } as const
      : { kind: 'unsupported', text: 'Preview only. This layout cannot be built by the crew.' } as const;
  }
  if (rejected) return { kind: 'rejected', text: rejected.detail } as const;
  if (data && data.timestamp > request.since && project && !project.status.startsWith('preview')) return null;
  if (now - request.since > 15_000)
    return { kind: 'timeout', text: 'No matching preview arrived. Check the server activity before retrying.' } as const;
  return { kind: 'pending', text: 'Checking blueprint geometry and materials on the server…' } as const;
}
