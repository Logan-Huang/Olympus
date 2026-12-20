import { localTile } from './localTiles.ts';
import { grain, type Model, type Vec } from './modelGeometry.ts';

export type View = { yaw: number; pitch: number; zoom: number };
type Axis = 0 | 1 | 2;
type Corner = { p: Vec; u: number; v: number; light: Vec };
type Face = { corners: Corner[]; normal: Axis; sign: number; texture: Uint8Array };
type Vertex = { x: number; y: number; q: number; u: number; v: number; light: Vec };
const axes: Axis[] = [0,1,2];
const clamp = (value:number, min=0, max=1) => Math.min(max, Math.max(min,value));

/** Bake a small occupancy volume and light samples once, independent of the camera. */
export function prepare(model: Model) {
  const { boxes, width, depth, height, front } = model;
  // Bound direct lighting even on unusually torch-heavy imports.
  const lights = model.lights.slice(0,16);
  const sx = Math.ceil(width*2)+4, sy = Math.ceil(height*2)+4, sz = Math.ceil(depth*2)+4;
  const solid = new Uint8Array(sx*sy*sz);
  const hit = (x:number,y:number,z:number) => {
    const i = Math.floor(2*x+sx/2), j = Math.floor(2*y+2), k = Math.floor(2*z+sz/2);
    return i>=0 && i<sx && j>=0 && j<sy && k>=0 && k<sz && solid[(k*sy+j)*sx+i]===1;
  };
  for (const {low:l,high:h,finish} of boxes) {
    if (finish!=='plank' && finish!=='log') continue;
    for (let z=l[2]+.25;z<h[2];z+=.5) for (let y=l[1]+.25;y<h[1];y+=.5) for (let x=l[0]+.25;x<h[0];x+=.5) {
      solid[(Math.floor(z*2+sz/2)*sy+Math.floor(y*2+2))*sx+Math.floor(x*2+sx/2)] = 1;
    }
  }
  const sun:Vec = [Math.sin(front-.78)*.68,.735,-Math.cos(front-.78)*.68];
  const shadow = (x:number,y:number,z:number) => {
    let amount = 0;
    for (const spread of [-.17,0,.17]) {
      const dx = (sun[0]+spread)*.35, dz = (sun[2]-spread)*.35;
      for (let step=1;step<26;step++) {
        const h = y+sun[1]*step*.35;
        if (h>height) break;
        if (hit(x+dx*step,h,z+dz*step)) { amount += 1/3; break; }
      }
    }
    return amount;
  };
  const faces:Face[] = [], textures = new Map<string,Uint8Array>();
  for (const {low,high,item,finish,index} of boxes) {
    for (const normal of axes) for (const sign of [-1,1]) {
      const side:Axis = normal===0?2:0;
      const up:Axis = normal===1?2:1;
      const surface = (sign>0?high:low)[normal];
      const style = finish==='log' && normal===1 ? 'end' : finish;
      const key = item+'-'+style+'-'+index%7;
      let texture = textures.get(key);
      if (!texture) { texture = localTile(item,style) ?? grain(item,style,index%7); textures.set(key,texture); }
      const corners:Corner[] = [];
      let hidden = true;
      for (const k of [0,1,3,2]) {
        const p:Vec = [...low];
        p[normal] = surface;
        p[side] = (k&1?high:low)[side];
        p[up] = (k&2?high:low)[up];
        const sample:Vec = [...p];
        const du = k&1?1:-1, dv = k&2?1:-1;
        sample[normal] += sign*.028;
        sample[side] -= du*.018;
        sample[up] -= dv*.018;
        if (!hit(...sample)) hidden = false;
        const test = (a:number,b:number) => {
          const q:Vec = [...sample];
          q[side] += du*a;
          q[up] += dv*b;
          return q[1]<0 || hit(...q) ? 1:0;
        };
        const occlusion = 1-.17*(test(.13,0)+test(0,.13))-.08*test(.13,.13);
        const key = Math.max(0,sun[normal]*sign);
        const direct = key ? key*(1-.85*shadow(...sample)):0;
        const sky = normal===1 ? sign>0?.78:.28 : .56;
        let glow = 0;
        for (const lamp of lights) {
          const d = (lamp[0]-p[0])**2+(lamp[1]-p[1])**2+(lamp[2]-p[2])**2;
          if (d<14 && (lamp[normal]-surface)*sign>=-.05) glow += 1.25/(.8+d);
        }
        const light:Vec = finish==='fire' || finish==='ember' ? [1,1,1] : [
          (sky*.95+direct*.84)*occlusion + glow,
          (sky+direct*.75)*occlusion + glow*.62,
          (sky*1.14+direct*.56)*occlusion + glow*.21,
        ];
        corners.push({p, u:(p[side]-low[side])*16, v:(p[up]-low[up])*16, light});
      }
      if (!hidden) faces.push({corners,normal,sign,texture});
    }
  }
  // A translucent studio ground shadow, unrelated to world terrain.
  const size = 112, span = Math.max(width,depth,height)*2.1;
  const matte = new Uint8ClampedArray(size*size*4);
  for (let j=0;j<size;j++) for (let i=0;i<size;i++) {
    const x=(i/size-.5)*span, z=(j/size-.5)*span;
    const edge = Math.max(0,Math.abs(x)-width/2,Math.abs(z)-depth/2);
    const inside = Math.abs(x)<width/2 && Math.abs(z)<depth/2;
    const ambient = inside ? .7 : .55*Math.exp(-edge*1.65);
    const base = 1-clamp(ambient+.48*shadow(x,.03,z),0,.89);
    const glow = lights.reduce((sum,l)=>sum+Math.max(0,1-((l[0]-x)**2+(l[2]-z)**2)/6)**2,0);
    const n=(j*size+i)*4;
    matte[n]=58*base+glow*63; matte[n+1]=71*base+glow*29; matte[n+2]=73*base+glow*6;
    matte[n+3]=255*clamp(1-Math.max(0,edge-1)/(span*.26))**2;
  }
  return { model, faces, matte, size, span, lights };
}

export function camera(model:Model,view:View,w:number,h:number) {
  const {width,depth,height} = model;
  const radius = Math.hypot(width,depth,height)*.5;
  const distance = radius*3.45;
  const s=Math.sin(view.yaw), c=Math.cos(view.yaw), a=Math.sin(view.pitch), b=Math.cos(view.pitch);
  const eye:Vec = [s*b*distance,height*.47+a*distance,-c*b*distance];
  // Frame actual projected corners, including the entrance, without clipping tall peaks
  // or fitting a lot of empty space above a low roof.
  let left=Infinity, right=-Infinity, top=Infinity, bottom=-Infinity;
  for (const {low,high} of model.boxes) for (let k=0;k<8;k++) {
    const x=(k&1?high:low)[0], z=(k&2?high:low)[2], y=(k&4?high:low)[1]-height*.47;
    const away=s*x-c*z, denom=distance-away*b-y*a;
    const u=(x*c+z*s)/denom, v=(away*a-y*b)/denom;
    left=Math.min(left,u); right=Math.max(right,u);
    top=Math.min(top,v); bottom=Math.max(bottom,v);
  }
  const focal=Math.min(w*.85/(right-left),h*.716/(bottom-top),distance*Math.min(w,h)*.45)*view.zoom;
  const centerX=w*.5-(left+right)*.5*focal;
  const centerY=h*.477-(top+bottom)*.5*focal;
  function project([x,y,z]:Vec) {
    y-=height*.47;
    const away = s*x-c*z;
    const q=1/(distance-away*b-y*a);
    return {x:centerX+(x*c+z*s)*focal*q, y:centerY+(away*a-y*b)*focal*q, q};
  }
  return { eye,project,focal,centerX,centerY };
}

// Perspective-correct UVs, per-corner lighting and a depth buffer. Only visible triangles
// are rasterized. No WebGL context or persistent redraw loop is required in a system webview.
function triangle(a:Vertex,b:Vertex,c:Vertex,texture:Uint8Array, image:ImageData, depth:Float32Array) {
  const {width:w,height:h,data} = image;
  const minX=Math.max(0,Math.floor(Math.min(a.x,b.x,c.x))), maxX=Math.min(w-1,Math.ceil(Math.max(a.x,b.x,c.x)));
  const minY=Math.max(0,Math.floor(Math.min(a.y,b.y,c.y))), maxY=Math.min(h-1,Math.ceil(Math.max(a.y,b.y,c.y)));
  const ax=b.x-a.x, ay=b.y-a.y, bx=c.x-a.x, by=c.y-a.y;
  const det=ax*by-ay*bx;
  if (Math.abs(det)<.00001) return;
  const du=by/det, dv=-ay/det;
  for (let y=minY;y<=maxY;y++) {
    let u=(minX+.5-a.x)*du-(y+.5-a.y)*bx/det;
    let v=(minX+.5-a.x)*dv+(y+.5-a.y)*ax/det;
    for (let x=minX;x<=maxX;x++,u+=du,v+=dv) {
      const t=1-u-v;
      if (u<-.000001 || v<-.000001 || t<-.000001) continue;
      const m=t*a.q,n=u*b.q,r=v*c.q,q=m+n+r;
      const pixel=y*w+x;
      if (q<=depth[pixel]!) continue;
      const tx=Math.floor((m*a.u+n*b.u+r*c.u)/q)&15;
      const ty=Math.floor((m*a.v+n*b.v+r*c.v)/q)&15;
      const local=texture.length===1024;
      const idx=(ty*16+tx)*(local?4:3);
      if (local && texture[idx+3]! < 32) continue;
      depth[pixel]=q;
      for (const k of axes) {
        data[pixel*4+k]=texture[idx+k]!*(a.light[k]*m+b.light[k]*n+c.light[k]*r)/q;
      }
      data[pixel*4+3]=255;
    }
  }
}

export function renderer(canvas:HTMLCanvasElement, scene:ReturnType<typeof prepare>) {
  const ctx=canvas.getContext('2d')!;
  let image:ImageData, depth:Float32Array;
  return (view:View,fast=false) => {
    const {clientWidth:width,clientHeight:height}=canvas;
    if (!width || !height) return;
    const scale=Math.min(fast?1:Math.max(1.35,devicePixelRatio), Math.sqrt((fast?420000:2600000)/(width*height)));
    const w=Math.round(width*scale), h=Math.round(height*scale);
    if (!image || image.width!==w || image.height!==h) {
      canvas.width=w; canvas.height=h;
      image=ctx.createImageData(w,h); depth=new Float32Array(w*h);
    } else { image.data.fill(0); depth.fill(0); }
    const {eye,project,focal,centerX,centerY}=camera(scene.model,view,w,h);
    ctx.clearRect(0,0,w,h);
    // Horizontal screen scanlines correspond to horizontal slices of the ground plane.
    const a=Math.sin(view.pitch), b=Math.cos(view.pitch), c=Math.cos(view.yaw), s=Math.sin(view.yaw);
    const ground=scene.matte, n=scene.size;
    for (let y=0;y<h;y++) {
      const down=(y-centerY)/focal;
      if (a+b*down<=.001) continue;
      const length=eye[1]/(a+b*down);
      const off=length*(b-a*down);
      const k=n/scene.span, stride=length/focal*k;
      let px=n*.5+(eye[0]-s*off)*k-centerX*c*stride;
      let pz=n*.5+(eye[2]+c*off)*k-centerX*s*stride;
      for (let x=0;x<w;x++,px+=c*stride,pz+=s*stride) {
        if (px<0 || pz<0 || px>=n-1 || pz>=n-1) continue;
        const i=px|0,j=pz|0, u=px-i,v=pz-j, p=(j*n+i)*4;
        const q=(y*w+x)*4;
        for (let channel=0;channel<4;channel++) {
          const t=p+channel;
          image.data[q+channel]=(ground[t]!*(1-u)+ground[t+4]!*u)*(1-v)
            +(ground[t+n*4]!*(1-u)+ground[t+n*4+4]!*u)*v;
        }
      }
    }
    for (const {corners,sign,normal,texture} of scene.faces) {
      if ((eye[normal]-corners[0]!.p[normal])*sign<=0) continue;
      const vs=corners.map(vertex=>({...project(vertex.p),u:vertex.u,v:vertex.v,light:vertex.light}));
      triangle(vs[0]!,vs[1]!,vs[2]!,texture,image,depth);
      triangle(vs[0]!,vs[2]!,vs[3]!,texture,image,depth);
    }
    ctx.putImageData(image,0,0);
    ctx.globalCompositeOperation='screen';
    for (const point of scene.lights) {
      const {x,y,q}=project(point);
      if (x<0 || y<0 || x>=w || y>=h || depth[(y|0)*w+(x|0)]!>q/(1-.2*q)) continue;
      const r=focal*q*1.13;
      const glow=ctx.createRadialGradient(x,y,0,x,y,r);
      glow.addColorStop(0,'#ffffdf');glow.addColorStop(.09,'#ffbe46ec');
      glow.addColorStop(.24,'#ff872d7c');glow.addColorStop(1,'#ff651000');
      ctx.fillStyle=glow;ctx.fillRect(x-r,y-r,r*2,r*2);
    }
    ctx.globalCompositeOperation='source-over';
  };
}
