import type { Chest, Project } from './data';

/** A last-seen count can tell a worker where to check. It cannot pay for a build. */
export function sharedStock(boxes: readonly Chest[], dimension: string) {
  const stock = new Map<string, number>();
  for (const box of boxes) {
    if (!box.crew || !box.fresh || !box.opened || box.dimension !== dimension) continue;
    for (const [id, amount] of Object.entries(box.available ?? {})) {
      if (amount > 0 && amount <= (box.items[id] ?? 0)) stock.set(id, (stock.get(id) ?? 0) + amount);
    }
  }
  return stock;
}

/** Match finished blocks exactly. Timber conversions and what a worker is carrying
 * are accounted for by the server when it actually assigns the supply trip. */
export function materialCoverage(plan: Project, stock: Map<string, number>) {
  const needed = new Map(Object.entries(plan.materials));
  const exact = plan.completed === (plan.placedIndices?.length ?? 0) && plan.blocks.length === plan.total;
  if (exact) for (const index of plan.placedIndices ?? []) {
    const id = plan.blocks[index]?.item;
    if (id && needed.has(id)) needed.set(id, Math.max(0, needed.get(id)! - 1));
  }
  const lines = Array.from(needed, ([id, amount]) => {
    const shared = stock.get(id) ?? 0;
    return { id, amount, shared, gap: Math.max(0, amount - shared) };
  }).filter(row => row.amount > 0);
  return { lines, exact };
}

/** Crew storage belongs inside buildings. Boxes left in the open are emptied and picked up by the crew.
 * A double chest is two entries, one for each half with its own slots, so nothing is counted twice. */
export function containerPlace(box: Pick<Chest, 'home' | 'tidy'>) {
  if (box.home) return { text: 'In ' + box.home };
  if (box.tidy) return { text: 'Outside, will be tidied up' };
  return undefined;
}
