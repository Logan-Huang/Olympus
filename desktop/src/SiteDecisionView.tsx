import { Compass } from 'lucide-react';
import type { Project } from './data';
import './siteDecision.css';

type Site = NonNullable<Project['site']>;
type Work = Site['choice'];
type Action = Site['tiles'][number]['action'];

function method(work: Work) {
  if (work.supports) return work.fills || work.cuts ? 'Terraced foundation' : 'Timber foundation';
  return work.fills || work.cuts ? 'Level the site' : 'Natural ground';
}

function comparison(a: Work, b: Work) {
  if (b.cuts > a.cuts) return `Spares ${b.cuts - a.cuts} more soil ${b.cuts - a.cuts === 1 ? 'block' : 'blocks'} than the other option.`;
  if (b.supports > a.supports) return `Uses ${b.supports - a.supports} fewer support ${b.supports - a.supports === 1 ? 'plank' : 'planks'}.`;
  if (b.fills > a.fills) return `Saves ${b.fills - a.fills} dirt compared with the other option.`;
  return '';
}

const color = { cut: '#e49e79', fill: '#8dc3dc', timber: '#edc888' };
const glyph = { cut: '−', fill: '+', timber: '▤' };

function SurveyMap({ site }: { site: Site }) {
  const { width, depth, entrance } = site;
  const changes = new Map(site.tiles.map(t => [t.x + ',' + t.z, t]));
  const cells = [];
  // Use entrance coordinates, so the work yard is always at the bottom of the diagram.
  for (let z = -3; z < depth; z++) for (let x = -1; x <= width; x++) {
    if ((x < 0 || x >= width) && !(z === -3 && Math.abs(x - entrance) === 2)) continue;
    const id = x + ',' + z;
    const tile = changes.get(id);
    const action: Action | undefined = tile?.action;
    cells.push(<g key={id} transform={`translate(${x * 14},${(depth - 1 - z) * 14})`}>
      <rect width="12" height="12" rx="2" fill={action ? color[action] : z < 0 ? '#33373a' : '#34574d'}/>
      {action && <text x="6" y="9.5" fontSize="11" fontWeight="700" textAnchor="middle" fill="#101113">{tile?.height && tile.height > 1 ? '−' + tile.height : glyph[action]}</text>}
    </g>);
  }
  return <svg aria-label="Surveyed footprint with the entrance and work yard below" role="img"
    viewBox={`-16 -3 ${(width + 2) * 14 + 4} ${(depth + 3) * 14 + 6}`}>
    {cells}
    <path d={`M-2 -2H${width * 14}V${depth * 14}H-2Z`} fill="none" stroke="#8ec8ae" strokeWidth="1.4" />
    <path transform={`translate(${entrance * 14 + 6},${depth * 14 + 1})`} d="M-5 0H5L0 6Z" fill="#faf6e8"/>
  </svg>;
}

export function SiteDecisionView({ site, elevation }: { site: Site; elevation?: number }) {
  const { choice, alternative, feasible, shift, district } = site;
  const reused = Math.min(choice.cuts, choice.fills);
  const note = alternative && comparison(choice, alternative);
  return <section className="site-decision">
    <div className="site-diagram"><SurveyMap site={site}/></div>
    <div>
      <div className="site-bearing"><Compass size={13}/> Entrance faces {site.facing}{elevation != null && <> · Y {elevation}</>}</div>
      <h3>{method(choice)}</h3>
      <p>{shift ? `Work area moved ${shift} ${shift === 1 ? 'block' : 'blocks'} from the surveyor.` : 'Work area at the surveyor’s position.'}
        {' '}{reused > 0 && `Reuse up to ${reused} dirt from the cuts. `}{note || (district ? 'Checked spacing and door alignment with nearby homes.' :
        choice.supports ? 'Support the low spots under the floor.' : !site.tiles.length ? 'Keep the original ground intact.' : '')}</p>
      <div className="site-key">
        <span style={{color:color.cut}}>− {choice.cuts} cut</span><span style={{color:color.fill}}>+ {choice.fills} fill</span>
        <span style={{color:color.timber}}>▤ {choice.supports} timber</span>
      </div>
      {site.planned != null && site.overlap != null && <small>
        {site.overlap} of {site.planned} planned blocks overlap terrain ({(100 * site.overlap / site.planned).toFixed(1)}%, limit 30%)
      </small>}
      <small>{site.compared} checked · {feasible} feasible at this viewpoint</small>
    </div>
  </section>;
}
