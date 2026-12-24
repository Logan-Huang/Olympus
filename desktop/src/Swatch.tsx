import { tileImage } from './localTiles';
import { pigment } from './studio/textures';

/** A block's own picture from the installed game. Without the game its base colour stands in. */
export function Swatch({item,size=18}:{item:string;size?:number}) {
  const id=item.replace(/^minecraft:/,'');
  const image=tileImage(id,'inventory')??tileImage(id);
  return image?<img className="block-swatch" src={image} alt="" width={size} height={size}/>
    :<i className="block-swatch" aria-hidden="true" style={{width:size,height:size,background:'#'+pigment(id).toString(16).padStart(6,'0')}}/>;
}
