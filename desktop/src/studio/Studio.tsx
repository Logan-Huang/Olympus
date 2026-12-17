import { useMemo, useState, type Dispatch, type SetStateAction } from 'react';
import { ArrowRight, Bot, Check, ChevronRight, Dices, Download, Layers, LoaderCircle, OctagonX, Play,
  Redo2, Search, SlidersHorizontal, Sparkles, Undo2, X } from 'lucide-react';
import { AgentSlots, humanize, modelFor, worldScope } from '../data';
import type { Monitor, Page } from '../monitor';
import { studioBrief } from '../runtime';
import { Mark, Modal } from '../ui';
import { themes, type StudioBrief, type StudioPlan } from './types';
import { description, facades, gardens, interpret, materialsOf, maxSeed, readPreferences, reroll, revise, Seed, skylines,
  StudioAnswer, type Book, type Edition } from './brief';
import { generate } from './generate';
import { TerrainFit } from './TerrainFit';
import { raised, type Grade } from './grade';
import { StudioScene } from './StudioScene';
import { exportSchematic } from './schematic';
import './studio.css';

type Theme = StudioBrief['theme'];
type Props = { monitor:Monitor; book:Book; edit:Dispatch<SetStateAction<Book>>; go:(page:Page)=>void; halt? :()=>void };
const examples = [
  'An enchanted hall with plum roofs, a rose window, twin turrets and lavender paths.',
  'A warm terracotta country keep with a timber gable, a meadow and a tower on the left.',
  'A coastal manor with teal roofs, a clock, rose terraces and a tall spire on the right.',
];
const tones = {
  hearth:['#572d27','#984233','#cf6943','#edab70','Warm terracotta'],
  tide:['#183341','#195e68','#359990','#8fd5bc','Steep teal roofs'],
  briar:['#3f2647','#723562','#ac5192','#e6a5d3','Plum and amethyst'],
} as const;

/** Original roof silhouettes use each design's material palette. */
function Roof({theme}:{theme:Theme}) {
  const [night,shade,tile,glint] = tones[theme];
  const ridge = theme==='tide'? 5 : theme==='hearth'? 11 : 7;
  return <svg viewBox="0 0 88 53" aria-hidden="true" className="studio-roof">
    <rect width="88" height="53" fill={night}/>
    <circle cx="66" cy="17" r="10" fill={glint} opacity=".53"/>
    <path fill={shade} d="M0 33 10 24 16 30 25 13 33 25 42 22 53 29 65 19 77 28 88 15 V53H0Z"/>
    <path fill={night} d="M-2 48 18 27 30 36 43 17 57 37 74 26 92 43V53H-2Z"/>
    <path d="M5 42 20 24 37 42V53H8Z" fill={glint}/><path d="M20 24 31 24 44 40 34 42Z" fill={tile}/>
    <path d="M0 45 20 22 38 44H31L20 30 6 45ZM13 53V41H17V53ZM21 53V41H25V53Z" fill={night}/>
    <path d={'M27 38 48 '+ridge+' 67 38V53H27Z'} fill="#e8ce9a"/>
    <path d={'M48 '+ridge+'H60L81 38H65Z'} fill={tile}/>
    <path d={'M23 40 48 '+ridge+' 70 40H63L48 '+(ridge+9)+' 30 40Z'} fill={night}/>
    <path d={'M23 39 48 '+ridge+' 69 39'} fill="none" stroke={glint} strokeWidth="2"/>
    <path d="M31 41H65V46H31ZM34 40H38V53H34ZM56 40H60V53H56ZM45 53V35H50V53Z" fill={night}/>
    <path d="M34 42H62" fill="none" stroke={tile} strokeWidth="1.4"/>
    <path d="M70 53V40L77 17 84 40V53Z" fill={shade}/><path d="M66 41 77 13 87 41Z" fill={tile}/>
    <path d="M66 41 77 13 78 41Z" fill={night}/><path d="M75 46H79V52H75Z" fill={glint}/>
  </svg>;
}

function Materials({plan,close}:{plan:StudioPlan;close:()=>void}) {
  const [search,filter]=useState('');
  const rows=useMemo(()=>materialsOf(plan),[plan]);
  const visible=rows.filter(([key])=>key.includes(search.trim().toLowerCase().replaceAll(' ','_')));
  return <Modal drawer title="Schematic materials" close={close}>
    <div className="studio-materials">
      <h2>{plan.name}</h2>
      <p>{plan.blocks.length.toLocaleString()} blocks · {rows.length} materials. Counts include the landscape and both halves of tall blocks. Each row combines all orientations and states.</p>
      <label className="search"><Search size={15}/><input type="search" value={search} placeholder="Find a block" aria-label="Find a block"
        onChange={e=>filter(e.target.value)}/></label>
      <table><thead><tr><th>Block</th><th>Quantity</th></tr></thead><tbody>
        {visible.map(([name,count])=><tr key={name}>
          <td title={'minecraft:'+name}>{humanize(name)}</td><td>{count.toLocaleString()}</td></tr>)}
      </tbody></table>
      {!visible.length && <p>No matching blocks.</p>}
    </div>
  </Modal>;
}

function SeedControl({seed,change}:{seed:number; change:(seed:number)=>void}) {
  const [value,set]=useState(String(seed));
  const parsed=Seed.safeParse(Number(value)).data;
  return <div className="studio-seed">
    <label>Seed<input type="number" min={1} max={maxSeed} value={value} aria-invalid={!parsed}
      onChange={e=>set(e.target.value)} onKeyDown={e=>{
        if (e.key==='Enter') e.currentTarget.blur();
        if (e.key==='Escape') set(String(seed));
      }} onBlur={()=>{if (parsed && parsed!==seed) change(parsed);else set(String(seed));}}/></label>
    <button title="Try a new seed with the current design" onClick={()=>change(reroll(seed))}><Dices size={16}/>Reroll</button>
  </div>;
}

export default function Studio({monitor:m,book,edit,go,halt}:Props) {
  const edition=book.editions[book.index]!;
  const current=edition.brief;
  const plain=useMemo(()=>generate(current),[current]);
  const [surveying,survey]=useState(false);
  const [site,setSite]=useState<{scope:string; grade:Grade}>();
  const scope=worldScope(m.data);
  const grade=site?.scope===scope ? site.grade : undefined;
  const plan=useMemo(()=>grade?raised(plain,grade):plain,[plain,grade]);
  const [materials,showMaterials]=useState(false);
  const [working,setWorking]=useState(false);
  const [saving,setSaving]=useState(false);
  const [notice,report]=useState<{msg:string;bad?:boolean}>();
  const [example,nextExample]=useState(0);
  const route=(id:string)=>m.host && !m.fault ? modelFor(m.host.launch,id) : null;
  const candidates=(m.host?.roster ?? []).filter(a=>AgentSlots.safeParse(a.slot).success);
  const player=candidates.find(a=>a.slot===book.slot) ?? candidates.find(a=>route(a.slot)) ?? candidates[0];
  const model=player ? route(player.slot) : null;
  const move=(index:number)=>{report(undefined);edit(old=>({...old,index}));};
  // A slow local reply may finish after the user navigates away and edits another design.
  const apply=(next:Edition)=>{report(undefined);edit(old=>old===book?revise(old,next):old);};
  const direct=(patch:Partial<StudioBrief>)=>apply({brief:{...current,...patch},source:'Direct settings'});
  const text=(value:string)=>edit(old=>({...old,text:value}));
  const busy=saving || working;
  async function propose() {
    if (busy) return;
    const message=description.safeParse(book.text.replace(/[\r\n\t]+/gu,' '));
    if (!message.success) return report({msg:'Write a plain brief of up to 512 characters.',bad:true});
    const prompt=message.data;
    let fields: ReturnType<typeof readPreferences>;
    try { fields=readPreferences(prompt); }
    catch { return report({msg:'Use a whole seed from 1 to 9,999,999.',bad:true}); }
    const known=Object.values(fields).some(value=>value!=null);
    if ((!model || !player) && !known) {
      return report({msg:'Include a roof color, tower side, garden or seed. Try an example for ideas.',bad:true});
    }
    report(undefined);
    setWorking(true);
    try {
      const {seed,...locked}=fields;
      if (!model || !player || Object.values(locked).every(Boolean)) {
        apply({brief:interpret(prompt,current),source:'Brief keywords'});
        return;
      }
      const answer=StudioAnswer.parse(await studioBrief({
        slot:player.slot, model, brief:prompt, seed:seed ?? current.seed, locked,
      }));
      if (answer.model!==model && answer.model!==model+':latest') throw new Error();
      const brief=interpret(prompt,current,answer.design);
      const overridden=Object.entries(answer.design).some(([k,v])=>brief[k as keyof StudioBrief]!==v);
      apply({brief,source:player.alias+' · '+answer.model+' · '+answer.elapsedMs+' ms',
        detail:overridden?'Explicit brief choices took priority.':undefined});
    } catch {
      if (known) apply({brief:interpret(prompt,current),source:'Brief keywords',detail:'The assigned model did not return a usable design.'});
      else report({msg:'No local model result. Check Ollama or specify a color, tower side or garden.',bad:true});
    } finally { setWorking(false); }
  }
  async function save() {
    if (busy) return;
    setSaving(true);report(undefined);
    try {
      const file=await exportSchematic(plan);
      report({msg:(m.native?'Saved to ':'Download requested for ')+file});
    } catch (reason) {
      report({msg:typeof reason==='string'?reason:'Could not export this schematic. Check the download folder and try again.',bad:true});
    } finally { setSaving(false); }
  }
  return <>
    <header className="studio-head">
      <div><h1>Design studio</h1>
        <div className="context">Schematic export only <span>·</span>
          <button className="more" onClick={()=>go('Projects')}>Survival builds in Projects<ChevronRight size={14}/></button>
        </div>
      </div>
      <div className="actions wrap">
        {halt && <button className={m.data?.stopped?'':'danger-btn'} onClick={halt}>
          {m.data?.stopped?<><Play size={14}/>Resume agents</>:<><OctagonX size={14}/>Stop all agents</>}</button>}
        {grade?<button onClick={()=>setSite(undefined)} disabled={busy}>Remove foundation</button>:
          !!m.data?.terrain.length&&<button onClick={()=>survey(true)} disabled={busy}>Fit terrain</button>}
        <button onClick={()=>showMaterials(true)}><Layers size={15}/>Materials</button>
        <button onClick={()=>void save()} disabled={busy} className="primary"><Download size={16}/>{saving?'Exporting…':'Export .schem'}</button>
      </div>
    </header>
    <div className="studio-grid">
      <section className="studio-stage panel" aria-label="Current design">
        <div className="studio-canvas"><StudioScene plan={plan}/></div>
        <div className="studio-caption row spread">
          <div><h2>{plan.name}</h2><small title="Width × depth × height">{plan.width} × {plan.depth} × {plan.height}
            <i>·</i>{plan.blocks.length.toLocaleString()} blocks</small>
            {grade&&<small>Study origin {grade.x}, {grade.low+1}, {grade.z-(plan.depth-plain.depth)}
              <i>·</i>{grade.observed}/{grade.surface.length} columns observed</small>}</div>
          <div className="actions">
            <button className="icon" aria-label="Undo design" title="Undo" disabled={busy || !book.index} onClick={()=>move(book.index-1)}><Undo2/></button>
            <button className="icon" aria-label="Redo design" title="Redo" disabled={busy || book.index+1===book.editions.length} onClick={()=>move(book.index+1)}><Redo2/></button>
          </div>
        </div>
      </section>
      <section className="panel studio-tools" aria-label="Design controls">
        <fieldset disabled={busy}>
          <div className="studio-agent">
            <h2><Bot size={17}/>Architect</h2>
            <div className="studio-routing">
              {player && <Mark slot={player.slot}/>}
              {player ? <select aria-label="Architect" value={player.slot} onChange={e=>{
                const slot=e.currentTarget.value;edit(old=>({...old,slot}));
              }}>{candidates.map(p=><option key={p.slot} value={p.slot}>{p.alias}</option>)}</select>
                : <span>Local design rules</span>}
              {m.native && <button className="more" title="Configure assignments in AI providers"
                onClick={()=>go('AI providers')}>{model ?? 'Assign model'}<ChevronRight size={13}/></button>}
            </div>
            <div className="row spread"><label htmlFor="studio-prompt">Creative brief</label>
              <button className="more" onClick={()=>{ text(examples[example]!);nextExample((example+1)%examples.length); }}>Try an example</button></div>
            <textarea id="studio-prompt" maxLength={512} rows={3} value={book.text} placeholder="Teal spires, a rose garden and a tall tower on the right…"
              onChange={e=>text(e.target.value)} onKeyDown={e=>{ if (e.key==='Enter' && (e.ctrlKey||e.metaKey)) { e.preventDefault();void propose(); }}}/>
            <button className="studio-generate" disabled={!book.text.trim()} onClick={()=>void propose()}>
              {working?<><LoaderCircle size={15}/>Designing…</>:<><Sparkles size={15}/>Generate<ArrowRight size={14}/></>}
            </button>
          </div>
          <div className="studio-manual">
            <h2><SlidersHorizontal size={16}/>Design settings</h2>
            <div role="group" aria-label="Theme" className="studio-palettes">
              {themes.map(theme=><button aria-pressed={current.theme===theme} key={theme} aria-label={humanize(theme)}
                title={tones[theme][4]} onClick={()=>theme!==current.theme && direct({theme})}>
                <Roof theme={theme}/><span>{humanize(theme)}</span>{current.theme===theme && <Check size={14}/>}</button>)}
            </div>
            <div className="studio-options">
              <label>Façade<select value={current.facade ?? 'clock'}
                onChange={e=>direct({facade:facades.find(f=>f===e.currentTarget.value) ?? 'clock'})}>
                <option value="clock">Clock</option><option value="rose">Rose window</option><option value="timber">Timber</option>
              </select></label>
              <label>Skyline<select value={current.skyline ?? 'grand'}
                onChange={e=>direct({skyline:skylines.find(s=>s===e.currentTarget.value) ?? 'grand'})}>
                {skylines.map(s=><option key={s} value={s}>{humanize(s)}</option>)}</select></label>
              <label>Tower<select value={current.tower}
                onChange={e=>direct({tower:e.currentTarget.value==='right'?'right':'left'})}>
                <option value="left">Left</option><option value="right">Right</option></select></label>
              <label>Garden<select value={current.garden}
                onChange={e=>direct({garden:gardens.find(g=>g===e.currentTarget.value) ?? current.garden})}>
                {gardens.map(g=><option key={g} value={g}>{humanize(g)}</option>)}</select></label>
            </div>
            <SeedControl key={current.seed} seed={current.seed} change={seed=>direct({seed})}/>
          </div>
        </fieldset>
        <div className="studio-source" aria-live="polite"><small>Design source</small>
          <div>{edition.source}</div>{edition.detail && <small>{edition.detail}</small>}</div>
      </section>
    </div>
    {surveying && m.data && <TerrainFit key={scope} data={m.data} plan={plain} close={()=>survey(false)}
      select={grade=>{setSite({scope,grade});survey(false);report(undefined);}}/>}
    {materials && <Materials plan={plan} close={()=>showMaterials(false)}/>}
    {notice && <div role={notice.bad?'alert':'status'} className="notice studio-notice">{notice.msg}
      <button className="icon" onClick={()=>report(undefined)} aria-label="Dismiss"><X/></button></div>}
  </>;
}
