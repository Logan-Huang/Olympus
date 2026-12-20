import { useState } from 'react';
import { Archive } from 'lucide-react';
import { dateTime, humanize, position, type Snapshot } from './data';
import { materialCoverage, sharedStock } from './stock';
import { tileImage } from './localTiles';
import './stock.css';

function Item({ id }: { id: string }) {
  const image = tileImage(id, 'inventory');
  return <span className="row">{image && <img src={image} alt="" width={16} height={16}/>}{humanize(id)}</span>;
}

export function StockPanel({ data, active }: { data: Snapshot | null; active: boolean }) {
  const [query, search] = useState('');
  if (!data?.storage) return null;
  const boxes = data.storage.filter(box => box.dimension === data.dimension);
  const stock = sharedStock(boxes, data.dimension);
  const queryText = query.trim().replaceAll('_', ' ').toLowerCase();
  const matches = boxes.filter(box => [box.kind ?? 'chest', position(box), ...Object.keys(box.items).map(humanize),
    ...Object.keys(box.reserved ?? {}).map(humanize)]
    .some(text => text.toLowerCase().includes(queryText)));
  const plan = data.project;
  const coverage = plan && plan.total > plan.completed ? materialCoverage(plan, stock) : undefined;
  const usable = boxes.filter(box => box.fresh).length;
  return <section className="panel padded stock" aria-label="Shared storage">
    <div className="row spread">
      <h2><Archive size={16}/>Shared storage</h2>
      {!!boxes.length && <small>{active ? 'Live' : dateTime(data.timestamp)} · {usable} verified of {boxes.length} recorded</small>}
    </div>
    {!boxes.length ? <p>Crew chests and barrels appear here when agents place or inspect them.</p> :
      <div className="stock-grid">
        <div>
          {coverage?.lines.length ? <>
            <div className="stock-lines">
              <table className="kit-table">
                <thead><tr><th scope="col">Material</th><th scope="col">{coverage.exact ? 'Remaining' : 'Plan'}</th>
                  <th scope="col">Shared</th><th scope="col">Gap</th></tr></thead>
                <tbody>{coverage.lines.map(({ id, amount, shared, gap }) =>
                  <tr key={id}><th scope="row"><Item id={id}/></th><td>{amount}</td><td>{shared}</td>
                    <td>{gap || <span>–</span>}</td></tr>)}</tbody>
              </table>
            </div>
            <p>Exact material matches only. Builders also check carried items and what they can craft.</p>
          </> : stock.size ? <dl className="facts stock-lines">
            {Array.from(stock).sort(([a], [b]) => a.localeCompare(b)).map(([id, count]) =>
              <div key={id}><dt><Item id={id}/></dt><dd className="mono">{count}</dd></div>)}</dl>
            : <p>No verified crew contributions.</p>}
        </div>
        <div>
          <input type="search" aria-label="Search shared storage" placeholder="Find an item, container or location"
            value={query} onChange={e => search(e.currentTarget.value)}/>
          <div className="stock-lines">
            {matches.map(box => <details key={position(box)}>
              <summary>{humanize(box.kind ?? 'chest')} <span className="mono">{position(box)}</span>
                <small>{!box.crew ? 'Observation only' : !box.opened ? 'Unopened' : !box.fresh ? 'Recheck' :
                  Object.values(box.available ?? {}).reduce((a, b) => a + b, 0) + ' shared'}</small></summary>
              <small>Recorded {dateTime(box.observedAt)}</small>
              {Object.keys(box.items).length || Object.keys(box.reserved ?? {}).length ? <dl className="facts">
                {Object.entries(box.items).map(([id, count]) => <div key={id}><dt><Item id={id}/></dt>
                  <dd className="mono">{count} · {box.available?.[id] ?? 0} shared</dd></div>)}
                {Object.entries(box.reserved ?? {}).map(([id, count]) =>
                  <div key={'reserved:' + id}><dt><Item id={id}/></dt><dd className="mono">{count} · reserved</dd></div>)}</dl>
                : <p>{box.opened === false ? 'Awaiting first inspection.' : 'Empty at last observation.'}</p>}
            </details>)}
            {!matches.length && <p>No matching containers.</p>}
          </div>
          <p>Only verified crew deposits count as shared. Changed or unloaded containers need another check.</p>
        </div>
      </div>}
  </section>;
}
