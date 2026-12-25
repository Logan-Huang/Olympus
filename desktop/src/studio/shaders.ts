const common=`#version 300 es
precision highp float;
precision highp sampler2DArray;
precision highp sampler2DShadow;
uniform vec3 eye, rightAxis, above, forwardAxis;
uniform vec2 lens, shift;
uniform vec3 origin, sun, sunRight, sunUp;
uniform float shadowRadius, shadowOffset;
// The visible part of the building. A cell belongs to the side its surface looks away from.
uniform vec3 cutLo, cutHi;
// Near and far plane follow the size of the plan, so thin carpets keep their depth on a megabase.
uniform vec2 clip;
vec4 project(vec3 p) {
  vec3 v=p-eye;
  float d=dot(v,forwardAxis);
  return vec4(dot(v,rightAxis)*lens.x+shift.x*d,dot(v,above)*lens.y+shift.y*d,d*clip.x+clip.y,d);
}
bool cutAway(vec3 p) { return any(lessThan(p,cutLo))||any(greaterThan(p,cutHi)); }
vec3 sunSpace(vec3 p) {
  vec3 r=p-origin;
  return vec3(dot(r,sunRight),dot(r,sunUp),-dot(r,sun))/shadowRadius;
}
`;
const lighting=`
uniform sampler2DShadow depth;
float shadow(vec3 p,vec3 n) {
  vec3 coord=sunSpace(p+n*shadowOffset)*.5+.5;
  coord.z-=.00038;
  if(any(greaterThan(abs(coord.xy-.5),vec2(.491)))||coord.z>.999)return 1.;
  vec2 t=1./vec2(textureSize(depth,0));
  float value=0.;
  for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)
    value+=texture(depth,coord+vec3(vec2(float(i),float(j))*t*1.41,0));
  return value/9.;
}
vec3 roll(vec3 c) {
  vec3 over=max(c-.84,vec3(0));
  return min(c,vec3(.84))+over/(1.+over*5.6);
}
`;
// Packed by mesh.ts: positions and texture coordinates in 1/128 blocks, one block above zero.
const geometry=`
layout(location=0) in vec3 place;
layout(location=1) in float material;
layout(location=2) in vec3 normal;
layout(location=3) in float kind;
layout(location=4) in vec2 tex;
layout(location=5) in vec4 light;
out vec3 uv,point,n;
void unpack() {
  point=place/128.-1.;n=normal;uv=vec3(tex/128.-1.,material);
}
`;
export const depthVert=common+geometry+`
void main(){
  unpack();gl_Position=vec4(sunSpace(point),1.);
}
`;
export const depthFrag=common+`
uniform sampler2DArray atlas;
in vec3 uv,point,n;
void main(){ if(texture(atlas,uv).a<.45||cutAway(point-n*.01))discard; }
`;
export const houseVert=common+geometry+`
out vec3 baked;
flat out vec2 fx;
void main(){
  unpack();baked=vec3(light.x/200.,light.yz/64.);fx=vec2(light.w/100.,kind);
  gl_Position=project(point);
}
`;
export const houseFrag=common+lighting+`
uniform sampler2DArray atlas;
uniform sampler2D noiseMap;
in vec3 uv,point,n,baked;
flat in vec2 fx;
out vec4 pixel;
void main() {
  vec3 inside=point-n*.01;
  if(point.y<1.9||cutAway(inside))discard;
  vec4 sampleColor=texture(atlas,uv);
  if(sampleColor.a<.45 && fx.y!=3.)discard;
  vec3 base=sampleColor.rgb, view=normalize(eye-point);
  float light=shadow(point,n), diffuse=max(dot(n,sun),0.);
  float sky=clamp(.52+.44*n.y,.07,1.);
  // A slight difference from block to block, also within one large merged face.
  ivec3 cell=ivec3(floor(inside));
  float ao=baked.x*(.94+.12*texelFetch(noiseMap,ivec2(cell.x+cell.y*37,cell.z+cell.y*101)&255,0).r);
  if(fx.y==1.){
    diffuse=.31+.62*diffuse;
    ao=ao*.67+.33;
  }
  vec3 ambient=mix(vec3(.49,.398,.35),vec3(.72,.79,.98),sky);
  vec3 key=vec3(.86,.68,.435)*light*diffuse;
  vec3 color=base*(ambient+key)*ao;
  // Warm bounced light from the garden softens the shadow side of the eaves.
  color+=vec3(.051,.032,.018)*ao*clamp(n.x+.84,0.,1.)*sqrt(base.r);
  vec3 lamps=baked.y*vec3(1.,.45,.105)+baked.z*vec3(.086,.57,.78);
  color+=lamps*(base*.86+.19);
  if(fx.x>0.){
    color=mix(color,base*(1.31+fx.x*.22),min(1.,fx.x));
    if(fx.x>1.) color+=.15;
  }
  if(fx.y==2.){
    float fresnel=pow(1.-max(0.,dot(view,n)),3.);
    color=mix(color,vec3(.81,.94,.98),fresnel*.56+.13);
  }
  if(fx.y==4.) color+=.096*light;
  // Sunlit edges on the far side, and a slight wash of aerial perspective.
  color+=vec3(.11,.068,.035)*smoothstep(0.,.6,dot(sun,n))*light*pow(1.-abs(dot(n,view)),3.);
  float haze=smoothstep(-18.,62.,dot(point-origin,forwardAxis)*min(1.,40./shadowRadius))*.17;
  color=mix(color,vec3(.84,.79,.72),haze);
  float opacity=1.;
  if(fx.y==3.) {
    // Retain the client's pane outlines and glints. Open texels reflect the
    // sky at grazing angles and reveal the actual rooms and lamps behind them.
    float fresnel=pow(1.-clamp(dot(n,view),0.,1.),3.);
    vec3 reflection=mix(vec3(.41,.66,.73),vec3(.97,.91,.76),
      smoothstep(-.1,.5,reflect(-view,n).y));
    float clear=1.-smoothstep(.02,.70,sampleColor.a);
    color=mix(color,reflection,clear*(.64+.35*fresnel));
    opacity=max(sampleColor.a,.2+.48*fresnel);
  }
  pixel=vec4(roll(color),opacity);
}
`;
export const skyVert=common+`
out vec2 ndc;
void main(){
  ndc=vec2(float(gl_VertexID==1?3:-1),float(gl_VertexID==2?3:-1));
  gl_Position=vec4(ndc,1.,1.);
}
`;
export const skyFrag=common+lighting+`
uniform sampler2D noiseMap;
uniform vec2 extent;
in vec2 ndc;
out vec4 pixel;
float noiseAt(vec2 p){return texture(noiseMap,(p+.5)/256.).r;}
float field(vec2 p){return noiseAt(p)*.58+noiseAt(p*2.18)*.26+noiseAt(p*4.65)*.12+noiseAt(p*9.95)*.04;}
uniform bool surveyed;
void main(){
  vec3 ray=normalize(forwardAxis+rightAxis*(ndc.x-shift.x)/lens.x+above*(ndc.y-shift.y)/lens.y);
  float h=ray.y;
  float soft=pow(max(0.,dot(ray,normalize(vec3(-.8,.38,.68)))),5.);
  vec3 sky=mix(vec3(1.,.86,.69),vec3(.225,.557,.866),smoothstep(-.045,.30,h));
  sky+=vec3(.38,.18,.06)*soft;
  vec2 air=ray.xz/(.115+max(.01,h))*3.;
  float cloud=field(air+vec2(4.13,1.30))+.055*field(air*14.);
  float flare=clamp(dot(ray,normalize(vec3(-.75,.24,.72))),0.,1.);
  float f=smoothstep(.54,.68,cloud)*smoothstep(.022,.17,h);
  sky=mix(sky,mix(vec3(.88,.86,.87),vec3(1.,.98,.91),smoothstep(.63,.74,cloud)),f*.94);
  sky+=pow(flare,22.)*vec3(.42,.224,.058)+pow(flare,210.)*vec3(.62,.43,.35);
  // Backdrop only. Hazy ridgelines never become part of a schematic.
  vec2 ridgeDirection=ray.xz/max(.0001,length(ray.xz));
  for(int i=0;i<3;i++){
    float j=float(i);
    float ridge=field(ridgeDirection*(5.+j*3.)+vec2(0.,31.+j*27.));
    float altitude=.117*ridge-.036-j*.027;
    float branch=noiseAt(ridgeDirection*360.+vec2(j+18.));
    float edge=altitude+.010*branch+.006*noiseAt(ridgeDirection*1095.+vec2(18.+j));
    float veil=clamp((altitude-h)*10.,0.,1.);
    vec3 mountain=mix(vec3(.565,.69,.747),vec3(.235,.446,.35),j*.49);
    float grove=field(ridgeDirection*54.+vec2(h*68.,h*129.+j*8.))*.86+.14*branch;
    mountain+=vec3(.183,.139,.092)*veil+(grove-.5)*.135;
    mountain=mix(mountain,vec3(.99,.817,.61),pow(flare,7.)*.62);
    sky=mix(sky,mountain+soft*.17,1.-smoothstep(edge-.001,edge+.001,h));
  }
  if(!surveyed&&h<-.001){
    float d=(eye.y-1.91)/-h;
    vec3 p=eye+d*ray;
    float distanceFromSite=length(max(abs(p.xz-origin.xz)-extent,vec2(0.)));
    float light=distanceFromSite<max(42.,shadowRadius)?shadow(p,vec3(0.,1.,0.)):1.;
    float tint=field(p.xz*.116+vec2(8.2));
    float blade=noiseAt(floor(p.xz*10.));
    vec3 turf=mix(vec3(.245,.414,.117),vec3(.659,.742,.285),tint);
    turf*=.875+.18*blade+.12*noiseAt(floor(p.xz*.98));
    turf*=mix(vec3(.58,.67,.86),vec3(1.,1.,.93),light);
    vec3 distant=mix(sky,vec3(.41,.567,.324)+.097*tint,smoothstep(.05,.19,-h));
    sky=mix(turf,distant,smoothstep(4.,99.,distanceFromSite));
  }
  float vignette=smoothstep(.48,1.55,length(ndc));
  pixel=vec4(roll(sky)*(1.-vignette*.135),1.);
}
`;
export const glowVert=common+`
layout(location=0) in vec3 position;
layout(location=1) in vec2 params;
out vec2 local;
flat out vec2 light;
void main(){
  int id=gl_VertexID;
  local=vec2(id==0||id==3||id==5?-1.:1.,id==2||id==4||id==5?1.:-1.);
  vec3 facing=normalize(eye-position);
  vec3 center=position+facing*(params.x<.9?.62:.29);
  gl_Position=project(center+(local.x*rightAxis+local.y*above)*(1.65*params.x));
  light=params;
  if(cutAway(position))gl_Position=vec4(2.,2.,2.,1.);
}
`;
export const glowFrag=common+`
in vec2 local;
flat in vec2 light;
out vec4 pixel;
void main(){
  float d=length(local);
  float alpha=(exp(-5.6*d)*.77+exp(-16.*d)*.34)*(1.-smoothstep(.65,1.,d));
  vec3 color=mix(vec3(1.,.48,.084),vec3(.12,.82,1.),light.y);
  pixel=vec4(color*alpha*light.x,0.);
}
`;
