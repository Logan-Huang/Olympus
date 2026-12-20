import { memo } from 'react';
import type { Project } from '../data';
import { projectScene, sameProjectModel } from './projectPlan';
import { StudioScene } from './StudioScene';

type Props = { project: Project; roof?: boolean; observed?: boolean };

export const StudioProjectScene = memo(function StudioProjectScene({ project, roof = true, observed = false }: Props) {
  const view = projectScene(project, roof, observed);
  return <div className="project-scene">
    {view ? <StudioScene key={view.front} plan={view.plan} front={view.front} custom={!!project.custom} cutaway={!roof} />
      : <p role="status">No blocks to show in this view.</p>}
  </div>;
}, (a, b) => a.roof === b.roof && a.observed === b.observed && sameProjectModel(a.project, b.project));
