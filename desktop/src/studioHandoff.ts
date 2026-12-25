import { type Project } from './data.ts';
import { countBlocks, gridPlan } from './studio/grid.ts';
import type { StudioPlan } from './studio/types.ts';
import type { PreviewArea } from './houseSize.ts';

export type StudioReview = {
  file: string; session: number | null | undefined; world: string; plan: StudioPlan; area: PreviewArea | undefined;
};

/** Decode only coordinates and registered states from the checked file. No block entity data. */
export function reviewedShape(project:Project): StudioPlan | undefined {
  const r=project.schematic;
  if(!r?.drawing || r.width>128 || r.height>128 || r.length>128) return;
  const {cells,palette}=r.drawing;
  if(cells.length!==2*r.blocks || !cells.length) return;
  const grid=new Uint16Array(r.width*r.height*r.length).fill(1);
  for(let i=0;i<cells.length;i+=2) {
    const pos=cells[i]!,state=cells[i+1]!;
    if(!palette[state] || pos>=grid.length || i>0 && pos<=cells[i-2]!) return;
    grid[pos]=state+2;
  }
  return gridPlan(project.name,{width:r.width,height:r.height,depth:r.length},{palette:['structure_void','air',...palette],cells:grid,blocks:r.blocks});
}

export function matchingReview(review: StudioReview | undefined, project: Project | null | undefined,
  world: string, session: number | null | undefined) {
  const report = project?.schematic;
  if (!review || !report || review.world !== world || review.session !== session ||
      report.name !== review.file || project?.name !== designTitle(review.file)) return;
  if (sameShape(review.plan, report)) return review;
}

/** Whether a local model has the size and number of blocks the server counted. */
export function sameShape(plan: StudioPlan, report: NonNullable<Project['schematic']>) {
  return report.width === plan.width && report.length === plan.depth && report.height === plan.height &&
    report.blocks === countBlocks(plan);
}

/** "Studio-Emberridge-Cottage.schem" is "Emberridge Cottage", as the server names it in Projects. */
export function designTitle(file: string): string {
  const base = file.replace(/\.(?:schem|litematic|nbt|json)$/u, '');
  const title = base.startsWith('Studio-') ? base.replace(/^Studio-(?:Astra-)?/u,'').replace(/-/gu, ' ').trim() : base;
  return title || file;
}

/** What Projects does with a design the Studio just sent with Build in survival. */
export type Handoff =
  | { kind: 'preview' }
  | { kind: 'wait'; detail: string };

export function studioHandoff(_project: Project | null | undefined, canSend: boolean, pending: boolean): Handoff {
  if (!canSend) return { kind: 'wait', detail: 'Start the server from this dashboard to build this design.' };
  if (pending) return { kind: 'wait', detail: 'Waiting for the current server check to finish.' };
  return { kind: 'preview' };
}
