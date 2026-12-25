import type { SchematicReport, SupplyOrder } from './data.ts';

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
    ? `${report.supplied.toLocaleString()} of ${report.targets.toLocaleString()} placements need supplied materials.`
    : `The crew can gather or craft all ${report.targets.toLocaleString()} placements.`;
  return { tone: report.supplied || skipped ? 'amber' : 'good', verdict, workerMinutes, supply, sourced, skipped };
}

/** Real time in words. A large base takes days, which nobody reads well in minutes. */
export function timeText(minutes: number) {
  if (minutes < 60) return minutes + ' min';
  const hours = Math.round(minutes / 60);
  return hours < 48 ? hours + (hours === 1 ? ' hour' : ' hours') : Math.round(hours / 24) + ' days';
}

const works:Record<string,string> = { stock: 'Take from storage', gather: 'Gather', mine: 'Mine', trip: 'Fetch from afar', smelt: 'Smelt',
  strip: 'Strip', harden: 'Harden', cut: 'Cut', dye: 'Dye', craft: 'Craft' };
/** The server's order of supply as steps in which everything can be done side by side. */
export function supplySteps({ order }: SupplyOrder) {
  const steps = new Map<number, { work: string; label: string; item: string; count: number }[]>();
  for (const { step, work, item, count } of order.jobs)
    steps.set(step, [...steps.get(step) ?? [], { work, label: works[work] ?? work, item, count }]);
  return { gaps: order.gaps, more: order.more, minutes: Math.max(1, Math.ceil(order.ticks / 1200)),
    steps: [...steps].sort(([a], [b]) => a - b).map(([, jobs]) => jobs) };
}
