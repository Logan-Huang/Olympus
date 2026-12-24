import { useMemo, useState } from 'react';
import { CircleAlert, Search } from 'lucide-react';
import { humanize } from './data';
import { billSummary, matching, materialGroups, stateNames, type MaterialFilter, type MaterialRow } from './materials';
import { Swatch } from './Swatch';
import './materials.css';

const filters:[MaterialFilter,string][]=[['all','All'],['left','Still to get'],['stuck','Out of reach']];

/** In stock is green only when it covers the whole need. */
function State({row,below}:{row:MaterialRow;below?:boolean}) {
  const partly=row.state==='in_stock'&&row.left>0;
  return <span className={'material-state '+(partly?'obtainable':row.state)+(row.stuck?' stuck':'')+(below?' below':'')}>
    {partly?'Partly in stock':stateNames[row.state]}</span>;
}

/** What a design needs against what the civilization knows, can fetch and holds. */
export function MaterialTable({rows}:{rows:readonly MaterialRow[]}) {
  const [text,search]=useState('');
  const [filter,choose]=useState<MaterialFilter>('all');
  const sums=useMemo(()=>billSummary(rows),[rows]);
  const visible=useMemo(()=>matching(rows,text,filter),[rows,text,filter]);
  const groups=useMemo(()=>materialGroups(visible),[visible]);
  const share=sums.items?Math.floor(100*sums.held/sums.items):0;
  return <div className="material-table">
    <div className="row spread"><span>{sums.items.toLocaleString()} items · {sums.kinds} materials</span>
      <span className="mono">{share}% in stock</span></div>
    <span className="bar wide" role="progressbar" aria-label="Materials in stock" aria-valuenow={sums.held} aria-valuemax={sums.items}>
      <i style={{width:share+'%'}}/></span>
    {!sums.judged?<p>Discoveries and access are only known while an up to date server runs. Stock counts carried items and verified shared storage.</p>
      :sums.stuck?<p className="row danger" role="note"><CircleAlert size={15}/>{sums.stuck===1?'One material is':sums.stuck+' materials are'} out of reach for the crew right now.</p>
      :sums.left?<p>Everything missing can be gathered or crafted.</p>:<p className="good">Everything is in stock.</p>}
    <div className="material-tools">
      <label className="search"><Search size={15}/><input type="search" value={text} placeholder="Find a material" aria-label="Find a material"
        onChange={e=>search(e.target.value)}/></label>
      <div className="chips" role="group" aria-label="Show materials">{filters.map(([key,label])=>
        <button key={key} aria-pressed={filter===key} onClick={()=>choose(key)}>{label}{key==='stuck'&&!!sums.stuck&&<small>{sums.stuck}</small>}</button>)}</div>
    </div>
    <div className="table-scroll"><table>
      <thead><tr><th scope="col">Material</th><th scope="col" className="state-cell">State</th><th scope="col">Needed</th><th scope="col">In stock</th><th scope="col">Still to get</th></tr></thead>
      {groups.map(group=><tbody key={group.id}>
        <tr className="material-family"><th scope="rowgroup">{group.name}</th><td className="state-cell"/><td>{group.needed.toLocaleString()}</td><td/>
          <td>{group.left?group.left.toLocaleString():'–'}</td></tr>
        {group.rows.map(row=><tr key={row.item}>
          <th scope="row"><span className="row"><Swatch item={row.item}/><span>{humanize(row.item)}
            {row.reason&&<small className={row.stuck?'danger':''}>{row.reason}</small>}<State row={row} below/></span></span></th>
          <td className="state-cell"><State row={row}/></td>
          <td>{row.needed.toLocaleString()}</td><td>{row.stock.toLocaleString()}</td>
          <td className={row.stuck?'danger':''}>{row.left?row.left.toLocaleString():'–'}</td></tr>)}
      </tbody>)}
    </table></div>
    {!visible.length&&<p>No matching materials.</p>}
  </div>;
}
