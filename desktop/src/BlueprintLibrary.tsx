import { useEffect, useRef, useState } from 'react';
import { FileBox, FileCheck2, FileUp, FolderOpen, RefreshCw, TriangleAlert } from 'lucide-react';
import { activeProject, BlueprintFile } from './data';
import { blueprintExtensions } from './blueprintImport';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import { designTitle, studioHandoff } from './studioHandoff';
import './blueprintLibrary.css';

export function BlueprintLibrary({ monitor: m, ask, incoming, received }: { monitor: Monitor; ask: Ask;
  /** A file the Design studio just saved. It is reviewed exactly like a file chosen here. */
  incoming?: string; received?: () => void }) {
  const input = useRef<HTMLInputElement>(null);
  const review = useRef<{ name: string; session: number | null } | null>(null);
  const [saved, remember] = useState('');
  const [error, reject] = useState('');
  const [copying, copy] = useState(false);
  // A design sent with Build in survival waits here while another project is active.
  const [waiting, hold] = useState<string>();
  const files = m.host?.blueprintFiles.filter(name => BlueprintFile.safeParse(name).success) ?? [];
  const busy = activeProject(m.data?.project);
  const pending = m.previewResult?.kind === 'pending';
  const ready = m.canSend && !busy && !pending;
  const last = m.previewResult && m.previewCheck?.file;
  const candidate = [last, saved, m.data?.project?.name].find(name => name && files.includes(name)) ?? files[0];

  useEffect(() => {
    if (!incoming) return;
    received?.();
    reject('');
    review.current = m.host && m.managed ? { name: incoming, session: m.host.startedAt } : null;
    remember(incoming);
    hold(incoming);
  }, [incoming, received, m.host, m.managed]);

  // The native list may arrive one poll after the save. Never reopen a check in another launch.
  // While a project is active the design stays queued, and the owner can replace that project below.
  useEffect(() => {
    const queued = review.current;
    if (!queued || saved !== queued.name) return;
    if (queued.session !== m.host?.startedAt || !m.managed) {
      review.current = null;
      hold(undefined);
    } else if (ready && m.host.blueprintFiles.includes(queued.name)) {
      review.current = null;
      hold(undefined);
      // The owner already asked for this design. Check it now, then choose a crew in its review.
      m.perform({ type: 'preview', file: queued.name })
        .catch(reason => reject(reason instanceof Error ? reason.message : 'The server did not accept this preview.'));
    }
  }, [busy, ready, saved, m]);

  async function choose(file: File) {
    reject('');
    copy(true);
    review.current = null;
    try {
      const name = await m.copyBlueprint(file);
      if (ready && m.host) review.current = { name, session: m.host.startedAt };
      remember(name);
    } catch (reason) {
      reject(reason instanceof Error ? reason.message : 'Could not import this blueprint.');
    } finally {
      copy(false);
    }
  }

  if (!m.native || m.file || !m.host) return null;
  const result = m.previewResult;
  const problem = result && ['timeout', 'rejected', 'unsupported'].includes(result.kind);
  const note = !m.managed ? 'Start the server from this dashboard to preview and build.'
    : busy ? 'Replace the active project to preview another file.'
    : 'The server checks each plan before you can assign a crew.';
  const handoff = waiting ? studioHandoff(m.data?.project, m.canSend && m.managed, pending) : null;
  return <section className="panel padded blueprint-library" aria-label="Blueprint library">
    {waiting && handoff?.kind === 'replace' && <div className="library-feedback library-handoff" role="alert" data-tone="warning">
      <TriangleAlert size={15}/>
      <div><strong>{designTitle(waiting)}</strong> is ready to build. {handoff.detail}
        <div className="row wrap">
          <button className="primary" disabled={!m.canSend || m.busy} onClick={() => ask({ type: 'replaceProject' })}>
            <RefreshCw size={15}/>Replace {handoff.active}</button>
          <button onClick={() => { review.current = null; hold(undefined); }}>Keep {handoff.active}</button>
        </div></div>
    </div>}
    <div className="row spread wrap">
      <div className="row">
        <span className="library-icon"><FileBox size={22}/></span>
        <div><h2>Blueprint library <small>{files.length} {files.length === 1 ? 'file' : 'files'}</small></h2>
          <p>SCHEM, Litematic or NBT up to 8 MiB · Olympus JSON up to 48 KiB</p></div>
      </div>
      <div className="row wrap">
        <input type="file" hidden ref={input} accept={blueprintExtensions} onChange={event => {
          const file = event.currentTarget.files?.[0];
          event.currentTarget.value = '';
          if (file) void choose(file);
        }}/>
        <button disabled={!m.canImport || pending || copying} onClick={() => input.current?.click()}>
          <FileUp size={15}/>{copying ? 'Importing…' : ready ? 'Import and review' : 'Import file'}</button>
        {!!files.length && <button disabled={!ready || !candidate}
          onClick={() => { reject(''); if (candidate) ask({ type: 'preview', file: candidate }); }}>
          <FolderOpen size={15}/>Preview file</button>}
      </div>
    </div>
    <div className="library-feedback" role={error || problem ? 'alert' : 'status'}
      data-tone={error || problem ? 'warning' : result?.kind === 'ready' ? 'good' : 'normal'}>
      {error || problem ? <TriangleAlert size={15}/> : (saved || result) && <FileCheck2 size={15}/>}
      <div>{error || <>{(last || saved) && <code>{last || saved}</code>}
        {result?.text ?? (saved ? 'Saved locally. ' + note : note)}</>}</div>
    </div>
    <details><summary>Compatible survival builds</summary>
      <p>Choose a flat starter shelter or a small house with a centered door and a gabled roof.
        House fronts can be 5 or 7 blocks wide and 5–7 blocks deep. Large Studio exports exceed these limits.</p>
      <p>Olympus stores a private copy in the instance library. Duplicate names get a number.
        Importing does not place blocks. Construction uses the exact materials in the approved plan.</p>
    </details>
  </section>;
}
