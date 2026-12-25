import type { StudioPlan } from './types.ts';
import type { GroundBlock } from './landscape.ts';
import { mesh, stride } from './mesh.ts';
import type { V3 } from './sculpt.ts';
import { hash, tileSize } from './textures.ts';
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
export function framing(plan:StudioPlan) {
  const columns=new Map<number,number>();
  for(const {x,y,z} of plan.blocks) {
    if(y<2)continue;
    for(let i=x;i<=x+1;i++)for(let j=z;j<=z+1;j++){
      const key=i*128+j;
      columns.set(key,Math.max(y+1,columns.get(key)??0));
    }
  }
  const corners:V3[]=[];
  for(const x of [0,plan.width])for(const z of [0,plan.depth])corners.push([x,1.9,z]);
  for(const [key,y] of columns) corners.push([key>>7,y,key%128]);
  const center:V3=[plan.width*.5,plan.height*.5-2,plan.depth*.5];
  const distance=Math.hypot(plan.width,plan.height,plan.depth)*1.1;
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
    return {right,up,away,eye,shift,focal};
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
  function buffer(data:Float32Array<ArrayBuffer>|Uint32Array<ArrayBuffer>,target:number=gl.ARRAY_BUFFER) {
    gl.bindBuffer(target,object(gl.createBuffer(),b=>gl.deleteBuffer(b)));
    gl.bufferData(target,data,gl.STATIC_DRAW);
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
export function scene(canvas:HTMLCanvasElement,plan:StudioPlan,front=0,ground?:GroundBlock[]) {
  const gl=canvas.getContext('webgl2',{alpha:false,antialias:true,preserveDrawingBuffer:true});
  if(!gl)throw Error('WebGL 2 is unavailable. Enable hardware acceleration and reopen the studio.');
  const {program,vao,buffer,attribute,texture,frame,dispose}=resources(gl);
  try {
    const silhouette=program(shaders.depthVert,shaders.depthFrag);
    const house=program(shaders.houseVert,shaders.houseFrag);
    const sky=program(shaders.skyVert,shaders.skyFrag);
    const glow=program(shaders.glowVert,shaders.glowFrag);
    const {vertices,indices,solidCount,layers,lamps,assets}=mesh(plan,ground);
    const total=indices.length;
    const geometry=vao();
    buffer(vertices);buffer(indices,gl.ELEMENT_ARRAY_BUFFER);
    attribute(0,3,stride,0);attribute(1,3,stride,3);attribute(2,3,stride,6);
    attribute(3,3,stride,9);attribute(4,2,stride,12);
    const halos=vao();
    buffer(new Float32Array(lamps.flatMap(l=>[l.x,l.y,l.z,l.power,Number(l.cold)])));
    attribute(0,3,5,0,true);attribute(1,2,5,3,true);
    const lampCount=lamps.length;
    texture(0,gl.TEXTURE_2D_ARRAY);
    gl.texStorage3D(gl.TEXTURE_2D_ARRAY,6,gl.RGBA8,tileSize,tileSize,layers.length);
    for(const [i,layer] of layers.entries())gl.texSubImage3D(gl.TEXTURE_2D_ARRAY,0,0,0,i,tileSize,tileSize,1,gl.RGBA,gl.UNSIGNED_BYTE,layer);
    gl.texParameteri(gl.TEXTURE_2D_ARRAY,gl.TEXTURE_MAG_FILTER,gl.NEAREST);
    gl.texParameteri(gl.TEXTURE_2D_ARRAY,gl.TEXTURE_MIN_FILTER,gl.NEAREST_MIPMAP_LINEAR);
    gl.generateMipmap(gl.TEXTURE_2D_ARRAY);
    const shadow=texture(1);
    const size=2048;
    gl.texStorage2D(gl.TEXTURE_2D,1,gl.DEPTH_COMPONENT24,size,size);
    gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_COMPARE_MODE,gl.COMPARE_REF_TO_TEXTURE);
    gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_T,gl.CLAMP_TO_EDGE);
    texture(2);
    const noise=Uint8Array.from({length:256*256},(_,i)=>hash(i%256,i>>8,41)*256);
    gl.texImage2D(gl.TEXTURE_2D,0,gl.R8,256,256,0,gl.RED,gl.UNSIGNED_BYTE,noise);
    const fit=framing(plan);
    const radius=Math.hypot(plan.width,plan.height,plan.depth)*.525;
    const mid:V3=[plan.width*.5,plan.height*.5,plan.depth*.5];
    const sun=orientation(front-.79,Math.max(plan.width,plan.depth)<32?.69:.852);
    const uniform=(p:WebGLProgram,name:string)=>gl.getUniformLocation(p,name);
    for(const p of [house,sky,silhouette]){
      gl.useProgram(p);
      gl.uniform1i(uniform(p,'atlas'),0);
      gl.uniform1i(uniform(p,'depth'),1);
      gl.uniform1i(uniform(p,'noiseMap'),2);
      gl.uniform1i(uniform(p,'surveyed'),ground?1:0);
      gl.uniform3fv(uniform(p,'origin'),mid);
      gl.uniform2f(uniform(p,'extent'),mid[0],mid[2]);
      gl.uniform3fv(uniform(p,'sun'),sun.away);
      gl.uniform3fv(uniform(p,'sunUp'),sun.up);
      gl.uniform3fv(uniform(p,'sunRight'),sun.right);
      gl.uniform1f(uniform(p,'shadowRadius'),radius);
    }
    // Fixed sun. Render its depth only when the schematic changes.
    gl.bindFramebuffer(gl.FRAMEBUFFER,frame());
    gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.DEPTH_ATTACHMENT,gl.TEXTURE_2D,shadow,0);
    gl.drawBuffers([gl.NONE]);gl.readBuffer(gl.NONE);
    if(gl.checkFramebufferStatus(gl.FRAMEBUFFER)!==gl.FRAMEBUFFER_COMPLETE)throw Error('Shadow buffer unavailable');
    gl.viewport(0,0,size,size);gl.clear(gl.DEPTH_BUFFER_BIT);
    gl.enable(gl.DEPTH_TEST);gl.disable(gl.CULL_FACE);
    gl.bindVertexArray(geometry);gl.drawElements(gl.TRIANGLES,solidCount,gl.UNSIGNED_INT,0);
    gl.bindFramebuffer(gl.FRAMEBUFFER,null);
    gl.frontFace(gl.CW);
    function render(camera:Camera) {
      const scale=Math.min(2,Math.max(1.5,window.devicePixelRatio),Math.sqrt(4800000/(canvas.clientWidth*canvas.clientHeight)));
      const w=Math.round(canvas.clientWidth*scale),h=Math.round(canvas.clientHeight*scale);
      if(!w||!h)return;
      if(canvas.width!==w || canvas.height!==h){canvas.width=w;canvas.height=h;}
      const {right,up,away,eye,focal,shift}=fit(camera,w,h,scale);
      const use=(p:WebGLProgram)=>{
        gl!.useProgram(p);
        gl!.uniform3fv(uniform(p,'eye'),eye);
        gl!.uniform3fv(uniform(p,'rightAxis'),right);
        gl!.uniform3fv(uniform(p,'above'),up);
        gl!.uniform3f(uniform(p,'forwardAxis'),-away[0],-away[1],-away[2]);
        gl!.uniform2f(uniform(p,'lens'),2*focal/w,2*focal/h);
        gl!.uniform2f(uniform(p,'shift'),shift[0],shift[1]);
      };
      const g=gl!;
      g.viewport(0,0,w,h);g.clear(g.COLOR_BUFFER_BIT|g.DEPTH_BUFFER_BIT);
      g.disable(g.CULL_FACE);g.disable(g.DEPTH_TEST);g.bindVertexArray(null);
      use(sky);g.drawArrays(g.TRIANGLES,0,3);
      g.enable(g.CULL_FACE);g.enable(g.DEPTH_TEST);
      g.bindVertexArray(geometry);use(house);g.drawElements(g.TRIANGLES,solidCount,g.UNSIGNED_INT,0);
      g.enable(g.BLEND);g.depthMask(false);
      if(total>solidCount){
        g.blendFunc(g.SRC_ALPHA,g.ONE_MINUS_SRC_ALPHA);
        g.drawElements(g.TRIANGLES,total-solidCount,g.UNSIGNED_INT,solidCount*Uint32Array.BYTES_PER_ELEMENT);
      }
      g.disable(g.CULL_FACE);g.blendFunc(g.ONE,g.ONE_MINUS_SRC_COLOR);
      g.bindVertexArray(halos);use(glow);
      g.drawArraysInstanced(g.TRIANGLES,0,6,lampCount);
      g.depthMask(true);g.disable(g.BLEND);g.bindVertexArray(null);g.useProgram(null);
    }
    return {dispose,render,assets};
  } catch(e){dispose();throw e;}
}
