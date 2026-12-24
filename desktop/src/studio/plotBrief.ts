import { Woods, type MapSurface } from '../data.ts';
import { containsPlot, dimensions, footprint, longestSide, parseSize, sizeText, studioSize, suggestedSize, type StudioPlot } from '../houseSize.ts';
import { description, interpret, readPreferences, rememberView, reroll, revise, type Book, type Edition } from './brief.ts';
import { terrainFit } from './architect.ts';
import { timber } from './survival.ts';
import { describe, designConcept, readConcept } from './concept.ts';

const words=(id:string)=>id.replaceAll('_',' ');
const names=(list:readonly string[])=>[...new Set(list)].sort((a,b)=>b.length-a.length);
const common=['cobblestone','stone_bricks','stone','cobbled_deepslate','deepslate_bricks','deepslate_tiles','sandstone','bricks'];
const pair=/\b(\d+)\s*(?:x|×|by)\s*(\d+)\b/i;

export function plotDesign(text:string,edition:Edition,plot:StudioPlot,choices?:MapSurface['choices']) {
  const prompt=text.toLowerCase().replaceAll(/[_-]/g,' ').replace(/\s+/g,' ');
  const match=pair.exec(prompt);
  const size=match?parseSize({width:match[1]!,depth:match[2]!}):plot.span&&dimensions(plot.span);
  if(!size) throw Error('Choose a width and depth between 7 and '+longestSide+' blocks.');
  const anchor=plot.anchor;
  if(anchor && plot.center && !containsPlot(anchor.area,footprint({x:+plot.center.x,z:+plot.center.z},size)))
    throw Error('That footprint extends beyond '+anchor.name+'. Choose a smaller size or another area.');
  const timberTypes=names(Woods.options);
  const woods=new Set([...prompt.matchAll(new RegExp('\\b('+timberTypes.map(words).join('|')+')\\b','g'))]
    .map(m=>m[0].replaceAll(' ','_')));
  if(woods.size>1) throw Error('Choose one wood for the structural frame.');
  const wood=[...woods][0]??edition.wood??timber(edition.brief);
  const finish={panel:'mixed',tile:'mixed',...edition.brief.finish};
  const materials=names([...common,...choices?.panels??[],...choices?.tiles??[]]);
  let specified=false;
  for (const key of ['panel','tile'] as const) {
    const part=key==='panel'?'(?:walls?|panels?|accents?)':'(?:roofs?|roofing|roof tiles?)';
    const allowed=key==='panel'?choices?.panels:choices?.tiles;
    const id=materials.find(value=>{
      const label=words(value).replace(/(bricks|tiles)$/,'$1?');
      return new RegExp('\\b(?:'+label+' '+part+'|'+part+' (?:in |of |made (?:of|from) |with )?'+label+')\\b').test(prompt);
    });
    if(!id) continue;
    if(allowed&&!allowed.includes(id)) throw Error(words(id)+' is unavailable for that part in this world. Choose another material.');
    finish[key]=id;
    specified=true;
  }
  const prefs=readPreferences(prompt);
  const recognized=!!match||!!requestedFeatures(prompt)||woods.size>0||specified||Object.values(prefs).some(Boolean)||/\b(build|house|home|hall|cabin|cottage|manor|lodge)\b/.test(prompt)
    ||Object.values(readConcept(prompt)).some(cue=>Array.isArray(cue)?cue.length:cue);
  if(!recognized) throw Error('Describe the house size, wood, walls, roof or style. Try “spruce house with stone brick walls”.');
  const brief={...interpret(prompt,edition.brief),finish};
  const span=studioSize(size);
  const detail=[sizeText(size),words(wood),brief.theme,brief.tower+' work area',
    ...(finish.panel==='mixed'?[]:[words(finish.panel)+' walls']),...(finish.tile==='mixed'?[]:[words(finish.tile)+' roof'])].join(' · ');
  const unsupported=typeof span==='object' && (prefs.garden||prefs.skyline||prefs.facade==='rose'||/\b(?:turrets?|spires?|towers?)\b/.test(prompt));
  return {span,edition:{brief,wood,source:'Local house design',detail},message:detail+
    (unsupported?'. Estate towers, rose windows and ornamental paths are available in Manor estate export.':'')};
}

export function requestedFeatures(prompt:string) {
  const text=prompt.toLowerCase().replace(/[_-]/g,' ').replace(/\b(?:without|no|not|omit|skip|exclude)\s+(?:an? |the |any )?(?:(?:nether|enchant(?:ing|ment)?|extra|large|massive|tons of) )?\w+/g,'');
  const portal=/\bnether\s*portals?\b/.test(text);
  const enchanting=/\b(?:enchant(?:ing|ment)?\s*(?:tables?|rooms?|stations?|areas?)|tables? (?:for|of) enchanting)\b/.test(text);
  const storage=/\b(?:storage|storeroom|warehouse|chests|barrels)\b/.test(text)
    ? /\b(?:tons|lots|massive|huge|loads|plenty|large|giant|warehouse)\b/.test(text)?24:12 : 0;
  return portal||enchanting||storage?{portal,enchanting,storage}:undefined;
}

/** The same furnished draft powers Projects and Studio's local Generate action. */
export function localPlotDesign(prompt:string, current:Edition, plot:StudioPlot, choices?:MapSurface['choices'], surface?:MapSurface) {
  const {span,edition}=plotDesign(prompt,current,plot,choices);
  const size=dimensions(span);
  const fixed=readPreferences(prompt).seed;
  const seed=fixed??reroll(current.brief.seed);
  const concept=designConcept(prompt,size.width,size.depth,seed,fixed?undefined:current.concept);
  const terrain=terrainFit(surface,plot.center,size);
  const amenities=requestedFeatures(prompt);
  return {span,size,rows:terrain?.rows,edition:{...edition,brief:{...edition.brief,seed,
    ...(amenities&&{amenities}),...(terrain?.fit&&{fit:terrain.fit})},concept,
    source:'Local designer',detail:describe(concept)+' · seed '+seed}};
}

/** Projects edits the Studio book only. The server's selected preview is independent. */
export function planHouse(text:string, book:Book, plot:StudioPlot, choices?:MapSurface['choices'], surface?:MapSurface) {
  const prompt=description.safeParse(text);
  if(!prompt.success) throw Error('Write a plain brief of up to 512 characters.');
  const target={...plot,span:plot.span??plot.anchor?.size??suggestedSize};
  const {span,edition}=localPlotDesign(prompt.data,book.editions[book.index]!,target,choices,surface);
  const next=revise(rememberView(book,plot.span),edition);
  return {book:{...next,text:prompt.data},plot:{...plot,span}};
}
