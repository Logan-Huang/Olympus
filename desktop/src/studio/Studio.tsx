import { useEffect, useMemo, useState, type Dispatch, type SetStateAction } from 'react';
import { ArrowRight, Bot, Check, ChevronRight, Dices, Download, Hammer, Layers, LoaderCircle, OctagonX, Play,
  Redo2, Search, SlidersHorizontal, Sparkles, Undo2 } from 'lucide-react';
import { humanize, worldScope } from '../data';
import type { Monitor, Page } from '../monitor';
import { studioDraft } from '../runtime';
import { UsageLink } from '../ChatGPT';
import { Modal } from '../ui';
import { themes, type StudioBrief, type StudioPlan } from './types';
import { description, facades, gardens, materialsOf, maxSeed, moveDesign, reroll, revise, Seed, skylines,
  type Book, type Edition } from './brief';
import { generate } from './generate';
import { chalet, chaletSize, hillside, sampleSlope } from './mountain';
import { TerrainFit } from './TerrainFit';
import { raised, type Grade } from './grade';
import { StudioScene } from './StudioScene';
import { SurvivalPanel } from './SurvivalPanel';
import { areaKey, readAreas } from '../areas';
import { drawingRequest, readDrawing, type Supplies } from './drawing';
import { customHouse } from './custom';
import { areaCenter, areaSize, containsPlot, dimensions, footprint, HouseSize, selectPlot, suggestedSize, sizeText, studioSize, type StudioPlot, type StudioSize } from '../houseSize';
import { blueprintName, exportSchematic, schematicBytes } from './schematic';
import { archetypeNames, archetypes, floorNames, floorPatterns, massingNames, massings, paletteNames, palettes,
  profiles, roofForms, roofNames, type Concept } from './concept';
import { conceptHouse, DesignCheckError, interiorChoice } from './designer';
import { studioDesigners, surroundings, terrainFit } from './architect';
import { designTitle } from '../studioHandoff';
import { timber } from './survival';
import './studio.css';

type Theme = StudioBrief['theme'];
type Waiting = { nonce:string; world:string; base:Edition; size:{width:number;depth:number}; supplies:Supplies|undefined; alias:string };
type Props = { monitor:Monitor; book:Book; edit:Dispatch<SetStateAction<Book>>; go:(page:Page)=>void; halt? :()=>void;
  areas:()=>void; plot:StudioPlot; editPlot:(plot:StudioPlot)=>void;
  /** Hands a design saved to the server's blueprint library to Projects for its survival preview. */
  build?:(file:string)=>void; houseRequest:{current:boolean} };
const examples = [
  'An enchanted hall with plum roofs, a rose window, twin turrets and lavender paths.',
  'A warm terracotta country keep with a timber gable, a meadow and a tower on the left.',
  'A mountain chalet with warm terracotta and a meadow.',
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

export default function Studio({monitor:m,book,edit,go,halt,areas,plot,editPlot,build,houseRequest}:Props) {
  const edition=book.editions[book.index]!;
  const current=edition.brief;
  const {span,anchor}=plot;
  const catalog=m.data&&!m.file?areaKey(m.data):null;
  const saved=useMemo(()=>{
    try { return readAreas(catalog?localStorage.getItem(catalog):null); }
    catch { return []; }
  },[catalog]);
  const plots=saved.flatMap(area=>{
    const size=area.plot??HouseSize.safeParse(areaSize(area)).data;
    if(!size) return [];
    return [{...area.plot?area.focus:areaCenter(area),area:{a:area.a,b:area.b},name:area.name,size}];
  });
  const scale=(span:StudioSize|undefined)=>editPlot({...plot,span});
  const mountain=!span&&!!edition.mountain;
  const [exampleSlope]=useState(sampleSlope);
  const [ground,showGround]=useState(true);
  // Plot concepts go to the general schematic builder through Projects. The survival frame is the tested shelter path.
  const concept=span&&!edition.frame?edition.concept:undefined;
  const awaiting=!!span&&!edition.drawing&&!edition.concept;
  const {plan:plain,refused}=useMemo(():{plan:StudioPlan;refused?:string}=>{
    if (span && edition.drawing) {
      const size=dimensions(span);
      const exact=edition.drawing;
      return {plan:exact,...((size.width!==exact.width||size.depth!==exact.depth)&&
        {refused:'The plot changed. Generate a new Astra drawing for these dimensions.'})};
    }
    if (span && awaiting) return {plan:{name:'New house',...dimensions(span),height:0,blocks:[]}};
    if (mountain) return {plan:chalet(current,exampleSlope)};
    let refused:string|undefined;
    if (span&&concept) {
      const {width,depth}=dimensions(span);
      // A concept that fails its bed, door or path checks never reaches the preview or an export.
      try { return {plan:conceptHouse(concept,current,width,depth,edition.wood??timber(current))}; }
      catch (e) { refused=e instanceof DesignCheckError?e.message:'This concept could not be composed for the plot.'; }
    }
    const frame=typeof span==='object'?customHouse(current,span.width,span.depth,edition.wood):generate(current,span,edition.wood);
    return refused?{plan:frame,refused}:{plan:frame};
  },[current,mountain,exampleSlope,span,edition.wood,edition.drawing,concept,awaiting]);
  const [surveying,survey]=useState(false);
  const [site,setSite]=useState<{scope:string; grade:Grade}>();
  const scope=JSON.stringify([worldScope(m.data),mountain]);
  const grade=!span&&site?.scope===scope ? site.grade : undefined;
  const plan=useMemo(()=>grade?(mountain?chalet(current,grade):raised(plain,grade)):plain,[plain,grade,current,mountain]);
  const [openRoom, cut]=useState(false);
  const scene=useMemo(()=>{
    if (span && openRoom) {
      // A furnished concept can also have furniture on the upper storeys.
      const height=concept||typeof span==='object'?4:5;
      return {...plan,height,blocks:plan.blocks.filter(b=>b.y<height&&b.role!=='roof')};
    }
    return mountain&&ground?hillside(plan,grade??exampleSlope):plan;
  },[mountain,ground,plan,grade,exampleSlope,openRoom,span,concept]);
  const [materials,showMaterials]=useState(false);
  const [working,setWorking]=useState(false);
  const [saving,setSaving]=useState(false);
  const [sending,setSending]=useState(false);
  const [notice,report]=useState<{msg:string;bad?:boolean}>();
  const [example,nextExample]=useState(0);
  // A standalone draft uses the selected account, without opening a world or starting a build.
  const designers=studioDesigners(m,book.slot);
  const {designer,reason:astraReason,granted,standalone}=designers;
  const useAstra=granted;
  const [waiting,wait]=useState<Waiting>();
  const world=worldScope(m.data);
  const note=waiting&&m.inbox.notes.find(n=>n.nonce===waiting.nonce);
  const move=(index:number)=>{
    const next=moveDesign(book,span,index);
    report(undefined);
    if (next.span!==span) scale(next.span);
    edit(next.book);
  };
  // A slow local reply may finish after the user navigates away and edits another design.
  const apply=(next:Edition)=>{report(undefined);edit(old=>old===book?revise(old,next):old);};
  const direct=(patch:Partial<StudioBrief>)=>apply({...edition,brief:{...current,...patch},mountain,source:'Direct settings'});
  const text=(value:string)=>{report(undefined);edit(old=>({...old,text:value}));};
  const busy=saving || working || sending;
  const chooseScale=(size:StudioSize|undefined)=>{
    scale(size);
    if(edition.mountain) apply({...edition,mountain:false});
  };
  const projects=()=>{ go('Projects'); document.querySelector('main')?.scrollTo(0,0); };
  const setConcept=(patch:Partial<Concept>)=>{
    if (!concept) return;
    const next={...concept,...patch};
    const always=profiles[next.archetype].always.filter(f=>!next.features.includes(f));
    apply({...edition,concept:{...next,features:[...always,...next.features].slice(0,5)},source:'Direct settings'});
  };
  function acceptDraft(receipt:string, base:Edition, size:Waiting['size'], supplies:Supplies|undefined, alias?:string) {
    const drawing=readDrawing(receipt,size,supplies);
    if (!drawing) return false;
    const fit=base.brief.fit;
    if (fit && drawing.blocks.some(b=>b.x<fit.left || b.x>=fit.left+fit.across
      || b.z<fit.front || b.z>=fit.front+fit.back)) return false;
    scale(studioSize(size));
    apply({...base,drawing,source:(alias?alias+' · ':'')+'GPT-6.3 Astra',
      detail:drawing.blocks.length+' blocks drawn for this plot'});
    report({msg:'Astra drawing ready for survival review.'});
    return true;
  }
  useEffect(()=>{
    if (!waiting) return;
    const reply=note?.reply;
    if (world!==waiting.world || note?.unconfirmed)
      report({msg:'The session changed before GPT-6.3 Astra replied.',bad:true});
    else if (!reply || reply.status==='pending') return;
    else if (reply.status!=='succeeded') report({msg:reply.text,bad:true});
    else if (reply.source!=='chatgpt'||!acceptDraft(reply.text,waiting.base,waiting.size,waiting.supplies,waiting.alias))
      report({msg:'Astra did not return a buildable drawing for this plot.',bad:true});
    wait(undefined);setWorking(false);
  },[note,waiting,world]);
  async function drawHouse(prompt:string) {
    setWorking(true);report(undefined);
    try {
      const draft=drawingRequest(prompt,plot,m.data?.surface,m.agents);
      const base:Edition={brief:{...current,fit:draft.fit},source:'GPT-6.3 Astra'};
      if (standalone) {
        m.selectProfile(standalone);
        const receipt=await studioDraft(standalone,draft.message);
        if (!acceptDraft(receipt,base,draft.size,draft.supplies)) throw Error('Astra did not return a buildable drawing for this plot.');
      } else {
        if (!designer) throw Error('Choose an Astra designer first.');
        const nonce=await m.inbox.post(designer.slot,designer.alias,'design',draft.message);
        wait({nonce,world,base,size:draft.size,supplies:draft.supplies,alias:designer.alias});
        report({msg:'Designing with GPT-6.3 Astra…'});
        return;
      }
    } catch (e) {
      report({msg:e instanceof Error?e.message:typeof e==='string'?e:'Could not reach GPT-6.3 Astra.',bad:true});
    }
    setWorking(false);
  }
  useEffect(()=>{
    if (!houseRequest.current) return;
    houseRequest.current=false;
    if (span) void propose();
  },[houseRequest]);
  async function propose() {
    if (busy) return;
    if (astraReason) return report({msg:astraReason,bad:true});
    const message=description.safeParse(book.text);
    if (!message.success) return report({msg:'Write a plain brief of up to 512 characters.',bad:true});
    const prompt=message.data;
    return drawHouse(prompt);
  }
  async function save() {
    if (busy || refused || awaiting) return;
    setSaving(true);report(undefined);
    try {
      const file=await exportSchematic(plan);
      report({msg:(m.native?'Saved to ':'Download requested for ')+file});
    } catch (reason) {
      report({msg:typeof reason==='string'?reason:'Could not export this schematic. Check the download folder and try again.',bad:true});
    } finally { setSaving(false); }
  }
  // The server previews the file with its general schematic reader before any crew is assigned.
  const buildable=!!span && !!edition.drawing && !refused && !!build && m.canImport && m.canSend && m.previewResult?.kind!=='pending';
  const buildNote=refused||!span||!edition.drawing?'Generate an Astra drawing for this plot first.'
    : !m.native?'Open the desktop app to send designs to a crew.'
    : !m.canSend?'Start the server from this dashboard to build designs.'
    : 'Check survival feasibility, then choose a crew in Projects.';
  async function send() {
    if (busy || !buildable || !build) return;
    setSending(true);report(undefined);
    try {
      const center=span && plot.center;
      const size={width:plan.width,depth:plan.depth};
      const near=center && [center.x,center.z].every(v=>/^-?\d+$/.test(v))
        ?surroundings(m.data?.surface,+center.x,+center.z,size).near:undefined;
      if (center && (!near || anchor && !containsPlot(anchor.area,footprint({x:near[0],z:near[2]},size))))
        throw Error('Select a dry center with enough room for this entire design or remove the map area.');
      if (center && (concept||edition.drawing)) {
        const now=terrainFit(m.data?.surface,center,size)?.fit;
        const fit=current.fit;
        if (now && (!fit || fit.width!==size.width || fit.depth!==size.depth || fit.left<now.left || fit.front<now.front
          || fit.left+fit.across>now.left+now.across || fit.front+fit.back>now.front+now.back))
          throw Error('The current plot would cut into steep ground or water. Generate the house again to fit this site.');
      }
      const file=await m.copyBlueprint(new File([await schematicBytes(plan)],blueprintName(plan.name)));
      const world=worldScope(m.data);
      m.reviewStudio({file,plan,world,session:m.host?.startedAt,
        area:near?{world,name:designTitle(file),size,near,district:anchor?.name}:undefined});
      build(file);
    } catch (reason) {
      report({msg:reason instanceof Error&&reason.message?reason.message:'Could not send this design to the blueprint library.',bad:true});
    } finally { setSending(false); }
  }
  return <>
    <header className="studio-head">
      <div><h1>Design studio</h1>
        <div className="context">Survival architecture <span>·</span>
          <button className="more" onClick={projects}>Survival builds in Projects<ChevronRight size={14}/></button>
        </div>
      </div>
      <div className="actions wrap">
        {halt && <button className={m.data?.stopped?'':'danger-btn'} onClick={halt}>
          {m.data?.stopped?<><Play size={14}/>Resume agents</>:<><OctagonX size={14}/>Stop all agents</>}</button>}
        <select aria-label="Schematic style" value={span?'plot':mountain?'chalet':'manor'} disabled={busy}
          onChange={e=>{
            if(e.target.value==='plot') {chooseScale(anchor?.size??suggestedSize);return;}
            scale(undefined);
            apply({...edition,mountain:e.target.value==='chalet'});
          }}>
          <option value="plot">Survival house</option>
          <optgroup label="Manual export examples"><option value="manor">Manor estate</option><option value="chalet">Mountain chalet</option></optgroup>
        </select>
        {grade?<button onClick={()=>setSite(undefined)} disabled={busy}>{mountain?'Use example slope':'Remove foundation'}</button>:
          !span&&!!m.data?.terrain.length&&<button onClick={()=>survey(true)} disabled={busy}>Fit terrain</button>}
        {span&&<button aria-pressed={openRoom} onClick={()=>cut(!openRoom)}>{openRoom?'Show roof':'Hide roof'}</button>}
        <button onClick={()=>showMaterials(true)}><Layers size={15}/>Materials</button>
        <button onClick={()=>void save()} disabled={awaiting||busy||!!refused}><Download size={16}/>{saving?'Exporting…':'Export .schem'}</button>
        {build&&<button onClick={()=>void send()} disabled={busy||!buildable} className="primary" title={buildNote}>
          <Hammer size={16}/>{sending?'Sending…':'Review survival build'}</button>}
      </div>
    </header>
    <div className="studio-grid">
      <section className="studio-stage panel" aria-label="Current design">
        <div className="studio-canvas">{awaiting?<div className="empty">{working?'Astra is drawing the house…':'Choose a plot and describe the house for Astra.'}</div>
          :<StudioScene plan={scene} {...(span&&{front:0})} custom={typeof span==='object'||!!concept||!!edition.drawing} cutaway={!!span&&openRoom}/>}</div>
        <div className="studio-caption row spread">
          <div><h2>{plan.name}</h2><small title="Width × depth × height">{plan.width} × {plan.depth} × {plan.height}
            <i>·</i>{plan.blocks.length.toLocaleString()} blocks</small>
            {mountain&&!grade&&<small>Example hillside · {exampleSlope.high-exampleSlope.low} blocks of rise</small>}
            {grade&&<small>Study origin {grade.x}, {grade.low+1}, {grade.z-(plan.depth-plain.depth)}
              <i>·</i>{grade.observed}/{grade.surface.length} columns observed</small>}
            {refused&&<small className="studio-feedback" role="alert">{refused}</small>}</div>
          <div className="actions">
            {mountain&&<button aria-pressed={ground} onClick={()=>showGround(!ground)}>{ground?'Hide terrain':'Show terrain'}</button>}
            <button className="icon" aria-label="Undo design" title="Undo" disabled={busy || !book.index} onClick={()=>move(book.index-1)}><Undo2/></button>
            <button className="icon" aria-label="Redo design" title="Redo" disabled={busy || book.index+1===book.editions.length} onClick={()=>move(book.index+1)}><Redo2/></button>
          </div>
        </div>
      </section>
      <section className="panel studio-tools" aria-label="Design controls">
        <fieldset disabled={busy}>
          <div className="studio-agent">
            <h2><Bot size={17}/>Architect</h2>
            {span?<div className="studio-plot">
              <div className="row spread"><label htmlFor="studio-plot">Build area</label>
                {m.data&&<button className="more" onClick={areas}>Select on map<ChevronRight size={13}/></button>}
              </div>
              <select id="studio-plot" value={anchor?String(plots.findIndex(a=>a.name===anchor.name&&a.area.a.x===anchor.area.a.x&&a.area.a.z===anchor.area.a.z)):'free'}
                onChange={e=>{
                  const area=plots[Number(e.target.value)];
                  report(undefined);
                  editPlot(area?selectPlot(area):{span});
                }}>
                <option value="free">Custom dimensions</option>
                {anchor&&<option value="-1" hidden>{anchor.name}</option>}
                {plots.map((a,i)=><option key={i} value={i}>{a.name} · {sizeText(a.size)}</option>)}
              </select>
              <small>{sizeText(dimensions(span))} blocks{plot.center?' · Center '+plot.center.x+', '+plot.center.z:''}</small>
            </div>:<p>This is a manual example. Generate creates a new Astra drawing in the survival editor.</p>}
            <div className="row spread"><label htmlFor="studio-prompt">Creative brief</label>
              <button className="more" onClick={()=>{ const ideas=span?['A library with an enchanting table and a reading nook.',
                'A base with a Nether portal and tons of storage.',
                'A giant castle with stone brick walls, four round towers and a gatehouse.',
                'A U-shaped manor with a hip roof, tall windows, dormers and a parterre garden.',
                'A spruce chalet with a wraparound balcony, a cross gable and lanterns.',
                'A wizard tower with a spire, arched windows and ivy.',
                'A long Viking longhouse with a steep gable and banners.',
                'A courtyard house with an arcade and a fountain.',
                'A spruce house with stone brick walls and a cobblestone roof, workshop on the left.']:examples;
                text(ideas[example%ideas.length]!);nextExample(example+1); }}>Try an example</button></div>
            <textarea id="studio-prompt" maxLength={512} rows={3} value={book.text} placeholder={span?'A spruce house with stone brick walls and a workshop on the left…':mountain?'Warm terracotta roof, meadow flowers, seed 827…':'Teal spires, a rose garden and a tall tower on the right…'}
              onChange={e=>text(e.target.value)} onKeyDown={e=>{ if (e.key==='Enter' && (e.ctrlKey||e.metaKey)) { e.preventDefault();void propose(); }}}/>
            <button className="studio-generate" disabled={busy||!book.text.trim()||!!astraReason} aria-busy={working} onClick={()=>void propose()}>
              {working?<><LoaderCircle size={15}/>{waiting?'Designing with GPT-6.3 Astra…':'Designing…'}</>:<><Sparkles size={15}/>Generate house<ArrowRight size={14}/></>}
            </button>
            {span&&<small>GPT-6.3 Astra draws every block for the selected plot.</small>}
            {useAstra&&<small>Using your ChatGPT plan{standalone?' · '+m.profile?.email:''}. Generate sends your brief to Astra and may use credits. <UsageLink/></small>}
            {span&&plot.center&&useAstra&&<small>Astra gets relative terrain, local resources and nearby building stock. Remove the map area to omit it.</small>}
            {span&&concept&&current.fit&&current.fit.width===plan.width&&current.fit.depth===plan.depth&&<small>Fitted to {current.fit.across} × {current.fit.back} blocks to keep steep ground and water intact.</small>}
            {span&&concept&&!refused&&current.amenities&&<small>{[current.amenities.portal&&'Obsidian portal frame · light it after construction',
              current.amenities.enchanting&&'Enchanting table with bookshelves',current.amenities.storage>0&&current.amenities.storage+' storage barrels'].filter(Boolean).join(' · ')}</small>}
            {!working&&astraReason&&<small>{astraReason}</small>}
            {working&&<progress aria-label="Generating design"/>}
            {notice&&<small className="studio-feedback" role={notice.bad?'alert':'status'}>{notice.msg}</small>}
          </div>
          <SurvivalPanel key={worldScope(m.data)} m={m} designers={designers} book={book} span={span} select={chooseScale} apply={apply} anchor={anchor}
            center={plot.center} setCenter={center=>editPlot(center?{...plot,center}:{span})}
            preview={send} canPreview={buildable&&!busy} sending={sending} choose={slot=>edit(old=>({...old,slot}))}
            origin={site?.scope===scope?{x:site.grade.x+(site.grade.width>>1),z:site.grade.z+(site.grade.depth>>1)}:undefined}/>
          {!awaiting&&!(span&&edition.drawing)&&<div className="studio-manual">
            <h2><SlidersHorizontal size={16}/>Design settings</h2>
            <div role="group" aria-label="Theme" className="studio-palettes">
              {themes.map(theme=><button aria-pressed={current.theme===theme} key={theme} aria-label={humanize(theme)}
                title={tones[theme][4]} onClick={()=>theme!==current.theme && direct({theme})}>
                <Roof theme={theme}/><span>{humanize(theme)}</span>{current.theme===theme && <Check size={14}/>}</button>)}
            </div>
            <div className="studio-options">
              {!mountain&&!span&&<><label>Façade<select value={current.facade ?? 'clock'}
                onChange={e=>direct({facade:facades.find(f=>f===e.currentTarget.value) ?? 'clock'})}>
                <option value="clock">Clock</option><option value="rose">Rose window</option><option value="timber">Timber</option>
              </select></label>
              <label>Skyline<select value={current.skyline ?? 'grand'}
                onChange={e=>direct({skyline:skylines.find(s=>s===e.currentTarget.value) ?? 'grand'})}>
                {skylines.map(s=><option key={s} value={s}>{humanize(s)}</option>)}</select></label>
              </>}{!mountain&&<><label>{typeof span==='object'?'Work area':span?'Wing':'Tower'}<select value={current.tower}
                onChange={e=>direct({tower:e.currentTarget.value==='right'?'right':'left'})}>
                <option value="left">Left</option><option value="right">Right</option></select></label></>}
              {typeof span==='object'?<label>Gable<select value={current.facade==='timber'?'timber':'clock'}
                onChange={e=>direct({facade:e.currentTarget.value==='timber'?'timber':'clock'})}>
                <option value="clock">Glazed</option><option value="timber">Timber</option>
              </select></label>:<label>Garden<select value={current.garden}
                onChange={e=>direct({garden:gardens.find(g=>g===e.currentTarget.value) ?? current.garden})}>
                {gardens.map(g=><option key={g} value={g}>{humanize(g)}</option>)}</select></label>}
            </div>
            {span&&concept&&<>
              <div className="studio-options">
                <label>Archetype<select value={concept.archetype} onChange={e=>setConcept({archetype:archetypes.find(a=>a===e.currentTarget.value)??concept.archetype})}>
                  {archetypes.map(a=><option key={a} value={a}>{archetypeNames[a]}</option>)}</select></label>
                <label>Massing<select value={concept.massing} onChange={e=>setConcept({massing:massings.find(a=>a===e.currentTarget.value)??concept.massing})}>
                  {massings.map(a=><option key={a} value={a}>{massingNames[a]}</option>)}</select></label>
                <label>Roof<select value={concept.roof} onChange={e=>setConcept({roof:roofForms.find(a=>a===e.currentTarget.value)??concept.roof})}>
                  {roofForms.map(a=><option key={a} value={a}>{roofNames[a]}</option>)}</select></label>
                <label>Storeys<select value={concept.storeys} onChange={e=>setConcept({storeys:Number(e.currentTarget.value)})}>
                  {[1,2,3,4].map(n=><option key={n} value={n}>{n}</option>)}</select></label>
                {/* The interior palette, floor pattern and rooms are chosen together. */}
                <label>Interior<select value={interiorChoice(concept,current.theme).palette} onChange={e=>setConcept({...interiorChoice(concept,current.theme),
                  palette:palettes.find(a=>a===e.currentTarget.value)??interiorChoice(concept,current.theme).palette})}>
                  {palettes.map(a=><option key={a} value={a}>{paletteNames[a]}</option>)}</select></label>
                <label>Floors<select value={interiorChoice(concept,current.theme).floor} onChange={e=>setConcept({...interiorChoice(concept,current.theme),
                  floor:floorPatterns.find(a=>a===e.currentTarget.value)??interiorChoice(concept,current.theme).floor})}>
                  {floorPatterns.map(a=><option key={a} value={a}>{floorNames[a]}</option>)}</select></label>
              </div>
              <small>Review the full furnished design in Projects, even with the roof hidden. Choose Start construction there to send the crew.</small>
            </>}
            {span&&edition.concept&&<button aria-pressed={!!edition.frame} onClick={()=>apply({...edition,frame:!edition.frame})}>
              {edition.frame?'Show furnished design':refused?'Select survival frame':'Show survival frame'}</button>}
            {(!span||concept)&&<SeedControl key={current.seed} seed={current.seed} change={seed=>direct({seed})}/>}
          </div>}
        </fieldset>
        <div className="studio-source" aria-live="polite"><small>Design source</small>
          <div>{awaiting?'Waiting for an Astra drawing':edition.source}</div>{!awaiting&&edition.detail && <small>{edition.detail}</small>}</div>
      </section>
    </div>
    {surveying && m.data && <TerrainFit key={scope} data={m.data} mountain={mountain} plan={mountain?chaletSize:plain} close={()=>survey(false)}
      select={grade=>{setSite({scope,grade});survey(false);report(undefined);}}/>}
    {materials && <Materials plan={plan} close={()=>showMaterials(false)}/>}
  </>;
}
