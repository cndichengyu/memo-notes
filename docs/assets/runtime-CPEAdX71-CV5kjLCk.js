import{l as J,S as w,b as Z}from"./index-BPHr1wrS.js";const Q={light:{surface:"#dedfe2",track:"#c6c5c9",accent:"#3291FF",accentDeep:"#02458f",frostCenter:"#f9fafc",frostEdge:"#e2e4e9",text:"#1d1d1f",textMuted:"#6e6e75",well:"rgba(0, 0, 0, 0.055)"},dark:{surface:"#17181c",track:"#34353b",accent:"#3291FF",accentDeep:"#02458f",frostCenter:"#2a2c31",frostEdge:"#1c1d21",text:"#f5f5f7",textMuted:"#8d8d95",well:"rgba(255, 255, 255, 0.06)"}};function ee(v){const x=v.replace("#",""),t=parseInt(x.length===3?x.replace(/./g,"$&$&"):x.slice(0,6),16);return[(t>>16&255)/255,(t>>8&255)/255,(t&255)/255]}const te=2.27;function ae(){return{size:[1,1],unit:1,devicePx:1,blurShift:0,center:[0,0],half:[1,1],radius:1,bevel:1,refract:0,mag:0,disp:0,blurC:.35,blurE:2.2,frost:0,rim:.55,caustic:.08,inner:.1,topRefl:.3,shOp:.12,shSoft:34,shOff:22,stretch:[1,1],shift:[0,0],frostCenter:[.98,.98,.99],frostEdge:[.89,.89,.91],surface:[.87,.87,.89],lensOn:1,lightDir:[0,-1],lightMix:0,light:[0,0,1,0],fgHide:0}}const se=new Float32Array([-1,1,0,1,-1,-1,0,0,1,1,1,1,-1,-1,0,0,1,-1,1,0,1,1,1,1]),re=`#version 300 es
in vec2 aPos;
in vec2 aUv;
out vec2 vUv;
void main() {
  vUv = aUv;
  gl_Position = vec4(aPos, 0.0, 1.0);
}
`,ie=`#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;

layout( std140 ) uniform Lens {
  vec2 uSize;
  float uUnit;
  vec2 uCenter;
  vec2 uStretch;
  vec2 uHalf;
  float uRadius;
  float uBevel;
  float uRefract;
  vec2 uShift;
  float uMag;
  float uDisp;
  float uBlurC;
  float uBlurE;
  float uBlurShift;
  vec3 uSurface;
  float uTopRefl;
  vec3 uFrostCenter;
  vec3 uFrostEdge;
  float uFrost;
  float uInner;
  vec2 uLightDir;
  float uLightMix;
  float uDevicePx;
  float uRim;
  float uCaustic;
  vec4 uLight;
  float uLensOn;
  float uFgHide;
  float uShSoft;
  float uShOff;
  float uShOp;
};
uniform sampler2D uBack;
uniform sampler2D uFront;

in vec2 vUv;
out vec4 outColor;

vec2 px;
vec2 p;
vec2 st;
vec2 stBack;
vec4 baseTexel;
vec4 base;
vec2 local;
vec2 q;
float dist;
vec2 qH;
float h;
vec2 qHx;
vec2 qHy;
vec3 normal;
float depth;
float edge;
vec2 qDx;
vec2 qDy;
vec2 sdfSlope;
vec2 sdfDir;
vec2 refr;
vec2 origin;
vec2 magnified;
vec2 atG;
vec2 uvG;
float disp;
vec2 atR;
vec2 uvR;
vec2 stR;
float lod;
vec4 texelR;
vec2 uvGreen;
vec2 stG;
vec4 texelG;
vec2 atB;
vec2 uvB;
vec2 stB;
vec4 texelB;
vec3 glass;
float nx;
float up;
float left;
float right;
float down;
float lightCos;
float facing;
vec3 rimCol;
float away;
float lean;
float rimW;
float aa;
float mask;
vec2 stFg;
vec2 stFront;
vec4 fgTexel;
vec4 fg;
vec2 qNear;
vec2 qFar;
float keep;
vec4 col;

void main() {
  px = ( vec2( vUv.x, ( 1.0 - vUv.y ) ) * uSize );
  p = ( px / vec2( uUnit ) );
  st = vec2( vUv.x, vUv.y );
  stBack = st;
  baseTexel = texture( uBack, stBack );
  base = baseTexel;

  // The lens: this pixel from its centre, and how far outside its edge (negative inside)
  local = ( ( p - uCenter ) / uStretch );
  q = ( ( abs( local ) - uHalf ) + vec2( uRadius ) );
  dist = ( ( length( max( q, 0.0 ) ) + min( max( q.x, q.y ), 0.0 ) ) - uRadius );

  // Surface normal from the bevel height field (0 at the rim, 1 across the flat middle)
  qH = ( ( abs( local ) - uHalf ) + vec2( uRadius ) );
  h = sqrt( ( 1.0 - pow( ( 1.0 - pow( clamp( ( ( - ( ( length( max( qH, 0.0 ) ) + min( max( qH.x, qH.y ), 0.0 ) ) - uRadius ) ) / uBevel ), 0.0, 1.0 ), 0.7142857142857143 ) ), 2.0 ) ) );
  qHx = ( ( abs( ( local + vec2( 1.25, 0.0 ) ) ) - uHalf ) + vec2( uRadius ) );
  qHy = ( ( abs( ( local + vec2( 0.0, 1.25 ) ) ) - uHalf ) + vec2( uRadius ) );
  normal = normalize( vec3( ( - ( ( vec2( ( sqrt( ( 1.0 - pow( ( 1.0 - pow( clamp( ( ( - ( ( length( max( qHx, 0.0 ) ) + min( max( qHx.x, qHx.y ), 0.0 ) ) - uRadius ) ) / uBevel ), 0.0, 1.0 ), 0.7142857142857143 ) ), 2.0 ) ) ) - h ), ( sqrt( ( 1.0 - pow( ( 1.0 - pow( clamp( ( ( - ( ( length( max( qHy, 0.0 ) ) + min( max( qHy.x, qHy.y ), 0.0 ) ) - uRadius ) ) / uBevel ), 0.0, 1.0 ), 0.7142857142857143 ) ), 2.0 ) ) ) - h ) ) / vec2( 1.25 ) ) * vec2( 42.0 ) ) ), 1.0 ) );
  depth = clamp( ( 1.0 - h ), 0.0, 1.0 );
  edge = smoothstep( ( uBevel * 0.35 ), 0.0, ( - dist ) );
  qDx = ( ( abs( ( local + vec2( 1.25, 0.0 ) ) ) - uHalf ) + vec2( uRadius ) );
  qDy = ( ( abs( ( local + vec2( 0.0, 1.25 ) ) ) - uHalf ) + vec2( uRadius ) );
  // On the diagonal of a box's flat middle a step to either side leaves the distance as it was:
  // the slope is ( 0, 0 ), and normalize() of that is not a number, which some GPUs draw as a
  // stray pixel. There the glass is flat, so it faces nowhere. Every other pixel is as it was.
  sdfSlope = vec2( ( ( ( length( max( qDx, 0.0 ) ) + min( max( qDx.x, qDx.y ), 0.0 ) ) - uRadius ) - dist ), ( ( ( length( max( qDy, 0.0 ) ) + min( max( qDy.x, qDy.y ), 0.0 ) ) - uRadius ) - dist ) );
  sdfDir = ( dot( sdfSlope, sdfSlope ) > 0.0 ) ? normalize( sdfSlope ) : vec2( 0.0 );

  // Refraction with chromatic dispersion; the layers are read where nothing was drawn as the
  // surface the control sits on
  refr = ( - ( ( sdfDir * vec2( uRefract ) ) * vec2( pow( edge, 1.6 ) ) ) );
  origin = ( uCenter + uShift );
  magnified = ( local * vec2( ( 1.0 / ( ( uMag * h ) + 1.0 ) ) ) );
  atG = ( ( ( origin + magnified ) + refr ) * vec2( uUnit ) );
  uvG = clamp( vec2( ( atG.x / uSize.x ), ( 1.0 - ( atG.y / uSize.y ) ) ), vec2( 0.0005, 0.0005 ), vec2( 0.9995, 0.9995 ) );
  disp = ( uDisp * 0.35 );
  atR = ( ( ( origin + magnified ) + ( refr * vec2( ( disp + 1.0 ) ) ) ) * vec2( uUnit ) );
  uvR = clamp( vec2( ( atR.x / uSize.x ), ( 1.0 - ( atR.y / uSize.y ) ) ), vec2( 0.0005, 0.0005 ), vec2( 0.9995, 0.9995 ) );
  stR = uvR;
  lod = max( ( mix( uBlurC, uBlurE, pow( edge, 1.3 ) ) + uBlurShift ), 0.0 );
  texelR = textureLod( uBack, stR, lod );
  uvGreen = uvG;
  stG = uvGreen;
  texelG = textureLod( uBack, stG, lod );
  atB = ( ( ( origin + magnified ) + ( refr * vec2( ( 1.0 - disp ) ) ) ) * vec2( uUnit ) );
  uvB = clamp( vec2( ( atB.x / uSize.x ), ( 1.0 - ( atB.y / uSize.y ) ) ), vec2( 0.0005, 0.0005 ), vec2( 0.9995, 0.9995 ) );
  stB = uvB;
  texelB = textureLod( uBack, stB, lod );
  glass = vec3( ( texelR.xyz + ( vec3( ( 1.0 - texelR.w ) ) * uSurface ) ).x, ( texelG.xyz + ( vec3( ( 1.0 - texelG.w ) ) * uSurface ) ).y, ( texelB.xyz + ( vec3( ( 1.0 - texelB.w ) ) * uSurface ) ).z );

  // Top reflection
  nx = ( local.x / uHalf.x );
  glass = ( glass * pow( clamp( ( vec3( 1.0 ) - ( vec3( 1.0, 1.0, 0.72 ) * vec3( ( ( ( ( smoothstep( 0.75, -0.05, ( local.y / uHalf.y ) ) * ( ( nx * -0.12 ) + 1.0 ) ) * uTopRefl ) * 0.6 ) + 0.02 ) ) ) ), vec3( 0.0 ), vec3( 1.0 ) ), vec3( 0.45454545454545453 ) ) );

  // Frosted resting state
  glass = mix( glass, mix( uFrostCenter, uFrostEdge, pow( depth, 1.6 ) ), uFrost );

  // Inner shading
  up = clamp( ( - sdfDir.y ), 0.0, 1.0 );
  left = clamp( ( - sdfDir.x ), 0.0, 1.0 );
  right = clamp( sdfDir.x, 0.0, 1.0 );
  down = clamp( sdfDir.y, 0.0, 1.0 );
  glass = ( glass * vec3( pow( clamp( ( 1.0 - ( ( ( smoothstep( ( uBevel * -0.19 ), ( uBevel * -0.024 ), dist ) * ( ( ( up + ( left * 0.6 ) ) + ( right * 0.3 ) ) + ( down * 0.15 ) ) ) * uInner ) * 2.2 ) ), 0.0, 1.0 ), 0.45454545454545453 ) ) );
  glass = ( glass * vec3( pow( clamp( ( 1.0 - ( ( ( smoothstep( ( uBevel * -0.73 ), ( uBevel * -0.13 ), dist ) * left ) * uInner ) * 2.0 ) ), 0.0, 1.0 ), 0.45454545454545453 ) ) );
  glass = ( glass * vec3( pow( clamp( ( 1.0 - ( ( ( exp( ( - pow( abs( ( ( dist + ( uBevel * 0.45 ) ) / ( uBevel * 0.26 ) ) ), 2.0 ) ) ) * ( ( ( ( right * 0.9 ) + ( up * 0.5 ) ) + ( left * 0.4 ) ) + ( down * 0.3 ) ) ) * uInner ) * 1.5 ) ), 0.0, 1.0 ), 0.45454545454545453 ) ) );

  // Rim light + fresnel. With a pointer on the page the rim faces the cursor instead: a bright
  // lit side and a faint cool bounce on the far side, so the highlight drifts a little as the
  // cursor moves. Only lean the fixed studio lighting toward the cursor (0.4): a full swing
  // reads as fake.
  lightCos = dot( sdfDir, uLightDir );
  facing = clamp( lightCos, 0.0, 1.0 );
  rimCol = mix( vec3( 1.0, 1.0, 1.0 ), mix( vec3( 0.82, 0.9, 1.08 ), vec3( 1.2, 0.95, 0.78 ), smoothstep( 0.1, -0.5, nx ) ), ( down * 0.6 ) );
  away = clamp( ( - lightCos ), 0.0, 1.0 );
  lean = ( uLightMix * 0.4 );
  rimCol = mix( rimCol, vec3( 0.12, 0.6, 1.2 ), ( mix( left, away, lean ) * 0.85 ) );
  rimW = max( ( uDevicePx * 1.1 ), 1.0 );
  glass = ( glass + ( rimCol * vec3( ( ( ( smoothstep( ( rimW * 1.6 ), 0.0, abs( ( dist + ( rimW * 1.8 ) ) ) ) * mix( ( ( ( ( pow( right, 2.0 ) * exp( ( - pow( abs( ( local.y / 30.0 ) ), 2.0 ) ) ) ) * 0.9 ) + ( pow( down, 2.0 ) * 0.2 ) ) + ( pow( left, 2.0 ) * 0.55 ) ), ( ( pow( facing, 2.0 ) * 0.9 ) + ( pow( away, 2.0 ) * 0.55 ) ), lean ) ) * uRim ) + ( ( pow( clamp( ( 1.0 - normal.z ), 0.0, 1.0 ), 6.0 ) * mix( right, facing, lean ) ) * 0.02 ) ) ) ) );

  // Caustic
  glass = ( glass + ( vec3( 1.0, 0.92, 0.86 ) * vec3( ( ( smoothstep( 0.72, 0.98, depth ) * down ) * uCaustic ) ) ) );

  // Pointer light (LIGHT in engine.ts): white laid over the glass, strongest under the
  // pointer and falling off evenly to nothing at its radius.
  glass = mix( glass, vec3( 1.0, 1.0, 1.0 ), ( uLight.w * max( ( 1.0 - ( length( ( ( p - uCenter ) - uLight.xy ) ) / max( uLight.z, 0.001 ) ) ), 0.0 ) ) );

  // The edge of the lens, one pixel soft
  aa = max( fwidth( dist ), 0.0001 );
  mask = ( smoothstep( aa, ( - aa ), dist ) * uLensOn );

  // Foreground layer on top (optionally hidden inside the clear lens)
  stFg = vec2( vUv.x, vUv.y );
  stFront = stFg;
  fgTexel = texture( uFront, stFront );
  fg = ( fgTexel * vec4( ( 1.0 - ( ( mask * ( 1.0 - uFrost ) ) * uFgHide ) ) ) );

  // Glass drop shadow (tight + ambient), kept close to the glass and faded at the canvas border
  qNear = ( ( abs( ( local - vec2( 0.0, uShOff ) ) ) - uHalf ) + vec2( uRadius ) );
  qFar = ( ( abs( ( local - vec2( 0.0, ( uShOff * 1.6 ) ) ) ) - uHalf ) + vec2( uRadius ) );
  keep = pow( clamp( ( 1.0 - ( ( clamp( ( ( ( ( ( 1.0 - smoothstep( -6.0, uShSoft, ( ( length( max( qNear, 0.0 ) ) + min( max( qNear.x, qNear.y ), 0.0 ) ) - uRadius ) ) ) * uShOp ) + ( ( 1.0 - smoothstep( -10.0, ( uShSoft * 1.5 ), ( ( length( max( qFar, 0.0 ) ) + min( max( qFar.x, qFar.y ), 0.0 ) ) - uRadius ) ) ) * uShOp ) ) * ( ( smoothstep( -0.1, 0.9, ( local.y / uHalf.y ) ) * 0.92 ) + 0.08 ) ) * smoothstep( -4.0, 14.0, dist ) ), 0.0, 0.85 ) * smoothstep( 0.0, 14.0, min( min( px.x, px.y ), min( ( uSize.x - px.x ), ( uSize.y - px.y ) ) ) ) ) * uLensOn ) ), 0.0, 1.0 ), 0.45454545454545453 );

  // Outside the lens the backdrop under its shadow, inside it the glass, and the foreground over both
  col = ( fg + ( mix( vec4( ( base.xyz * vec3( keep ) ), ( base.w + ( ( 1.0 - base.w ) * ( 1.0 - keep ) ) ) ), vec4( clamp( glass, vec3( 0.0 ), vec3( 1.0 ) ), 1.0 ), mask ) * vec4( ( 1.0 - fg.w ) ) ) );
  outColor = max( vec4( col.xyz, col.w ), 0.0 );
}
`,W=["uSize","uUnit","uCenter","uStretch","uHalf","uRadius","uBevel","uRefract","uShift","uMag","uDisp","uBlurC","uBlurE","uBlurShift","uSurface","uTopRefl","uFrostCenter","uFrostEdge","uFrost","uInner","uLightDir","uLightMix","uDevicePx","uRim","uCaustic","uLight","uLensOn","uFgHide","uShSoft","uShOff","uShOp"];function Y(){const v=document.createElement("canvas");return v.width=2,v.height=2,v}function K(v){const x=v.closest("[data-theme]")?.getAttribute("data-theme");return x?x==="dark"?"dark":"light":document.documentElement.classList.contains("dark")?"dark":"light"}function D(v,x){const[t,R,b]=ee(x);v[0]=t,v[1]=R,v[2]=b}async function ne(){const v=document.createElement("canvas"),x=v.getContext("webgl2",{alpha:!0,premultipliedAlpha:!0,antialias:!1,depth:!1,stencil:!1});if(!x)throw new Error("WebGL2 is not available");const t=x;let R=0,b=0,l,o=new Float32Array(0),T=!1;function U(){const e=(d,m)=>{const s=t.createShader(d);return t.shaderSource(s,m),t.compileShader(s),s},a=e(t.VERTEX_SHADER,re),i=e(t.FRAGMENT_SHADER,ie),r=t.createProgram();if(t.attachShader(r,a),t.attachShader(r,i),t.bindAttribLocation(r,0,"aPos"),t.bindAttribLocation(r,1,"aUv"),t.linkProgram(r),!t.getProgramParameter(r,t.LINK_STATUS)){if(t.isContextLost())return!1;for(const d of[a,i])t.getShaderParameter(d,t.COMPILE_STATUS)||console.warn("[liquid-glass] control shader failed to compile",t.getShaderInfoLog(d));throw new Error("The glass shader did not link")}t.useProgram(r),t.bindBuffer(t.ARRAY_BUFFER,t.createBuffer()),t.bufferData(t.ARRAY_BUFFER,se,t.STATIC_DRAW),t.enableVertexAttribArray(0),t.vertexAttribPointer(0,2,t.FLOAT,!1,16,0),t.enableVertexAttribArray(1),t.vertexAttribPointer(1,2,t.FLOAT,!1,16,8);const u=t.getUniformBlockIndex(r,"Lens");t.uniformBlockBinding(r,u,0);const c=t.getActiveUniforms(r,t.getUniformIndices(r,[...W]),t.UNIFORM_OFFSET);return l=Object.fromEntries(W.map((d,m)=>[d,c[m]/4])),o=new Float32Array(t.getActiveUniformBlockParameter(r,u,t.UNIFORM_BLOCK_DATA_SIZE)/4),t.bindBufferBase(t.UNIFORM_BUFFER,0,t.createBuffer()),t.bufferData(t.UNIFORM_BUFFER,o.byteLength,t.DYNAMIC_DRAW),t.uniform1i(t.getUniformLocation(r,"uBack"),0),t.uniform1i(t.getUniformLocation(r,"uFront"),1),t.disable(t.BLEND),t.disable(t.DEPTH_TEST),t.pixelStorei(t.UNPACK_FLIP_Y_WEBGL,!0),t.pixelStorei(t.UNPACK_PREMULTIPLY_ALPHA_WEBGL,!0),t.pixelStorei(t.UNPACK_COLORSPACE_CONVERSION_WEBGL,t.NONE),!0}T=U();function A(e,a,i,r){return t.activeTexture(t.TEXTURE0+a),e?t.bindTexture(t.TEXTURE_2D,e):(e=t.createTexture(),t.bindTexture(t.TEXTURE_2D,e),t.texParameteri(t.TEXTURE_2D,t.TEXTURE_WRAP_S,t.CLAMP_TO_EDGE),t.texParameteri(t.TEXTURE_2D,t.TEXTURE_WRAP_T,t.CLAMP_TO_EDGE),t.texParameteri(t.TEXTURE_2D,t.TEXTURE_MAG_FILTER,t.LINEAR),t.texParameteri(t.TEXTURE_2D,t.TEXTURE_MIN_FILTER,r?t.LINEAR_MIPMAP_LINEAR:t.LINEAR)),t.texImage2D(t.TEXTURE_2D,0,t.RGBA8,t.RGBA,t.UNSIGNED_BYTE,i),r&&t.generateMipmap(t.TEXTURE_2D),e}const E=new Set,L=window.matchMedia("(prefers-reduced-motion: reduce)");let M=0;const g=()=>{M||(M=requestAnimationFrame(z))};v.addEventListener("webglcontextlost",e=>{e.preventDefault(),T=!1}),v.addEventListener("webglcontextrestored",()=>{for(const e of E)e.bgTex=e.fgTex=null,e.dirty=!0;R=v.width,b=v.height,T=U(),g()});const _=new IntersectionObserver(e=>{for(const a of e)for(const i of E)i.canvas===a.target&&(i.visible=a.isIntersecting,i.visible&&(i.dirty=!0));g()}),O=()=>{E.forEach(e=>e.dirty=!0),g()};new MutationObserver(O).observe(document.documentElement,{attributes:!0,attributeFilter:["data-theme"],subtree:!0}),new MutationObserver(O).observe(document.documentElement,{attributes:!0,attributeFilter:["class"]});function P(e,a){const i=Math.min(window.devicePixelRatio||1,2),r=Math.max(2,Math.round(a.width*i)),u=Math.max(2,Math.round(a.height*i));if(!(r===e.devW&&u===e.devH&&i===e.dpr)){e.devW=r,e.devH=u,e.dpr=i,e.canvas.width=r,e.canvas.height=u;for(const c of[e.bgCanvas,e.fgCanvas])c.width=r,c.height=u}}const f={x:0,y:0,active:!1,moved:!1,mix:0};window.addEventListener("pointermove",e=>{f.x=e.clientX,f.y=e.clientY,f.active=!0,f.moved=!0,g()},{passive:!0}),window.addEventListener("scroll",()=>{f.moved=!0,g()},{passive:!0,capture:!0}),document.documentElement.addEventListener("pointerleave",()=>{f.active=!1,f.moved=!0,g()});for(const e of["pointerdown","pointerup","pointercancel","pointerout"])window.addEventListener(e,g,{passive:!0,capture:!0});const h={x:0,y:0,over:null,id:-1};window.addEventListener("pointermove",e=>{e.pointerId===h.id&&(h.x=e.clientX,h.y=e.clientY,h.over=e.target)},{passive:!0,capture:!0}),window.addEventListener("pointerdown",e=>{e.button!==0||J.has(e)||(h.x=e.clientX,h.y=e.clientY,h.over=e.target,h.id=e.pointerId)},{passive:!0,capture:!0});const q=e=>{if(e.pointerId===h.id){h.id=-1;for(const a of E)a.light.press=!1}};window.addEventListener("pointerup",q,{passive:!0,capture:!0}),window.addEventListener("pointercancel",q,{passive:!0,capture:!0});const I=e=>{if(e.key!==" "&&e.key!=="Enter")return;const a=e.type==="keydown";if(a&&e.repeat)return;const i=document.activeElement;for(const r of E){const u=r.canvas.parentElement,c=a&&!!i&&!!u&&(u.contains(i)||i.contains(u));c&&!r.light.key&&!r.light.press&&(r.light.x=r.light.y=0),r.light.key=c}g()};window.addEventListener("keydown",I,!0),window.addEventListener("keyup",I,!0),window.addEventListener("focusout",()=>{for(const e of E)e.light.key=!1;g()},!0);function V(e,a,i,r){const u=e.light,c=e.u.light;if(e.lensHx>0&&h.id!==-1&&!u.press){const y=e.canvas.getBoundingClientRect(),N=y.left+e.lensX*a.unit,X=y.top+e.lensY*a.unit,F=e.canvas.parentElement;Math.abs(h.x-N)<=e.lensHx*a.unit&&Math.abs(h.y-X)<=e.lensHy*a.unit&&F&&h.over instanceof Node&&F.contains(h.over)&&!F.matches(':disabled, [data-disabled], [aria-disabled="true"]')&&(u.press=!0,u.x=h.x-N,u.y=h.y-X)}const d=u.press||u.key,m=d?w.press:0;let s=!1;r?(u.glow.x=m,u.glow.v=0):s=Z(u.glow,m,d?{omega:2*Math.PI/Math.max(w.rise,.01),zeta:Math.min(1,Math.max(.05,1-w.riseBounce))}:{omega:2*Math.PI/Math.max(w.fade,.01),zeta:1},i);const n=Math.min(1,Math.max(0,u.glow.x)),p=K(e.canvas)==="dark"?w.strengthDark:w.strength,j=Math.min(Math.max(w.sizeMin,w.sizeMax),Math.max(w.sizeMin,w.size*2*Math.max(e.lensHx,e.lensHy)*a.unit)),S=n>0?[u.x/a.unit,u.y/a.unit,j/a.unit,n*Math.min(1,Math.max(0,p))]:[0,0,1,0],G=S[0]!==c[0]||S[1]!==c[1]||S[2]!==c[2]||S[3]!==c[3];if(G)for(let y=0;y<4;y++)c[y]=S[y];return{changed:G,moving:s}}function k(e,a){const i=e.canvas.getBoundingClientRect(),r=f.x-(i.left+e.lensX*a.unit),u=f.y-(i.top+e.lensY*a.unit),c=Math.hypot(r,u)>.5?Math.round(Math.atan2(u,r)*(360/Math.PI)):e.aim,d=a.cursorLight?f.mix:0,m=d===e.u.lightMix&&(d===0||c===e.aim);return c!==e.aim&&(e.aim=c,e.u.lightDir[0]=Math.cos(c*Math.PI/360),e.u.lightDir[1]=Math.sin(c*Math.PI/360)),e.u.lightMix=d,!m}function C(e){if(!T||!e.bgTex||!e.fgTex)return;(R<e.devW||b<e.devH)&&(R=v.width=Math.max(R,e.devW),b=v.height=Math.max(b,e.devH)),t.viewport(0,b-e.devH,e.devW,e.devH),t.activeTexture(t.TEXTURE0),t.bindTexture(t.TEXTURE_2D,e.bgTex),t.activeTexture(t.TEXTURE1),t.bindTexture(t.TEXTURE_2D,e.fgTex);const a=e.u;o.set(a.size,l.uSize),o[l.uUnit]=a.unit,o[l.uDevicePx]=a.devicePx,o[l.uBlurShift]=a.blurShift,o.set(a.center,l.uCenter),o.set(a.half,l.uHalf),o[l.uRadius]=a.radius,o[l.uBevel]=a.bevel,o[l.uRefract]=a.refract,o[l.uMag]=a.mag,o[l.uDisp]=a.disp,o[l.uBlurC]=a.blurC,o[l.uBlurE]=a.blurE,o[l.uFrost]=a.frost,o[l.uRim]=a.rim,o[l.uCaustic]=a.caustic,o[l.uInner]=a.inner,o[l.uTopRefl]=a.topRefl,o[l.uShOp]=a.shOp,o[l.uShSoft]=a.shSoft,o[l.uShOff]=a.shOff,o.set(a.stretch,l.uStretch),o.set(a.shift,l.uShift),o.set(a.frostCenter,l.uFrostCenter),o.set(a.frostEdge,l.uFrostEdge),o.set(a.surface,l.uSurface),o[l.uLensOn]=a.lensOn,o.set(a.lightDir,l.uLightDir),o[l.uLightMix]=a.lightMix,o.set(a.light,l.uLight),o[l.uFgHide]=a.fgHide,t.bufferSubData(t.UNIFORM_BUFFER,0,o),t.drawArrays(t.TRIANGLES,0,6),e.ctx.clearRect(0,0,e.devW,e.devH),e.ctx.drawImage(v,0,0,e.devW,e.devH,0,0,e.devW,e.devH)}function $(e,a){const i=performance.now(),r=e.spec();P(e,r);const u=K(e.canvas),c=Q[u],d=e.bgCanvas.getContext("2d"),m=e.fgCanvas.getContext("2d");for(const p of[d,m])p.setTransform(1,0,0,1,0,0),p.clearRect(0,0,e.devW,e.devH),p.setTransform(e.dpr,0,0,e.dpr,0,0);const s=r.draw(d,m,c,u);T&&(e.bgTex=A(e.bgTex,0,e.bgCanvas,!0),e.fgTex=A(e.fgTex,1,e.fgCanvas,!1));const n=e.u;n.size[0]=e.devW,n.size[1]=e.devH,n.unit=r.unit*e.dpr,n.devicePx=1/(r.unit*e.dpr),n.blurShift=Math.log2(Math.max(r.unit*e.dpr/te,.001)),n.center[0]=s.x,n.center[1]=s.y,n.half[0]=Math.max(s.hx,.5),n.half[1]=Math.max(s.hy,.5),n.radius=Math.max(0,Math.min(s.radius,Math.min(s.hx,s.hy)-.5)),n.bevel=Math.max(s.bevel,1),n.refract=s.refract,n.mag=s.mag,n.disp=s.disp,n.blurC=s.blurCenter,n.blurE=s.blurEdge,n.frost=s.frost,n.rim=s.rim,n.caustic=s.caustic,n.inner=s.inner,n.topRefl=s.topRefl,n.shOp=s.shadowOpacity,n.shSoft=s.shadowSoftness,n.shOff=s.shadowOffset,n.stretch[0]=s.stretchX,n.stretch[1]=s.stretchY,n.shift[0]=s.shiftX,n.shift[1]=0,D(n.frostCenter,s.frostCenter??c.frostCenter),D(n.frostEdge,s.frostEdge??c.frostEdge),(a||!e.surface)&&(e.surface=getComputedStyle(e.canvas).getPropertyValue("--glass-surface").trim()||c.surface),D(n.surface,e.surface.startsWith("#")?e.surface:c.surface),n.lensOn=s.visible===!1?0:1,n.fgHide=r.fgUnderLens??0,e.lensX=s.x,e.lensY=s.y,e.lensHx=s.visible===!1?0:s.hx*s.stretchX,e.lensHy=s.visible===!1?0:s.hy*s.stretchY,k(e,r),C(e),e.renders++,e.renderMs+=performance.now()-i}let B=0;function z(e){M=0;const a=B?Math.min((e-B)/1e3,1/30):1/60;B=e;const i=f.active?1:0,r=f.mix;f.mix=L.matches?i:f.mix+(i-f.mix)*Math.min(1,a*6),Math.abs(f.mix-i)<.002&&(f.mix=i);const u=f.moved||f.mix!==r;f.moved=!1;let c=f.mix!==i;for(const d of E){const m=d.spec(),s=m.step?.(a,L.matches)??!1;if(s&&(c=!0),!d.visible)continue;const n=V(d,m,a,L.matches);if(n.moving&&(c=!0),s||d.dirty||m.alwaysRender){const p=d.dirty;d.dirty=!1,$(d,p),m.alwaysRender&&(c=!0)}else if(u&&d.devW>0){const p=d.spec();(p.cursorLight&&k(d,p)||n.changed)&&C(d)}else n.changed&&d.devW>0&&C(d)}c?M=requestAnimationFrame(z):B=0}return g(),{async createView(e,a){const i={canvas:e,ctx:e.getContext("2d",{willReadFrequently:!1}),spec:a,bgCanvas:Y(),fgCanvas:Y(),bgTex:null,fgTex:null,u:ae(),devW:0,devH:0,dpr:0,dirty:!0,visible:!0,surface:"",lensX:0,lensY:0,aim:9999,lensHx:0,lensHy:0,light:{glow:{x:0,v:0},x:0,y:0,press:!1,key:!1},renders:0,renderMs:0};return E.add(i),_.observe(e),P(i,a()),g(),{invalidate:()=>{i.dirty=!0,g()},stats:()=>({renders:i.renders,ms:i.renderMs}),dispose:()=>{E.delete(i),_.unobserve(e),t.deleteTexture(i.bgTex),t.deleteTexture(i.fgTex)}}}}}let H=null;function le(){return H??(H=ne()),H}export{le as getGlassRuntime};
