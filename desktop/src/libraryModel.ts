import { useEffect, useState } from 'react';
import type { Project } from './data';
import { readLibrarySchematic } from './runtime';
import { sameShape } from './studioHandoff';
import type { StudioPlan } from './studio/types';

/** A large file comes back from the server without a drawing. Its model is read once from the copy in the library. */
export function useLibraryModel(project: Project | null | undefined, files: readonly string[] | undefined, wanted: boolean): StudioPlan | undefined {
  const [model, show] = useState<{ key: string; plan: StudioPlan }>();
  const report = project?.schematic;
  const key = wanted && report && report.name.endsWith('.schem') && files?.includes(report.name) ? report.fingerprint + ' ' + report.name : '';
  useEffect(() => {
    if (!key || !report) return;
    let left = false;
    void (async () => {
      try {
        const [{ readSchematic }, bytes] = await Promise.all([import('./studio/readSchematic'), readLibrarySchematic(report.name)]);
        const plan = await readSchematic(new File([bytes], report.name));
        // The file may have been replaced since the server looked at it.
        if (!left && sameShape(plan, report)) show({ key, plan });
      } catch { /* The page then keeps its written report. */ }
    })();
    return () => { left = true; };
  }, [key]);
  return model && model.key === key ? model.plan : undefined;
}
