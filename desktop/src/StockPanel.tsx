import { useState } from 'react';
import { Archive } from 'lucide-react';
import { dateTime, humanize, position, type Snapshot } from './data';
import { containerPlace, materialCoverage, sharedStock } from './stock';
import { Swatch } from './Swatch';
import './stock.css';

function Item({ id }: { id: string }) {
  return <span className="row"><Swatch item={id} size={16}/>{humanize(id)}</span>;
}

export function StockPanel({ data, active }: { data: Snapshot | null; active: boolean }) {
  const [query, search] = useState('');
  if (!data?.storage) return null;
  const boxes = data.storage.filter(box => box.dimension === data.dimension);
  const stock = sharedStock(boxes, data.dimension);
  const queryText = query.trim().replaceAll('_', ' ').toLowerCase();
  const matches = boxes.filter(box => [box.kind ?? 'chest', position(box), containerPlace(box)?.text ?? '', ...Object.keys(box.items).map(humanize),
    ...Object.keys(box.reserved ?? {}).map(humanize)]
    .some(text => text.toLowerCase().includes(queryText)));
  const plan = data.project;
  const coverage = plan && plan.total > plan.completed ? materialCoverage(plan, stock) : undefined;
  const loose = boxes.filter(box => box.tidy).length, indoors = boxes.filter(box => box.home).length;
  const usable = boxes.filter(box => box.fresh).length;
  return <section className="panel padded stock" aria-label="Shared storage">
    <div className="row spread">
      <h2><Archive size={16}/>Shared storage</h2>
      {!!boxes.length && <small>{active ? 'Live' : dateTime(data.timestamp)} · {usable} verified of {boxes.length} recorded</small>}
    </div>
    {!!(indoors || loose) && <p>{indoors} {indoors === 1 ? 'container stands' : 'containers stand'} inside buildings.{loose > 0 && ' ' + loose + ' outside will be emptied and tidied up.'}</p>}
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
          <input type="search" aria-label="Search shared storage" placeholder="Find an item, building or location"
            value={query} onChange={e => search(e.currentTarget.value)}/>
          <div className="stock-lines">
            {matches.map(box => { const place = containerPlace(box); return <details key={position(box)}>
              <summary>{humanize(box.kind ?? 'chest')} <span className="mono">{position(box)}</span>
                {place && <small className={'stock-place' + (box.home ? '' : ' amber')}>{place.text}</small>}
                <small>{!box.crew ? 'Observation only' : !box.opened ? 'Unopened' : !box.fresh ? 'Recheck' :
                  Object.values(box.available ?? {}).reduce((a, b) => a + b, 0) + ' shared'}</small></summary>
              <small>Recorded {dateTime(box.observedAt)}</small>
              {Object.keys(box.items).length || Object.keys(box.reserved ?? {}).length ? <dl className="facts">
                {Object.entries(box.items).map(([id, count]) => <div key={id}><dt><Item id={id}/></dt>
                  <dd className="mono">{count} · {box.available?.[id] ?? 0} shared</dd></div>)}
                {Object.entries(box.reserved ?? {}).map(([id, count]) =>
                  <div key={'reserved:' + id}><dt><Item id={id}/></dt><dd className="mono">{count} · reserved</dd></div>)}</dl>
                : <p>{box.opened === false ? 'Awaiting first inspection.' : 'Empty at last observation.'}</p>}
            </details>; })}
            {!matches.length && <p>No matching containers.</p>}
          </div>
          <p>Only verified crew deposits count as shared. Changed or unloaded containers need another check.</p>
        </div>
      </div>}
  </section>;
}
