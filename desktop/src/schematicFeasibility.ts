import type { SchematicReport } from './data.ts';

export type Feasibility = {
  tone: 'good' | 'amber' | 'danger';
  verdict: string;
  /** One worker's estimated effort in real minutes at 20 ticks per second. */
  workerMinutes: number;
  /** Items only the owner, storage or another player can provide. Largest first. */
  supply: { item: string; count: number }[];
  /** Items the crew gathers, smelts or crafts itself. Largest first. */
  sourced: { item: string; count: number; source: string }[];
  skipped: number;
};

/** Summarise the server's report without inventing counts. The server classifies every block. */
export function feasibility(report: SchematicReport, limit = 8): Feasibility {
  const supply = report.materials.filter(m => m.tier === 'supplied')
    .sort((a, b) => b.count - a.count).slice(0, limit).map(({ item, count }) => ({ item, count }));
  const sourced = report.materials.filter(m => m.tier === 'buildable')
    .sort((a, b) => b.count - a.count).slice(0, limit).map(({ item, count, source }) => ({ item, count, source }));
  const skipped = report.impossible + report.unsupported;
  const workerMinutes = Math.max(1, Math.ceil(report.effortTicks / 1200));
  if (!report.targets) return { tone: 'danger', verdict: 'Nothing in this file can be built in survival.', workerMinutes, supply, sourced, skipped };
  const verdict = report.supplied
    ? `${report.supplied} of ${report.targets} placements need supplied materials.`
    : `The crew can gather or craft all ${report.targets} placements.`;
  return { tone: report.supplied || skipped ? 'amber' : 'good', verdict, workerMinutes, supply, sourced, skipped };
}
