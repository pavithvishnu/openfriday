// Friday's holographic orb: one WebGL engine, five behaviours. All geometry is generated here (original artwork).
import * as THREE from 'three';
import { EffectComposer } from 'three/examples/jsm/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/examples/jsm/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/examples/jsm/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/examples/jsm/postprocessing/OutputPass.js';
import { ShaderPass } from 'three/examples/jsm/postprocessing/ShaderPass.js';
import { mergeVertices } from 'three/examples/jsm/utils/BufferGeometryUtils.js';

const AMBER = new THREE.Color('#FF9D32'), GOLD = new THREE.Color('#FFB347'), WARM = new THREE.Color('#FFD18A'), DEEP = new THREE.Color('#E87516');
const BG = new THREE.Color('#050B16');

// ---------- small seeded random + value noise ----------
let seed = 1337;
const rnd = () => { seed = (seed * 16807) % 2147483647; return (seed - 1) / 2147483646; };
function hash3(x, y, z) { const s = Math.sin(x * 127.1 + y * 311.7 + z * 74.7) * 43758.5453; return s - Math.floor(s); }
function noise3(x, y, z) {
  const xi = Math.floor(x), yi = Math.floor(y), zi = Math.floor(z);
  const xf = x - xi, yf = y - yi, zf = z - zi;
  const u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf), w = zf * zf * (3 - 2 * zf);
  let r = 0;
  for (let dx = 0; dx < 2; dx++) for (let dy = 0; dy < 2; dy++) for (let dz = 0; dz < 2; dz++) {
    const h = hash3(xi + dx, yi + dy, zi + dz);
    r += h * (dx ? u : 1 - u) * (dy ? v : 1 - v) * (dz ? w : 1 - w);
  }
  return r * 2 - 1;
}

// ---------- shared uniforms ----------
const U = {
  uTime: { value: 0 }, uClock: { value: 0 }, uGlow: { value: 0.8 }, uEnergy: { value: 0.2 },
  uMic: { value: 0 }, uOut: { value: 0 }, uErr: { value: 0 }, uAttract: { value: 0 }, uSwirl: { value: 0 },
  uFlow: { value: 0 }, uDensity: { value: 0.5 }, uPx: { value: 1 },
  cAmber: { value: AMBER }, cGold: { value: GOLD }, cWarm: { value: WARM }, cDeep: { value: DEEP },
};

const COMMON = /* glsl */`
uniform float uTime, uClock, uGlow, uEnergy, uMic, uOut, uErr, uAttract, uSwirl, uFlow, uDensity, uPx;
uniform vec3 cAmber, cGold, cWarm, cDeep;
float hash(float n){ return fract(sin(n) * 43758.5453); }
vec3 palette(float k){ // 0 deep → amber → gold → warm white
  vec3 c = mix(cDeep, cAmber, smoothstep(0.0, 0.35, k));
  c = mix(c, cGold, smoothstep(0.35, 0.65, k));
  c = mix(c, cWarm, smoothstep(0.65, 0.9, k));
  return mix(c, vec3(1.0, 0.97, 0.9), smoothstep(0.9, 1.0, k));
}
vec3 degrade(vec3 c){ // error: dimmer, browner
  float l = dot(c, vec3(0.3, 0.5, 0.2));
  return mix(c, vec3(l * 0.9, l * 0.55, l * 0.3), uErr * 0.6);
}`;

const add = { transparent: true, depthWrite: false, blending: THREE.AdditiveBlending };

// Lines with depth fade, per-edge brightness and pulses running along each edge.
function lineMaterial({ tone = 0.5, alpha = 0.5, pulse = 0.0, wobble = 0.0, breakable = 0.0 }) {
  return new THREE.ShaderMaterial({
    ...add, uniforms: { ...U, uTone: { value: tone }, uAlpha: { value: alpha }, uPulse: { value: pulse }, uWob: { value: wobble }, uBreak: { value: breakable } },
    vertexShader: COMMON + `
      uniform float uWob;
      attribute float aT; attribute float aSeed;
      varying float vT, vSeed, vDepth;
      void main(){
        vec3 p = position;
        float r = length(p);
        p *= 1.0 + uWob * (0.5 * uOut + 0.35 * uMic) * sin(p.y * 7.0 + uClock * 9.0 + aSeed * 2.0)
               + uWob * 0.015 * sin(uClock * 1.3 + aSeed * 6.0);
        vec4 mv = modelViewMatrix * vec4(p, 1.0);
        vDepth = clamp(1.0 - (-mv.z - (length(cameraPosition) - 1.8)) / 3.6, 0.05, 1.0);
        vT = aT; vSeed = aSeed;
        gl_Position = projectionMatrix * mv;
      }`,
    fragmentShader: COMMON + `
      uniform float uTone, uAlpha, uPulse, uBreak;
      varying float vT, vSeed, vDepth;
      void main(){
        if (uBreak > 0.0 && vSeed < uErr * uBreak) discard;
        float lit = 0.55 + 0.45 * hash(vSeed * 91.0);
        float head = fract(uTime * (0.25 + hash(vSeed * 13.0) * 0.5) + vSeed * 7.0);
        float pulse = uPulse * smoothstep(0.12, 0.0, abs(vT - head)) * step(0.6, hash(vSeed * 37.0));
        float flick = 1.0 - uErr * 0.5 * step(0.7, hash(floor(uClock * 9.0) + vSeed * 17.0));
        vec3 col = degrade(palette(uTone + pulse * 0.5));
        float a = uAlpha * lit * vDepth * vDepth * uGlow * flick + pulse * 1.2 * uGlow;
        gl_FragColor = vec4(col * a, 1.0);
      }`,
  });
}

function pointMaterial({ tone = 0.8, size = 3, alpha = 0.9, twinkle = 1 }) {
  return new THREE.ShaderMaterial({
    ...add, uniforms: { ...U, uTone: { value: tone }, uSize: { value: size }, uAlpha: { value: alpha }, uTw: { value: twinkle } },
    vertexShader: COMMON + `
      uniform float uSize, uTw;
      attribute float aSeed;
      varying float vA, vDepth;
      void main(){
        vec3 p = position * (1.0 + 0.4 * uOut * 0.12 * sin(position.y * 7.0 + uClock * 9.0));
        vec4 mv = modelViewMatrix * vec4(p, 1.0);
        vDepth = clamp(1.0 - (-mv.z - (length(cameraPosition) - 1.8)) / 3.6, 0.08, 1.0);
        float s = sin(uClock * (1.5 + aSeed * 3.0) + aSeed * 40.0) * sin(uTime * 0.9 + aSeed * 11.0);
        vA = mix(1.0, 0.35 + 1.6 * max(s, 0.0), uTw);
        gl_PointSize = uSize * uPx * (0.6 + vDepth) * (0.7 + 0.8 * max(s, 0.0) * uTw);
        gl_Position = projectionMatrix * mv;
      }`,
    fragmentShader: COMMON + `
      uniform float uTone, uAlpha;
      varying float vA, vDepth;
      void main(){
        float d = length(gl_PointCoord - 0.5);
        float a = smoothstep(0.5, 0.0, d); a *= a;
        gl_FragColor = vec4(degrade(palette(uTone)) * a * uAlpha * vA * vDepth * uGlow, 1.0);
      }`,
  });
}

// Builds LineSegments from a list of [a,b] point pairs; each segment gets a seed and 0..1 along itself.
function segments(pairs, mat) {
  const pos = new Float32Array(pairs.length * 6), t = new Float32Array(pairs.length * 2), s = new Float32Array(pairs.length * 2);
  pairs.forEach(([a, b], i) => {
    pos.set([a.x, a.y, a.z, b.x, b.y, b.z], i * 6);
    t[i * 2] = 0; t[i * 2 + 1] = 1;
    const sd = rnd(); s[i * 2] = sd; s[i * 2 + 1] = sd;
  });
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  g.setAttribute('aT', new THREE.BufferAttribute(t, 1));
  g.setAttribute('aSeed', new THREE.BufferAttribute(s, 1));
  return new THREE.LineSegments(g, mat);
}
function points(list, mat) {
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.BufferAttribute(new Float32Array(list.flatMap(p => [p.x, p.y, p.z])), 3));
  g.setAttribute('aSeed', new THREE.BufferAttribute(new Float32Array(list.map(() => rnd())), 1));
  return new THREE.Points(g, mat);
}

// A lumpy geodesic network: unique vertices + edges of a subdivided icosahedron, pushed in and out by noise.
function network(radius, detail, lump, keep = 1) {
  let g = new THREE.IcosahedronGeometry(1, detail);
  g.deleteAttribute('normal'); g.deleteAttribute('uv');
  g = mergeVertices(g, 1e-4);
  const p = g.attributes.position, idx = g.index.array;
  const verts = [];
  for (let i = 0; i < p.count; i++) {
    const v = new THREE.Vector3().fromBufferAttribute(p, i);
    const n = noise3(v.x * 2.1 + 3, v.y * 2.1, v.z * 2.1) * 0.7 + noise3(v.x * 5, v.y * 5, v.z * 5 + 9) * 0.3;
    verts.push(v.multiplyScalar(radius * (1 + lump * n)));
  }
  const seen = new Set(), pairs = [];
  for (let f = 0; f < idx.length; f += 3) for (let k = 0; k < 3; k++) {
    const a = idx[f + k], b = idx[f + (k + 1) % 3], key = a < b ? a * 100000 + b : b * 100000 + a;
    if (seen.has(key)) continue; seen.add(key);
    if (rnd() < keep) pairs.push([verts[a], verts[b]]);
  }
  return { verts, pairs };
}

function polyEdges(geo) {
  const e = new THREE.EdgesGeometry(geo, 1), p = e.attributes.position, pairs = [];
  for (let i = 0; i < p.count; i += 2) pairs.push([new THREE.Vector3().fromBufferAttribute(p, i), new THREE.Vector3().fromBufferAttribute(p, i + 1)]);
  return pairs;
}

export function createOrb(canvas, opts = {}) {
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: false, alpha: false, powerPreference: 'high-performance' });
  let pxRatio = Math.min(window.devicePixelRatio || 1, opts.maxPx || 1.75);
  renderer.setPixelRatio(pxRatio);
  renderer.setClearColor(0x000000, 1);
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 0.95;
  const scene = new THREE.Scene();
  const camera = new THREE.PerspectiveCamera(34, 1, 0.1, 50);
  const root = new THREE.Group(); scene.add(root);

  // 1. Haze and core
  const billboard = (size, frag) => {
    const m = new THREE.Mesh(new THREE.PlaneGeometry(size, size), new THREE.ShaderMaterial({
      ...add, uniforms: U,
      vertexShader: `varying vec2 vUv; void main(){ vUv = uv * 2.0 - 1.0;
        vec4 mv = modelViewMatrix * vec4(0.0, 0.0, 0.0, 1.0); mv.xy += position.xy;
        gl_Position = projectionMatrix * mv; }`,
      fragmentShader: COMMON + frag,
    }));
    m.frustumCulled = false; return m;
  };
  const haze = billboard(7.0, `varying vec2 vUv; void main(){
      float d = length(vUv);
      float a = exp(-d * d * 7.0) * 0.55 + exp(-d * 3.0) * 0.12;
      gl_FragColor = vec4(degrade(mix(cDeep, cAmber, 0.3)) * a * (0.12 + 0.15 * uEnergy) * uGlow, 1.0); }`);
  scene.add(haze);
  const core = billboard(1.6, `varying vec2 vUv;
      float n2(vec2 p){ return sin(p.x) * sin(p.y); }
      void main(){
        float d = length(vUv);
        float ang = atan(vUv.y, vUv.x);
        float sw = uClock * 0.6 + uTime * 0.8;
        float plasma = 0.5 + 0.5 * n2(vec2(ang * 3.0 + sw, d * 14.0 - uClock * 3.0)) * n2(vec2(ang * 5.0 - sw * 1.3, d * 9.0 + uTime));
        float e = 0.55 + min(uEnergy, 0.9) * 0.6;
        float radius = 0.28 * e;
        float body = smoothstep(radius, 0.0, d);
        float halo = exp(-d * (5.5 - uEnergy * 2.0)) * 0.7;
        float rays = pow(max(0.0, sin(ang * 12.0 + sw * 2.0)), 18.0) * exp(-d * 4.0) * (0.25 + uEnergy * 0.8);
        float k = clamp(body * (0.75 + 0.35 * plasma) + halo * 0.55 + rays, 0.0, 1.0);
        // Kept below white-out: the core reads as warm gold even while Friday listens or speaks.
        vec3 col = palette(k * 0.85) * (body * (0.85 + 0.5 * plasma) + halo * (0.55 + 0.3 * plasma) + rays * 0.7);
        col *= (1.0 - smoothstep(0.85, 1.0, d));
        gl_FragColor = vec4(degrade(col) * uGlow, 1.0);
      }`);
  scene.add(core);

  // Core shell: a small noisy sphere, seen through its glowing edges
  const shellMat = new THREE.ShaderMaterial({
    ...add, uniforms: U,
    vertexShader: COMMON + `varying float vF; void main(){
      vec3 n = normalize(position);
      float wob = sin(n.x * 9.0 + uClock * 3.0) * sin(n.y * 8.0 - uClock * 2.0) * sin(n.z * 7.0 + uTime * 2.0);
      vec3 p = position * (1.0 + 0.12 * wob * (0.3 + uEnergy) );
      vec4 mv = modelViewMatrix * vec4(p, 1.0);
      vF = pow(1.0 - abs(dot(normalize(normalMatrix * n), normalize(-mv.xyz))), 2.5);
      gl_Position = projectionMatrix * mv; }`,
    fragmentShader: COMMON + `varying float vF; void main(){ gl_FragColor = vec4(degrade(palette(0.55 + vF * 0.4)) * vF * 0.9 * uGlow, 1.0); }`,
  });
  const coreShell = new THREE.Mesh(new THREE.IcosahedronGeometry(0.2, 4), shellMat);
  root.add(coreShell);

  // 2. Inner nested polyhedra, each on its own axis
  const inner = [];
  const innerDefs = [
    [new THREE.IcosahedronGeometry(0.34, 0), 0.75, [0.3, 1, 0.2], 0.9],
    [new THREE.DodecahedronGeometry(0.46, 0), 0.6, [1, 0.2, 0.4], -0.6],
    [new THREE.OctahedronGeometry(0.58, 0), 0.5, [0.2, 0.5, 1], 0.45],
    [new THREE.IcosahedronGeometry(0.66, 1), 0.35, [0.7, 0.7, 0.1], -0.3],
  ];
  for (const [geo, tone, axis, speed] of innerDefs) {
    const pairs = polyEdges(geo);
    const grp = new THREE.Group();
    grp.add(segments(pairs, lineMaterial({ tone, alpha: 0.75, pulse: 0.8 })));
    const vs = []; const p = geo.attributes.position;
    const uniq = new Map();
    for (let i = 0; i < p.count; i++) { const v = new THREE.Vector3().fromBufferAttribute(p, i); uniq.set(v.toArray().map(x => x.toFixed(3)).join(), v); }
    grp.add(points([...uniq.values()], pointMaterial({ tone: 0.85, size: 5, alpha: 1 })));
    // spokes from the core to each corner
    grp.add(segments([...uniq.values()].filter(() => rnd() < 0.5).map(v => [new THREE.Vector3(), v]), lineMaterial({ tone: 0.3, alpha: 0.25, pulse: 1.2 })));
    grp.userData = { axis: new THREE.Vector3(...axis).normalize(), speed };
    inner.push(grp); root.add(grp);
  }

  // 3. Middle network (dense, lumpy) and an outer sparse network turning the other way
  const mid = network(1.0, 7, 0.09);
  const midGroup = new THREE.Group();
  midGroup.add(segments(mid.pairs, lineMaterial({ tone: 0.5, alpha: 0.42, pulse: 1.0, wobble: 1.0, breakable: 0.35 })));
  midGroup.add(points(mid.verts, pointMaterial({ tone: 0.85, size: 3.2, alpha: 1 })));
  root.add(midGroup);
  const outer = network(1.22, 2, 0.14, 0.75);
  const outerGroup = new THREE.Group();
  outerGroup.add(segments(outer.pairs, lineMaterial({ tone: 0.35, alpha: 0.28, pulse: 0.8, wobble: 0.6, breakable: 0.5 })));
  outerGroup.add(points(outer.verts, pointMaterial({ tone: 0.9, size: 4.5, alpha: 0.9 })));
  root.add(outerGroup);
  // Bridges between the two networks
  const bridges = [];
  for (let i = 0; i < 90; i++) {
    const a = mid.verts[Math.floor(rnd() * mid.verts.length)];
    let best = null, bd = 9;
    for (const b of outer.verts) { const d = a.distanceTo(b); if (d < bd) { bd = d; best = b; } }
    bridges.push([a, best]);
  }
  outerGroup.add(segments(bridges, lineMaterial({ tone: 0.25, alpha: 0.22, pulse: 1.4 })));

  // 4. Live connections between floating nodes (rebuilt each frame)
  const PLEX = 340, MAXL = 2600;
  const plex = Array.from({ length: PLEX }, () => {
    const v = new THREE.Vector3(rnd() * 2 - 1, rnd() * 2 - 1, rnd() * 2 - 1).normalize();
    return { dir: v, r: 0.55 + rnd() * 0.95, sp: 0.2 + rnd() * 0.6, ph: rnd() * 6.28, ax: new THREE.Vector3(rnd() - 0.5, 1, rnd() - 0.5).normalize(), p: new THREE.Vector3() };
  });
  const plexPos = new Float32Array(MAXL * 6), plexT = new Float32Array(MAXL * 2), plexS = new Float32Array(MAXL * 2);
  for (let i = 0; i < MAXL; i++) { plexT[i * 2 + 1] = 1; }
  const plexGeo = new THREE.BufferGeometry();
  plexGeo.setAttribute('position', new THREE.BufferAttribute(plexPos, 3).setUsage(THREE.DynamicDrawUsage));
  plexGeo.setAttribute('aT', new THREE.BufferAttribute(plexT, 1));
  plexGeo.setAttribute('aSeed', new THREE.BufferAttribute(plexS, 1).setUsage(THREE.DynamicDrawUsage));
  const plexLines = new THREE.LineSegments(plexGeo, lineMaterial({ tone: 0.55, alpha: 0.5, pulse: 0.0 }));
  plexLines.frustumCulled = false;
  const plexPtsGeo = new THREE.BufferGeometry();
  const plexPtsPos = new Float32Array(PLEX * 3);
  plexPtsGeo.setAttribute('position', new THREE.BufferAttribute(plexPtsPos, 3).setUsage(THREE.DynamicDrawUsage));
  plexPtsGeo.setAttribute('aSeed', new THREE.BufferAttribute(new Float32Array(PLEX).map(() => rnd()), 1));
  const plexPts = new THREE.Points(plexPtsGeo, pointMaterial({ tone: 0.95, size: 4, alpha: 1 }));
  plexPts.frustumCulled = false;
  root.add(plexLines, plexPts);

  // 5. Orbital structures
  const rings = [];
  const ringGroup = (radius, tilt, roll, speed, build) => {
    const g = new THREE.Group();
    const holder = new THREE.Group(); holder.rotation.set(tilt, 0, roll); holder.add(g);
    build(g, radius);
    g.userData.speed = speed; holder.userData = { tilt, roll, ph: rnd() * 6.28 };
    rings.push({ holder, g }); scene.add(holder);
  };
  const circ = (r, a) => new THREE.Vector3(Math.cos(a) * r, Math.sin(a) * r, 0);
  const ticks = (g, r) => {
    const pairs = [];
    for (let i = 0; i < 180; i++) { const a = i / 180 * Math.PI * 2, l = i % 15 === 0 ? 0.08 : i % 5 === 0 ? 0.045 : 0.022; pairs.push([circ(r, a), circ(r - l, a)]); }
    g.add(segments(pairs, lineMaterial({ tone: 0.6, alpha: 0.55 })));
  };
  const glyphs = (g, r) => {
    const pairs = []; let a = 0;
    while (a < Math.PI * 2) {
      const len = 0.03 + rnd() * 0.35, gap = 0.02 + rnd() * 0.12, steps = Math.max(2, Math.floor(len * 40));
      const rr = r + (rnd() < 0.3 ? 0.03 : 0);
      for (let k = 0; k < steps; k++) pairs.push([circ(rr, a + len * k / steps), circ(rr, a + len * (k + 1) / steps)]);
      if (rnd() < 0.4) pairs.push([circ(r - 0.04, a), circ(r + 0.04, a)]);
      a += len + gap;
    }
    g.add(segments(pairs, lineMaterial({ tone: 0.5, alpha: 0.7, pulse: 0.6 })));
  };
  const dust = (g, r) => {
    const pts = [];
    for (let i = 0; i < 700; i++) { const a = rnd() * Math.PI * 2, j = (rnd() - 0.5) * 0.09; pts.push(new THREE.Vector3(Math.cos(a) * (r + j), Math.sin(a) * (r + j), (rnd() - 0.5) * 0.05)); }
    g.add(points(pts, pointMaterial({ tone: 0.65, size: 2.0, alpha: 0.45 })));
  };
  const comet = (g, r) => {
    const N = 240, pos = new Float32Array(N * 6), t = new Float32Array(N * 2), s = new Float32Array(N * 2);
    for (let i = 0; i < N; i++) {
      const a = circ(r, i / N * Math.PI * 2), b = circ(r, (i + 1) / N * Math.PI * 2);
      pos.set([a.x, a.y, a.z, b.x, b.y, b.z], i * 6); t[i * 2] = i / N; t[i * 2 + 1] = (i + 1) / N;
    }
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    geo.setAttribute('aT', new THREE.BufferAttribute(t, 1));
    geo.setAttribute('aSeed', new THREE.BufferAttribute(s, 1));
    const mat = new THREE.ShaderMaterial({
      ...add, uniforms: { ...U, uOff: { value: rnd() } },
      vertexShader: COMMON + `attribute float aT; varying float vT, vDepth; void main(){ vT = aT; vec4 mv = modelViewMatrix * vec4(position, 1.0);
        vDepth = clamp(1.0 - (-mv.z - (length(cameraPosition) - 1.8)) / 3.6, 0.1, 1.0); gl_Position = projectionMatrix * mv; }`,
      fragmentShader: COMMON + `uniform float uOff; varying float vT, vDepth; void main(){
        float h = fract(vT - uTime * 0.18 - uOff); float h2 = fract(vT - uTime * 0.18 - uOff - 0.5);
        float a = pow(h, 10.0) * 1.6 + pow(h2, 14.0) * 0.8 + 0.08;
        gl_FragColor = vec4(degrade(palette(0.45 + 0.55 * pow(h, 10.0))) * a * vDepth * uGlow, 1.0); }`,
    });
    g.add(new THREE.LineSegments(geo, mat));
  };
  const dashed = (g, r) => {
    const pairs = [];
    for (let i = 0; i < 96; i++) { if (i % 3 === 2) continue; const a = i / 96 * Math.PI * 2; pairs.push([circ(r, a), circ(r, a + Math.PI * 2 / 96)]); }
    g.add(segments(pairs, lineMaterial({ tone: 0.4, alpha: 0.5, pulse: 0.5 })));
  };
  ringGroup(1.38, 1.25, 0.3, 0.22, (g, r) => { glyphs(g, r); comet(g, r - 0.02); });
  ringGroup(1.48, 1.62, -0.5, -0.15, (g, r) => { ticks(g, r); });
  ringGroup(1.56, 0.95, 1.2, 0.12, (g, r) => { dust(g, r); comet(g, r); });
  ringGroup(1.30, 1.9, 2.1, -0.3, (g, r) => { dashed(g, r); });
  ringGroup(1.66, 1.45, -1.3, 0.08, (g, r) => { glyphs(g, r); });
  ringGroup(1.75, 1.1, 0.9, -0.06, (g, r) => { dust(g, r); });
  ringGroup(1.20, 0.55, -0.2, 0.35, (g, r) => { comet(g, r); ticks(g, r); });

  // 5b. Working: two bright rings that spin fast on crossing axes, like a gyroscope (only visible while a tool or app task runs)
  const gyro = [];
  for (let k = 0; k < 2; k++) {
    const holder = new THREE.Group(); const g = new THREE.Group(); holder.add(g);
    const r = 1.08 + k * 0.1;
    const pairs = [];
    for (const dr of [-0.008, 0, 0.008]) for (let i = 0; i < 160; i++) { if (i % 20 > 15) continue; const a = i / 160 * Math.PI * 2, b = (i + 1) / 160 * Math.PI * 2; pairs.push([circ(r + dr, a), circ(r + dr, b)]); }
    for (let i = 0; i < 8; i++) { const a = i / 8 * Math.PI * 2; pairs.push([circ(r - 0.05, a), circ(r + 0.05, a)]); }
    const mat = lineMaterial({ tone: 0.97, alpha: 0.0, pulse: 0.0 });
    g.add(segments(pairs, mat));
    holder.rotation.set(k ? 1.1 : 0.4, k ? 0.6 : -0.3, 0);
    gyro.push({ holder, g, mat, k }); scene.add(holder);
  }

  // 6. Particle cloud on the GPU
  const NP = opts.particles || 3200;
  const pDir = new Float32Array(NP * 3), pRad = new Float32Array(NP), pSeed = new Float32Array(NP);
  for (let i = 0; i < NP; i++) {
    const v = new THREE.Vector3(rnd() * 2 - 1, rnd() * 2 - 1, rnd() * 2 - 1).normalize();
    pDir.set([v.x, v.y, v.z], i * 3);
    pRad[i] = 0.25 + Math.pow(rnd(), 0.7) * 2.1; pSeed[i] = rnd();
  }
  const cloudGeo = new THREE.BufferGeometry();
  cloudGeo.setAttribute('position', new THREE.BufferAttribute(pDir, 3));
  cloudGeo.setAttribute('aRad', new THREE.BufferAttribute(pRad, 1));
  cloudGeo.setAttribute('aSeed', new THREE.BufferAttribute(pSeed, 1));
  const cloud = new THREE.Points(cloudGeo, new THREE.ShaderMaterial({
    ...add, uniforms: U,
    vertexShader: COMMON + `
      attribute float aRad; attribute float aSeed;
      varying float vA, vK;
      mat3 rotY(float a){ float c = cos(a), s = sin(a); return mat3(c, 0., -s, 0., 1., 0., s, 0., c); }
      mat3 rotX(float a){ float c = cos(a), s = sin(a); return mat3(1., 0., 0., 0., c, s, 0., -s, c); }
      void main(){
        // drift: each particle orbits slowly; thinking makes them circulate fast
        float sp = (0.05 + aSeed * 0.12) + uSwirl * (0.6 + aSeed * 0.9) / max(aRad, 0.4);
        vec3 d = rotY(uTime * sp + aSeed * 6.28) * rotX(sin(uClock * 0.1 + aSeed * 9.0) * 0.4 + uSwirl * uTime * 0.2 * (aSeed - 0.5)) * position;
        // listening: a continuous fall toward the core
        float f = fract(aSeed * 7.31 - uFlow * (0.18 + aSeed * 0.2));
        float r = mix(aRad, 0.18 + f * 2.2, uAttract);
        float edge = mix(1.0, smoothstep(0.0, 0.12, f) * smoothstep(1.0, 0.8, f), uAttract);
        // speaking: rings of energy roll outward with the voice
        r += uOut * 0.22 * sin(aRad * 9.0 - uClock * 11.0) + uMic * 0.05 * sin(aSeed * 50.0 + uClock * 20.0);
        r *= 1.0 + 0.03 * sin(uClock * 0.8 + aSeed * 30.0);
        vec3 p = d * r;
        vec4 mv = modelViewMatrix * vec4(p, 1.0);
        float depth = clamp(1.0 - (-mv.z - (length(cameraPosition) - 2.4)) / 4.8, 0.05, 1.0);
        float on = step(aSeed, uDensity);
        float tw = 0.5 + 0.5 * sin(uClock * (2.0 + aSeed * 5.0) + aSeed * 90.0);
        vA = on * edge * depth * (0.2 + 0.6 * tw) * smoothstep(2.6, 1.2, r) * (0.45 + uEnergy * 0.4) * smoothstep(0.2, 0.7, r);
        vK = 0.5 + 0.5 * aSeed * tw;
        gl_PointSize = (1.2 + 2.6 * aSeed * aSeed + tw) * uPx * (0.5 + depth);
        gl_Position = projectionMatrix * mv;
      }`,
    fragmentShader: COMMON + `varying float vA, vK; void main(){
      float d = length(gl_PointCoord - 0.5); float a = smoothstep(0.5, 0.0, d);
      gl_FragColor = vec4(degrade(palette(vK)) * a * vA * uGlow, 1.0); }`,
  }));
  cloud.frustumCulled = false;
  scene.add(cloud);

  // 7. Electric arcs from the core into the network
  const ARCS = 8, ASEG = 14;
  const arcPos = new Float32Array(ARCS * ASEG * 6), arcT = new Float32Array(ARCS * ASEG * 2), arcS = new Float32Array(ARCS * ASEG * 2);
  const arcGeo = new THREE.BufferGeometry();
  arcGeo.setAttribute('position', new THREE.BufferAttribute(arcPos, 3).setUsage(THREE.DynamicDrawUsage));
  arcGeo.setAttribute('aT', new THREE.BufferAttribute(arcT, 1));
  arcGeo.setAttribute('aSeed', new THREE.BufferAttribute(arcS, 1));
  const arcMat = new THREE.ShaderMaterial({
    ...add, uniforms: { ...U, uLife: { value: new Float32Array(ARCS) } },
    vertexShader: COMMON + `attribute float aT; attribute float aSeed; varying float vA; varying float vT;
      uniform float uLife[${ARCS}];
      void main(){ vA = uLife[int(aSeed + 0.5)]; vT = aT; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
    fragmentShader: COMMON + `varying float vA; varying float vT; void main(){
      gl_FragColor = vec4(degrade(palette(0.75 + 0.25 * vA)) * vA * (1.4 - vT * 0.6) * uGlow, 1.0); }`,
  });
  const arcLines = new THREE.LineSegments(arcGeo, arcMat); arcLines.frustumCulled = false;
  root.add(arcLines);
  const arcs = Array.from({ length: ARCS }, (_, i) => ({ life: 0, target: new THREE.Vector3(), i }));
  for (let a = 0; a < ARCS; a++) for (let s = 0; s < ASEG * 2; s++) arcS[a * ASEG * 2 + s] = a;
  let arcDue = 0.5;

  // ---------- post: bloom ----------
  const composer = new EffectComposer(renderer);
  composer.addPass(new RenderPass(scene, camera));
  const bloom = new UnrealBloomPass(new THREE.Vector2(256, 256), 0.6, 0.3, 0.4);
  composer.addPass(bloom);
  composer.addPass(new OutputPass());
  // Background goes in last so it never blooms
  composer.addPass(new ShaderPass({
    uniforms: { tDiffuse: { value: null }, bg: { value: new THREE.Vector3(5 / 255, 11 / 255, 22 / 255) } },
    vertexShader: `varying vec2 vUv; void main(){ vUv = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
    fragmentShader: `uniform sampler2D tDiffuse; uniform vec3 bg; varying vec2 vUv; void main(){
      vec4 c = texture2D(tDiffuse, vUv); float l = clamp(max(c.r, max(c.g, c.b)), 0.0, 1.0);
      gl_FragColor = vec4(c.rgb + bg * (1.0 - l), 1.0); }`,
  }));

  // ---------- state ----------
  const TARGETS = {
    idle: { speed: 0.35, glow: 0.6, energy: 0.22, density: 0.5, attract: 0, swirl: 0, err: 0, bloom: 0.6, arcs: 0.35, spin: 0 },
    listening: { speed: 0.6, glow: 0.63, energy: 0.32, density: 0.85, attract: 1, swirl: 0.08, err: 0, bloom: 0.48, arcs: 0.9, spin: 0 },
    thinking: { speed: 1.7, glow: 0.66, energy: 0.6, density: 1, attract: 0, swirl: 1, err: 0, bloom: 0.58, arcs: 4, spin: 0 },
    working: { speed: 1.1, glow: 0.64, energy: 0.48, density: 0.9, attract: 0, swirl: 0.45, err: 0, bloom: 0.55, arcs: 2.2, spin: 1 },
    speaking: { speed: 0.75, glow: 0.63, energy: 0.34, density: 0.85, attract: 0, swirl: 0.15, err: 0, bloom: 0.5, arcs: 1.2, spin: 0 },
    error: { speed: 0.12, glow: 0.34, energy: 0.08, density: 0.3, attract: 0, swirl: 0, err: 1, bloom: 0.45, arcs: 0.08, spin: 0 },
  };
  const cur = { ...TARGETS.idle };
  let state = 'idle', micIn = 0, outIn = 0, mic = 0, out = 0;
  let time = 0, clock = 0, flow = 0;

  // frame.fy: where the orb's centre sits (fraction of the height); frame.frac: orb width as a fraction of the view width
  const frame = { fy: 0.5, frac: 1, w: 1, h: 1, dist: 10 };
  function resize(w, h) {
    frame.w = w; frame.h = h;
    renderer.setSize(w, h, false);
    composer.setSize(w, h);
    bloom.resolution.set(w * pxRatio / 2, h * pxRatio / 2);
    camera.aspect = w / h;
    const R = opts.fitRadius || 1.95;
    frame.dist = R / Math.tan(THREE.MathUtils.degToRad(camera.fov / 2)) / Math.min(camera.aspect, 1) / Math.max(0.2, frame.frac);
    camera.position.set(0, 0, frame.dist);
    camera.setViewOffset(w, h, 0, (0.5 - frame.fy) * h, w, h);
    camera.updateProjectionMatrix();
    U.uPx.value = pxRatio;
  }
  function setFrame(fy, frac) {
    if (!(fy > 0) || !(frac > 0)) return;
    if (Math.abs(fy - frame.fy) < 0.002 && Math.abs(frac - frame.frac) < 0.002) return;
    frame.fy = fy; frame.frac = frac; resize(frame.w, frame.h);
  }

  const tmp = new THREE.Vector3(), q = new THREE.Quaternion();
  function step(dt) {
    dt = Math.min(Math.max(dt, 0), 0.05);
    const T = TARGETS[state] || TARGETS.idle, k = 1 - Math.exp(-dt * 2.6);
    for (const key in T) cur[key] += (T[key] - cur[key]) * k;
    mic += (micIn - mic) * (micIn > mic ? 0.45 : 0.12);
    out += (outIn - out) * (outIn > out ? 0.5 : 0.15);
    const breath = 0.5 + 0.5 * Math.sin(clock * 1.4);
    clock += dt; time += dt * cur.speed; flow += dt * cur.attract * (0.35 + mic * 1.8);
    U.uTime.value = time; U.uClock.value = clock; U.uFlow.value = flow;
    U.uGlow.value = cur.glow * (1 + 0.05 * mic + 0.07 * out) * (1 - cur.err * 0.15 * (Math.random() < 0.08 ? 1 : 0));
    U.uEnergy.value = cur.energy + 0.1 * breath * (1 - cur.err) + mic * 0.3 * (state === 'listening' ? 1 : 0) + out * 0.4;
    U.uMic.value = mic; U.uOut.value = out; U.uErr.value = cur.err; U.uAttract.value = cur.attract;
    U.uSwirl.value = cur.swirl; U.uDensity.value = Math.min(cur.density, quality.density);
    bloom.strength = cur.bloom * (0.8 + 0.15 * Math.min(U.uEnergy.value, 1));

    // independent rotations
    midGroup.rotation.y = time * 0.32; midGroup.rotation.x = Math.sin(time * 0.11) * 0.35 + 0.25;
    outerGroup.rotation.y = -time * 0.21; outerGroup.rotation.z = time * 0.07;
    inner.forEach((g, i) => g.quaternion.setFromAxisAngle(g.userData.axis, time * g.userData.speed * (1 + 0.3 * i)));
    coreShell.rotation.set(time * 0.7, time * 0.5, 0);
    rings.forEach(({ holder, g }, i) => {
      g.rotation.z = time * g.userData.speed * 2.2 + holder.userData.ph;
      holder.rotation.x = holder.userData.tilt + Math.sin(time * 0.13 + i) * 0.12;
      holder.rotation.y = time * 0.05 * (i % 2 ? 1 : -1);
      holder.rotation.z = holder.userData.roll;
    });
    gyro.forEach(({ holder, g, mat, k }) => {
      g.rotation.z += dt * (2.2 + k * 0.8) * (k ? -1 : 1) * cur.spin;
      holder.rotation.y += dt * 0.6 * cur.spin;
      mat.uniforms.uAlpha.value = 2.2 * cur.spin;
      holder.visible = cur.spin > 0.01;
    });
    root.rotation.y = Math.sin(clock * 0.05) * 0.2;
    camera.position.set(Math.sin(clock * 0.07) * 0.9, Math.sin(clock * 0.053) * 0.6, frame.dist);
    camera.lookAt(0, 0, 0);

    // live connections
    const P = plex, nPlex = Math.floor(PLEX * Math.min(1, 0.55 + cur.density * 0.45));
    for (let i = 0; i < nPlex; i++) {
      const n = P[i];
      tmp.copy(n.dir).applyQuaternion(q.setFromAxisAngle(n.ax, time * n.sp * (1 + cur.swirl * 1.5) + n.ph));
      const r = n.r * (1 + 0.06 * Math.sin(clock * 0.9 + n.ph * 3) + out * 0.1 * Math.sin(n.r * 10 - clock * 10));
      n.p.copy(tmp).multiplyScalar(cur.attract > 0.01 ? r * (1 - cur.attract * 0.25 * (0.5 + mic)) : r);
      plexPtsPos.set([n.p.x, n.p.y, n.p.z], i * 3);
    }
    for (let i = nPlex; i < PLEX; i++) plexPtsPos.set([0, 0, 0], i * 3);
    plexPtsGeo.attributes.position.needsUpdate = true;
    plexPtsGeo.setDrawRange(0, nPlex);
    let L = 0; const max2 = 0.36 * 0.36;
    for (let i = 0; i < nPlex && L < MAXL; i++) for (let j = i + 1; j < nPlex && L < MAXL; j++) {
      const a = P[i].p, b = P[j].p, dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z, d2 = dx * dx + dy * dy + dz * dz;
      if (d2 < max2) { plexPos.set([a.x, a.y, a.z, b.x, b.y, b.z], L * 6); const s = 0.3 + 0.7 * (1 - d2 / max2); plexS[L * 2] = s; plexS[L * 2 + 1] = s; L++; }
    }
    plexGeo.setDrawRange(0, L * 2);
    plexGeo.attributes.position.needsUpdate = true; plexGeo.attributes.aSeed.needsUpdate = true;

    // arcs
    arcDue -= dt * cur.arcs * (1 + mic * 2 + out * 3);
    const lifeArr = arcMat.uniforms.uLife.value;
    for (const a of arcs) { a.life = Math.max(0, a.life - dt * 4.5); lifeArr[a.i] = a.life * (0.7 + 0.3 * Math.random()); }
    if (arcDue <= 0) {
      arcDue = 0.4 + Math.random() * 0.8;
      const a = arcs.find(x => x.life <= 0);
      if (a) { a.life = 1; a.target.copy(mid.verts[Math.floor(Math.random() * mid.verts.length)]).applyEuler(midGroup.rotation); }
    }
    for (const a of arcs) {
      if (a.life <= 0) continue;
      let prev = new THREE.Vector3();
      for (let s = 0; s < ASEG; s++) {
        const f = (s + 1) / ASEG;
        const nxt = a.target.clone().multiplyScalar(f);
        if (s < ASEG - 1) nxt.add(new THREE.Vector3(Math.random() - 0.5, Math.random() - 0.5, Math.random() - 0.5).multiplyScalar(0.11 * Math.sin(f * Math.PI)));
        const o = (a.i * ASEG + s) * 6;
        arcPos.set([prev.x, prev.y, prev.z, nxt.x, nxt.y, nxt.z], o);
        arcT[(a.i * ASEG + s) * 2] = s / ASEG; arcT[(a.i * ASEG + s) * 2 + 1] = f;
        prev = nxt;
      }
    }
    arcGeo.attributes.position.needsUpdate = true; arcGeo.attributes.aT.needsUpdate = true;
  }

  // adaptive quality: keep 60 fps
  const quality = { density: 1, frames: 0, acc: 0 };
  function adapt(ms) {
    quality.frames++; quality.acc += ms;
    if (quality.frames < 90) return;
    const avg = quality.acc / quality.frames; quality.frames = 0; quality.acc = 0;
    if (avg > 19) {
      if (pxRatio > 1.25) { pxRatio -= 0.25; renderer.setPixelRatio(pxRatio); resize(innerWidth, innerHeight); }
      else quality.density = Math.max(0.4, quality.density - 0.15);
    }
  }

  // Some phones can't render to the half-float targets the glow uses; then draw the scene directly (no bloom).
  let direct = false;
  function render() {
    if (direct) { renderer.setClearColor(BG, 1); renderer.render(scene, camera); }
    else composer.render();
  }
  /** Brightness 0..255 of the centre pixel right after a render (the core is there, so it should be bright). */
  function centreBrightness() {
    render();
    const gl = renderer.getContext(), px = new Uint8Array(4);
    const w = gl.drawingBufferWidth, h = gl.drawingBufferHeight;
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    gl.readPixels(Math.floor(w / 2), Math.floor(h * (1 - frame.fy)), 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, px);
    return Math.max(px[0], px[1], px[2]);
  }
  function useDirect() { direct = true; }
  const info = () => ({ w: renderer.domElement.width, h: renderer.domElement.height, direct,
    floatTargets: renderer.extensions.has('EXT_color_buffer_float'), halfTargets: renderer.extensions.has('EXT_color_buffer_half_float') });
  return {
    resize, step, render, adapt, setFrame, centreBrightness, useDirect, info,
    setState(s) { if (TARGETS[s]) state = s; },
    setLevels(m, o) { micIn = Math.max(0, Math.min(1, m || 0)); outIn = Math.max(0, Math.min(1, o || 0)); },
    get state() { return state; },
  };
}
