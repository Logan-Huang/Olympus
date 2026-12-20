import { activeProject, type Project } from './data.ts';

/** "Studio-Emberridge-Cottage.schem" is "Emberridge Cottage", as the server names it in Projects. */
export function designTitle(file: string): string {
  const base = file.replace(/\.(?:schem|litematic|nbt|json)$/u, '');
  const title = base.startsWith('Studio-') ? base.slice(7).replace(/-/gu, ' ').trim() : base;
  return title || file;
}

/** What Projects does with a design the Studio just sent with Build in survival. */
export type Handoff =
  | { kind: 'preview' }
  | { kind: 'replace'; active: string; detail: string }
  | { kind: 'wait'; detail: string };

export function studioHandoff(project: Project | null | undefined, canSend: boolean, pending: boolean): Handoff {
  if (!canSend) return { kind: 'wait', detail: 'Start the server from this dashboard to build this design.' };
  if (pending) return { kind: 'wait', detail: 'Waiting for the current server check to finish.' };
  if (project && activeProject(project)) {
    const progress = project.total ? ' · ' + project.completed + ' of ' + project.total + ' placed' : '';
    return { kind: 'replace', active: project.name,
      detail: project.name + ' is in progress' + progress + '. Replace it to build your design now. Its placed blocks stay.' };
  }
  return { kind: 'preview' };
}
