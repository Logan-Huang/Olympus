import { TriangleAlert } from 'lucide-react';
import { humanize, type SchematicReport as Report, type SupplyOrder } from './data';
import { feasibility, supplySteps, timeText } from './schematicFeasibility';
import { StateTag } from './ui';

/** Survival feasibility for a general schematic preview. The owner still confirms the crew before work starts. */
export function SchematicReport({ report, preview, supply }: { report: Report; preview: boolean; supply?: SupplyOrder | null | undefined }) {
  const f = feasibility(report);
  // The order belongs to one exact design. Another one is still being worked out.
  const order = supply && supply.project === report.fingerprint ? supplySteps(supply) : undefined;
  return <section className="panel padded schematic-report" aria-label="Schematic feasibility">
    <div className="row spread wrap">
      <h2>Survival feasibility</h2>
      <StateTag tone={f.tone} text={report.format.toUpperCase() + ' · ' + report.width + ' × ' + report.height + ' × ' + report.length}/>
    </div>
    <p>{f.verdict} {preview && 'Every block is placed from a worker’s own inventory and checked after placement.'}</p>
    <dl className="facts">
      <div><dt>Blocks in file</dt><dd className="mono">{report.blocks.toLocaleString()}</dd></div>
      <div><dt>Crew can source</dt><dd className="mono">{report.buildable.toLocaleString()}</dd></div>
      <div><dt>Needs supplies</dt><dd className="mono">{report.supplied.toLocaleString()}</dd></div>
      {!!f.skipped && <div><dt>Skipped</dt><dd className="mono">{f.skipped.toLocaleString()}</dd></div>}
      {!!report.temporary && <div><dt>Temporary supports</dt><dd className="mono">{report.temporary.toLocaleString()}</dd></div>}
      <div><dt>Effort, one worker</dt><dd className="mono">about {timeText(f.workerMinutes)}</dd></div>
    </dl>
    {order && <>
      {!!order.gaps.length && <div className="library-feedback" role="note" data-tone="warning">
        <TriangleAlert size={15}/>
        <div><strong>What the crew cannot get yet</strong>
          <ul>{order.gaps.map(g => <li key={g.item}>{humanize(g.item)} × {g.count.toLocaleString()}{g.reason && ' · ' + g.reason}</li>)}</ul></div>
      </div>}
      {!!order.steps.length && <details className="supply-order">
        <summary>Supply order · {order.steps.length} {order.steps.length === 1 ? 'step' : 'steps'} · about {timeText(order.minutes)} for one worker</summary>
        <ol>{order.steps.map((step, i) => <li key={i}>{step.map(job =>
          <span key={job.work + job.item}>{job.label} {job.count.toLocaleString()} {humanize(job.item)}</span>)}</li>)}</ol>
        {order.more > 0 && <small>{order.more} small jobs are not listed.</small>}
      </details>}
    </>}
    {!order && !!f.supply.length && <>
      <h3>Top supplied materials</h3>
      <dl className="facts">{f.supply.map(m => <div key={m.item}><dt>{humanize(m.item)}</dt><dd className="mono">{m.count.toLocaleString()}</dd></div>)}</dl>
      <p>Put these in settlement storage or give them to the crew. Workers wait for them and report the first blocker here.</p>
    </>}
    {!!f.sourced.length && <>
      <h3>Gathered or crafted by the crew</h3>
      <dl className="facts">{f.sourced.map(m => <div key={m.item}><dt>{humanize(m.item)}</dt>
        <dd className="mono">{m.count.toLocaleString()} · {m.source}</dd></div>)}</dl>
    </>}
    {!!report.skipped.length && <div className="library-feedback" role="note" data-tone="warning">
      <TriangleAlert size={15}/>
      <div><strong>Not built in survival</strong>
        <ul>{report.skipped.slice(0, 12).map(s => <li key={s.block}><code>{s.block}</code> × {s.count.toLocaleString()} · {s.reason}</li>)}</ul>
        <small>These cells are left as they are. A replacement needs your approval on the server: <code>/olympus substitute &lt;block&gt; &lt;replacement&gt;</code>, then preview again.</small>
      </div>
    </div>}
    {!!report.notes.length && <ul className="notes">{report.notes.map(n => <li key={n}>{n}</li>)}</ul>}
  </section>;
}
