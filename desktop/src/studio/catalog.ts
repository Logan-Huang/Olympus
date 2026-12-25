import table from '../../../controller/src/blocks.json' with { type: 'json' };

/** The blocks a design may name. The same table decides what Astra is offered and what the server accepts. */
export type BlockInfo={item:string;family:string;shape:string;props:Record<string,string[]>;light?:number;falls?:boolean};
const blocks=table as unknown as Record<string,BlockInfo>;
export const blockIds:readonly string[]=Object.keys(blocks);

export const plain=(state:string)=>state.replace(/^minecraft:/,'').split('[')[0]!;
export function blockInfo(id:string):BlockInfo|undefined { return Object.hasOwn(blocks,id)?blocks[id]:undefined; }
/** The item a crew has to carry for one placed state, for example `torch` for a wall torch. */
export const itemOf=(state:string)=>{const id=plain(state);return blockInfo(id)?.item??id;};
/** Cubes with holes or see-through sides. They fill their cell without hiding what is behind. */
export const pierced=(id:string)=>/glass$|_grate$|copper_grate|^mangrove_roots$|^(?:honey|slime)_block$/.test(id);
