import { ArrowLeftRight } from 'lucide-react';
import { longestSide, parseSize, type SizeFields } from './houseSize';
import './houseSize.css';

export function HouseSizeEditor({value,change,most=longestSide,disabled=false}:{value:SizeFields;change:(fields:SizeFields)=>void;most?:number;disabled?:boolean}) {
  return <div className="house-dimensions">
    <div className="house-size">
      {(['width','depth'] as const).map(axis=><label key={axis}>{axis==='width'?'Width · X':'Depth · Z'}
        <input type="number" name={axis} value={value[axis]} min={7} max={most} required step={1} disabled={disabled}
          onChange={e=>change({...value,[axis]:e.currentTarget.value})}/></label>)}
      <button type="button" aria-label="Swap width and depth" title="Swap width and depth" disabled={disabled}
        onClick={()=>change({width:value.depth,depth:value.width})}><ArrowLeftRight size={16}/></button>
    </div>
    {!parseSize(value,most)&&<small role="alert">Use whole numbers from 7 to {most} on both sides.</small>}
  </div>;
}
