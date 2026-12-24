// The controller's own reader of Studio requests, straight from its sources. Its build imports compiled names and uses
// TypeScript that Node does not run as it is.
import { readFileSync } from 'node:fs';
import { registerHooks, stripTypeScriptTypes } from 'node:module';
import { fileURLToPath } from 'node:url';

registerHooks({
  resolve: (name, context, next) =>
    next(context.parentURL?.includes('/controller/src/') && name.endsWith('.js') ? name.slice(0, -3) + '.ts' : name, context),
  load: (url, context, next) => url.endsWith('/controller/src/contracts.ts')
    ? { format: 'module', shortCircuit: true, source: stripTypeScriptTypes(readFileSync(fileURLToPath(url), 'utf8'), { mode: 'transform' }) }
    : next(url, context),
});
type Line = { state: 'in_stock' | 'obtainable' | 'discovered'; blocks: string[]; limit?: number };
type Order = {
  kind: 'drawing' | 'plan' | 'section'; width: number; depth: number; brief: string; map?: string[]; offer?: Line[];
  section?: { section: { id: string }; neighbours: { id: string; edge?: string }[] };
};
// Not a literal, or the compiler would check the whole controller with the settings of this package.
const source: string = new URL('../../controller/src/studio-order.ts', import.meta.url).href;
export const { studioOrder } = await import(source) as { studioOrder: (text: string) => Order | undefined };
