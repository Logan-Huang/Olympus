import {z} from 'zod';
import {worldScope, type Project, type Snapshot} from './data.ts';
import type { Bounds } from './areas.ts';
import type { Point } from './mapMath.ts';
import {depthOf,spans,tierName,type Span} from './studio/survival.ts';

export const longestSide=128;
/** The houses the app and the server compose themselves. Larger ones are drawn by Astra. */
export const composedSide=64;
const side=z.int().min(7).max(longestSide);
export const HouseSize=z.strictObject({width:side,depth:side});
export type HouseSize=z.infer<typeof HouseSize>;
export type StudioSize=Span|HouseSize;
export type HouseAnchor=Point&{area:Bounds;name:string;size:HouseSize};
export type StudioPlot={span?:StudioSize|undefined;center?:{x:string;z:string}|undefined;anchor?:HouseAnchor};
export function selectPlot(anchor:HouseAnchor):StudioPlot {
  return {span:studioSize(anchor.size),center:{x:String(anchor.x),z:String(anchor.z)},anchor};
}
export type PreviewArea={world:string;name:string;size:HouseSize;near:[number,number,number];district?:string|undefined;siteFloor?:number|undefined;stamp?:string|undefined};
export type SizeFields={width:string;depth:string};
export const suggestedSize:HouseSize={width:19,depth:34};
export function dimensions(scale:StudioSize):HouseSize {
  return typeof scale==='number'?{width:scale,depth:depthOf(scale)}:scale;
}
export function studioSize(size:HouseSize):StudioSize {
  return spans.find(s=>s===size.width&&depthOf(s)===size.depth)??size;
}
export function sizeName(size:StudioSize) {
  return typeof size==='number'?tierName(size):'Custom house';
}
export function fieldsFor(size:StudioSize):SizeFields {
  const {width,depth}=dimensions(size);
  return {width:String(width),depth:String(depth)};
}
export function parseSize(fields:SizeFields,most=longestSide) {
  if(![fields.width,fields.depth].every(v=>/^\d{1,3}$/.test(v))) return;
  const size=HouseSize.safeParse({width:Number(fields.width),depth:Number(fields.depth)}).data;
  return size&&composed(size,most)?size:undefined;
}
export const composed=(size:HouseSize,most=composedSide)=>Math.max(size.width,size.depth)<=most;
export const sizeText=(size:HouseSize)=>size.width+' × '+size.depth;
export const areaSize=({a,b}:Bounds)=>({width:b.x-a.x+1,depth:b.z-a.z+1});
export const areaCenter=({a,b}:Bounds):Point=>({x:Math.floor((a.x+b.x)/2),z:Math.floor((a.z+b.z)/2)});
// For even spans the server uses the lower of the two center coordinates.
export function footprint(p:Point,size:HouseSize):Bounds {
  const x=p.x-Math.floor((size.width-1)/2),z=p.z-Math.floor((size.depth-1)/2);
  return {a:{x,z},b:{x:x+size.width-1,z:z+size.depth-1}};
}
export function containsPlot(area:Bounds,plot:Bounds) {
  return area.a.x<=plot.a.x&&area.a.z<=plot.a.z&&area.b.x>=plot.b.x&&area.b.z>=plot.b.z;
}
export function plotText({a,b}:Bounds) {
  return 'X '+a.x+' to '+b.x+' · Z '+a.z+' to '+b.z;
}
export function modelSize(project:Project) {
  if (project.schematic) return {width:project.schematic.width,depth:project.schematic.length};
  let width=0,depth=0;
  for(const block of project.blocks) {
    width=Math.max(width,block.x+1);
    depth=Math.max(depth,block.z+1);
  }
  return {width,depth};
}
export function matchingArea(area:PreviewArea|undefined,data:Snapshot|null) {
  const p=data?.project;
  if(!area||!p||p.status!=='preview ready'||worldScope(data)!==area.world||p.name!==area.name) return;
  const shape=modelSize(p), expected=area.size;
  const custom=typeof studioSize(expected)!=='number';
  if(custom!==!!p.custom) return;
  if(shape.width===expected.width&&shape.depth===expected.depth) return area;
  // Only standard surveys may rotate a house.
  if(!custom&&p.terrainRotation&&shape.width===expected.depth&&shape.depth===expected.width) return area;
}
export function previewBounds(area:PreviewArea) {
  return footprint({x:area.near[0],z:area.near[2]},area.size);
}
