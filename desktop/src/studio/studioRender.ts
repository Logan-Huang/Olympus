import type { StudioPlan } from './types.ts';
import { stride, type Chunk, type Lamp, type Material } from './mesh.ts';
import type { V3 } from './sculpt.ts';
import { hash, texture as tile, tileSize } from './textures.ts';
import * as shaders from './shaders.ts';

export type Camera={yaw:number; pitch:number;zoom:number;panX:number;panY:number};
export const home=():Camera=>({yaw:.402,pitch:-.052,zoom:1,panX:0,panY:0});
function orientation(yaw:number,pitch:number) {
  const s=Math.sin(yaw), c=Math.cos(yaw), a=Math.sin(pitch), b=Math.cos(pitch);
  const right:V3=[c,0,s], up:V3=[-s*a,b,c*a], away:V3=[s*b,a,-c*b];
  return {right,up,away};
}
/** A perspective fit around the actual skyline and garden. Sample the top of each
 * occupied column once so uneven towers and sloping gables stay inside the viewport. */
export function framing(plan:StudioPlan,lift=0) {
  // Wide plans share one sample between a few columns. The fit runs again for every frame.
  const grain=Math.max(1,Math.ceil(Math.max(plan.width,plan.depth)/64));
  const across=Math.ceil(plan.width/grain),back=Math.ceil(plan.depth/grain);
  const tops=new Uint16Array(across*back);
  for(const {x,y,z} of plan.blocks) {
    if(y+lift<2)continue;
    const i=Math.floor(x/grain)+across*Math.floor(z/grain);
    tops[i]=Math.max(y+lift+1,tops[i]!);
  }
  const corners:V3[]=[];
  for(const x of [0,plan.width])for(const z of [0,plan.depth])corners.push([x,1.9,z]);
  for(let j=0;j<=back;j++)for(let i=0;i<=across;i++) {
    let top=0;
    for(const [a,b] of [[i-1,j-1],[i,j-1],[i-1,j],[i,j]] as const)
      if(a>=0&&b>=0&&a<across&&b<back)top=Math.max(top,tops[a+across*b]!);
    if(top)corners.push([Math.min(plan.width,i*grain),top,Math.min(plan.depth,j*grain)]);
  }
  const height=plan.height+lift;
  const center:V3=[plan.width*.5,height*.5-2,plan.depth*.5];
  const distance=Math.hypot(plan.width,height,plan.depth)*1.1;
  return (camera:Camera,w:number,h:number,density:number)=>{
    const {right,up,away}=orientation(camera.yaw,camera.pitch);
    const eye:V3=[0,0,0];
    for(const i of [0,1,2] as const)eye[i]=center[i]+away[i]*distance;
    eye[1]=Math.max(3.7,eye[1]);
    let left=Infinity, bottom=Infinity, top=-Infinity, rightEdge=-Infinity;
    for(const p of corners) {
      const x=p[0]-eye[0], y=p[1]-eye[1], z=p[2]-eye[2];
      const d=-x*away[0]-y*away[1]-z*away[2];
      const u=(x*right[0]+z*right[2])/d, v=(x*up[0]+y*up[1]+z*up[2])/d;
      left=Math.min(left,u);rightEdge=Math.max(rightEdge,u);bottom=Math.min(bottom,v);top=Math.max(top,v);
    }
    const bottomPad=Math.max(.052*h,Math.min(h*.125,69*density));
    const topPad=.053*h;
    const focal=Math.min(w*.953/(rightEdge-left),(h-topPad-bottomPad)/(top-bottom))*camera.zoom;
    const shift=[-(rightEdge+left)*focal/w,(bottomPad-topPad-(top+bottom)*focal)/h] as const;
    for(const i of [0,1,2] as const)eye[i]+=right[i]*camera.panX+up[i]*camera.panY;
    eye[1]=Math.max(3.2,eye[1]);
    return {right,up,away,eye,shift,focal,distance};
  };
}

function resources(gl:WebGL2RenderingContext) {
  const release:(()=>void)[]=[];
  const object=<T,>(value:T|null,remove:(v:T)=>void)=>{
    if(value===null)throw Error('Graphics allocation failed');
    release.push(()=>remove(value));
    return value;
  };
  function program(v:string,f:string) {
    const p=object(gl.createProgram(),p=>gl.deleteProgram(p));
    for(const [type,source] of [[gl.VERTEX_SHADER,v],[gl.FRAGMENT_SHADER,f]] as const){
      const shader=object(gl.createShader(type),s=>gl.deleteShader(s));
      gl.shaderSource(shader,source);gl.compileShader(shader);
      if(!gl.getShaderParameter(shader,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(shader)??'Shader compile failed');
      gl.attachShader(p,shader);
    }
    gl.linkProgram(p);
    if(!gl.getProgramParameter(p,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(p)??'Link error');
    return p;
  }
  function vao(){
    const array=object(gl.createVertexArray(),v=>gl.deleteVertexArray(v));
    gl.bindVertexArray(array);return array;
  }
  function buffer(data:ArrayBuffer|Float32Array<ArrayBuffer>|Uint32Array<ArrayBuffer>,target:number=gl.ARRAY_BUFFER) {
    const b=object(gl.createBuffer(),b=>gl.deleteBuffer(b));
    gl.bindBuffer(target,b);
    gl.bufferData(target,data,gl.STATIC_DRAW);
    return b;
  }
  function attribute(index:number,size:number,step:number,offset:number,instance=false){
    gl.enableVertexAttribArray(index);gl.vertexAttribPointer(index,size,gl.FLOAT,false,step*4,offset*4);
    if(instance)gl.vertexAttribDivisor(index,1);
  }
  function texture(unit:number,target:number=gl.TEXTURE_2D) {
    const t=object(gl.createTexture(),t=>gl.deleteTexture(t));
    gl.activeTexture(gl.TEXTURE0+unit);gl.bindTexture(target,t);
    gl.texParameteri(target,gl.TEXTURE_MIN_FILTER,gl.LINEAR);
    gl.texParameteri(target,gl.TEXTURE_MAG_FILTER,gl.LINEAR);
    return t;
  }
  return {program,vao,buffer,attribute,texture,frame:()=>object(gl.createFramebuffer(),f=>gl.deleteFramebuffer(f)),
    dispose:()=>{for(const destroy of release.reverse())destroy();release.length=0;}};
}
type Batch={buffer:WebGLBuffer;array:WebGLVertexArrayObject|null;quads:number;solid:number;lo:V3;hi:V3};

export function scene(canvas:HTMLCanvasElement,plan:StudioPlan,front=0,lift=0,site?:{focus:StudioPlan;margin:number;up:number}) {
  const gl=canvas.getContext('webgl2',{alpha:false,antialias:true,preserveDrawingBuffer:true});
  if(!gl)throw Error('WebGL 2 is unavailable. Enable hardware acceleration and reopen the studio.');
  const {program,vao,buffer,attribute,texture,frame,dispose}=resources(gl);
  try {
    const g=gl;
    const silhouette=program(shaders.depthVert,shaders.depthFrag);
    const house=program(shaders.houseVert,shaders.houseFrag);
    const sky=program(shaders.skyVert,shaders.skyFrag);
    const glow=program(shaders.glowVert,shaders.glowFrag);
    const known=new Map<WebGLProgram,Map<string,WebGLUniformLocation|null>>();
    const uniform=(p:WebGLProgram,name:string)=>{
      let names=known.get(p);
      if(!names){names=new Map();known.set(p,names);}
      if(!names.has(name))names.set(name,g.getUniformLocation(p,name));
      return names.get(name)!;
    };
    const height=plan.height+lift;
    const fit=framing(site?.focus??plan,lift);
    const radius=Math.hypot(plan.width,height,plan.depth)*.525;
    const mid:V3=[plan.width*.5,height*.5,plan.depth*.5];
    const sun=orientation(front-.79,Math.max(plan.width,plan.depth)<32?.69:.852);
    const most=g.getParameter(g.MAX_TEXTURE_SIZE) as number;
    const size=Math.min(most,radius>45?4096:2048);
    const shadow=texture(1);
    g.texStorage2D(g.TEXTURE_2D,1,g.DEPTH_COMPONENT24,size,size);
    g.texParameteri(g.TEXTURE_2D,g.TEXTURE_COMPARE_MODE,g.COMPARE_REF_TO_TEXTURE);
    g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_S,g.CLAMP_TO_EDGE);
    g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_T,g.CLAMP_TO_EDGE);
    texture(2);
    const noise=Uint8Array.from({length:256*256},(_,i)=>hash(i%256,i>>8,41)*256);
    g.texImage2D(g.TEXTURE_2D,0,g.R8,256,256,0,g.RED,g.UNSIGNED_BYTE,noise);
    for(const p of [house,sky,silhouette,glow]){
      g.useProgram(p);
      g.uniform1i(uniform(p,'atlas'),0);
      g.uniform1i(uniform(p,'depth'),1);
      g.uniform1i(uniform(p,'noiseMap'),2);
      g.uniform3fv(uniform(p,'origin'),mid);
      g.uniform2f(uniform(p,'extent'),mid[0],mid[2]);
      g.uniform3fv(uniform(p,'sun'),sun.away);
      g.uniform3fv(uniform(p,'sunUp'),sun.up);
      g.uniform3fv(uniform(p,'sunRight'),sun.right);
      g.uniform1f(uniform(p,'shadowRadius'),radius);
      g.uniform1f(uniform(p,'shadowOffset'),Math.max(.042,3*radius/size));
      g.uniform3f(uniform(p,'cutLo'),-99,-99,-99);
      g.uniform3f(uniform(p,'cutHi'),999,999,999);
    }
    const target=frame();
    g.bindFramebuffer(g.FRAMEBUFFER,target);
    g.framebufferTexture2D(g.FRAMEBUFFER,g.DEPTH_ATTACHMENT,g.TEXTURE_2D,shadow,0);
    g.drawBuffers([g.NONE]);g.readBuffer(g.NONE);
    if(g.checkFramebufferStatus(g.FRAMEBUFFER)!==g.FRAMEBUFFER_COMPLETE)throw Error('Shadow buffer unavailable');
    g.bindFramebuffer(g.FRAMEBUFFER,null);
    g.frontFace(g.CW);

    const batches:Batch[]=[];
    let halos:WebGLVertexArrayObject|undefined,lampCount=0,ready=false,stale=true;
    let cap:Batch|undefined,indices:WebGLBuffer|undefined,indexed=0;
    /** All quads use the same corner order, so one index buffer serves every batch. */
    function pattern(quads:number) {
      if(indices&&quads<=indexed)return indices;
      const data=new Uint32Array(quads*6);
      for(let i=0,v=0;i<data.length;i+=6,v+=4) {
        data[i]=v;data[i+1]=v+1;data[i+2]=v+2;data[i+3]=v;data[i+4]=v+2;data[i+5]=v+3;
      }
      g.bindVertexArray(null);
      if(indices){g.bindBuffer(g.ELEMENT_ARRAY_BUFFER,indices);g.bufferData(g.ELEMENT_ARRAY_BUFFER,data,g.STATIC_DRAW);}
      else indices=buffer(data,g.ELEMENT_ARRAY_BUFFER);
      indexed=quads;
      return indices;
    }
    function layout(batch:Batch) {
      const order=pattern(batch.quads);
      batch.array??=vao();
      g.bindVertexArray(batch.array);
      g.bindBuffer(g.ARRAY_BUFFER,batch.buffer);
      const put=(index:number,count:number,type:number,normalized:boolean,offset:number)=>{
        g.enableVertexAttribArray(index);g.vertexAttribPointer(index,count,type,normalized,stride,offset);
      };
      put(0,3,g.UNSIGNED_SHORT,false,0);put(1,1,g.UNSIGNED_SHORT,false,6);put(2,3,g.BYTE,true,8);
      put(3,1,g.UNSIGNED_BYTE,false,11);put(4,2,g.UNSIGNED_SHORT,false,12);put(5,4,g.UNSIGNED_BYTE,false,16);
      g.bindBuffer(g.ELEMENT_ARRAY_BUFFER,order);
      g.bindVertexArray(null);
    }
    const layers=Math.min(2048,g.getParameter(g.MAX_ARRAY_TEXTURE_LAYERS) as number);
    function materials(list:Material[],lamps:Lamp[]) {
      texture(0,g.TEXTURE_2D_ARRAY);
      g.texStorage3D(g.TEXTURE_2D_ARRAY,6,g.RGBA8,tileSize,tileSize,Math.max(1,list.length));
      for(const [i,{id,finish}] of list.entries())
        g.texSubImage3D(g.TEXTURE_2D_ARRAY,0,0,0,i,tileSize,tileSize,1,g.RGBA,g.UNSIGNED_BYTE,tile(id,finish));
      g.texParameteri(g.TEXTURE_2D_ARRAY,g.TEXTURE_MAG_FILTER,g.NEAREST);
      g.texParameteri(g.TEXTURE_2D_ARRAY,g.TEXTURE_MIN_FILTER,g.NEAREST_MIPMAP_LINEAR);
      g.generateMipmap(g.TEXTURE_2D_ARRAY);
      halos=vao();
      buffer(new Float32Array(lamps.flatMap(l=>[l.x,l.y,l.z,l.power,Number(l.cold)])));
      attribute(0,3,5,0,true);attribute(1,2,5,3,true);
      g.bindVertexArray(null);
      lampCount=lamps.length;
    }
    function add({vertices,quads,solid,lo,hi}:Chunk) {
      g.bindVertexArray(null);
      batches.push({buffer:buffer(vertices),array:null,quads,solid,lo,hi});
    }
    /** Every piece has arrived. */
    function finish() {
      pattern(batches.reduce((n,b)=>Math.max(n,b.quads),1));
      for(const batch of batches)layout(batch);
      ready=stale=true;
    }
    function draw(batch:Batch,glazing:boolean) {
      const count=glazing?batch.quads-batch.solid:batch.solid;
      if(!count||!batch.array)return;
      g.bindVertexArray(batch.array);
      g.drawElements(g.TRIANGLES,count*6,g.UNSIGNED_INT,glazing?batch.solid*24:0);
    }
    /** Fixed sun. Its depth map changes only with the model or the cut. */
    function shade() {
      stale=false;
      g.bindFramebuffer(g.FRAMEBUFFER,target);
      g.viewport(0,0,size,size);g.depthMask(true);g.clear(g.DEPTH_BUFFER_BIT);
      g.enable(g.DEPTH_TEST);g.disable(g.CULL_FACE);
      g.useProgram(silhouette);
      for(const batch of batches)draw(batch,false);
      if(cap)draw(cap,false);
      g.bindFramebuffer(g.FRAMEBUFFER,null);
    }
    /** Hide everything outside a box and show the faces that the cut laid open. */
    function cut(lo:V3,hi:V3) {
      for(const p of [house,silhouette,glow]) {
        g.useProgram(p);
        g.uniform3f(uniform(p,'cutLo'),lo[0]||-99,-99,lo[2]||-99);
        g.uniform3f(uniform(p,'cutHi'),hi[0]>=plan.width?999:hi[0],hi[1]>=plan.height?999:hi[1]+lift,hi[2]>=plan.depth?999:hi[2]);
      }
      g.useProgram(null);
      stale=true;
    }
    function open(chunk:Chunk|undefined) {
      if(cap){cap.quads=0;cap.solid=0;}
      if(chunk) {
        if(cap){
          g.bindVertexArray(null);g.bindBuffer(g.ARRAY_BUFFER,cap.buffer);g.bufferData(g.ARRAY_BUFFER,chunk.vertices,g.DYNAMIC_DRAW);
          Object.assign(cap,{quads:chunk.quads,solid:chunk.solid});
        } else {
          g.bindVertexArray(null);
          cap={buffer:buffer(chunk.vertices),array:null,quads:chunk.quads,solid:chunk.solid,lo:chunk.lo,hi:chunk.hi};
        }
        layout(cap);
      }
      stale=true;
    }
    function render(camera:Camera) {
      const scale=Math.min(2,Math.max(1.5,window.devicePixelRatio),Math.sqrt(4800000/(canvas.clientWidth*canvas.clientHeight)));
      const w=Math.round(canvas.clientWidth*scale),h=Math.round(canvas.clientHeight*scale);
      if(!w||!h||!ready)return;
      if(canvas.width!==w || canvas.height!==h){canvas.width=w;canvas.height=h;}
      if(stale)shade();
      const {right,up,away,eye,focal,shift,distance}=fit(camera,w,h,scale);
      if(site){eye[0]+=site.margin;eye[1]+=site.up;eye[2]+=site.margin;}
      const near=distance*.12,far=Math.max(900,distance*3);
      const use=(p:WebGLProgram)=>{
        g.useProgram(p);
        if(p===sky)g.uniform1i(uniform(p,'surveyed'),site?1:0);
        g.uniform3fv(uniform(p,'eye'),eye);
        g.uniform3fv(uniform(p,'rightAxis'),right);
        g.uniform3fv(uniform(p,'above'),up);
        g.uniform3f(uniform(p,'forwardAxis'),-away[0],-away[1],-away[2]);
        g.uniform2f(uniform(p,'lens'),2*focal/w,2*focal/h);
        g.uniform2f(uniform(p,'shift'),shift[0],shift[1]);
        g.uniform2f(uniform(p,'clip'),(far+near)/(far-near),-2*far*near/(far-near));
      };
      const inView=(batch:Batch)=>{
        // Skip a piece only when all eight corners lie beyond the same edge of the picture.
        let sides=15;
        for(let i=0;i<8&&sides;i++) {
          const x=(i&1?batch.hi:batch.lo)[0]-eye[0],y=(i&2?batch.hi:batch.lo)[1]-eye[1],z=(i&4?batch.hi:batch.lo)[2]-eye[2];
          const d=-x*away[0]-y*away[1]-z*away[2];
          const u=(x*right[0]+z*right[2])*2*focal/w+shift[0]*d,v=(x*up[0]+y*up[1]+z*up[2])*2*focal/h+shift[1]*d;
          sides&=(u<-d?1:0)|(u>d?2:0)|(v<-d?4:0)|(v>d?8:0);
        }
        return !sides;
      };
      const seen=batches.filter(inView);
      if(cap)seen.push(cap);
      g.viewport(0,0,w,h);g.depthMask(true);g.clear(g.COLOR_BUFFER_BIT|g.DEPTH_BUFFER_BIT);
      g.disable(g.CULL_FACE);g.disable(g.DEPTH_TEST);g.bindVertexArray(null);
      use(sky);g.drawArrays(g.TRIANGLES,0,3);
      g.enable(g.CULL_FACE);g.enable(g.DEPTH_TEST);
      use(house);
      for(const batch of seen)draw(batch,false);
      g.enable(g.BLEND);g.depthMask(false);
      g.blendFunc(g.SRC_ALPHA,g.ONE_MINUS_SRC_ALPHA);
      for(const batch of seen)draw(batch,true);
      if(halos&&lampCount) {
        g.disable(g.CULL_FACE);g.blendFunc(g.ONE,g.ONE_MINUS_SRC_COLOR);
        g.bindVertexArray(halos);use(glow);
        g.drawArraysInstanced(g.TRIANGLES,0,6,lampCount);
      }
      g.depthMask(true);g.disable(g.BLEND);g.bindVertexArray(null);g.useProgram(null);
    }
    return {dispose,render,layers,materials,add,finish,cut,open};
  } catch(e){dispose();throw e;}
}
