import { createOrb } from './orb.js';
const canvas = document.getElementById('c');
const params = new URLSearchParams(location.search);
const orb = createOrb(canvas, { particles: +params.get('particles') || 3200 });
const fit = () => orb.resize(innerWidth, innerHeight);
if (params.get('fy')) orb.setFrame(+params.get('fy'), +params.get('frac') || 1);
addEventListener('resize', fit); fit();
window.orb = orb;
if (params.get('state')) orb.setState(params.get('state'));
// Android: the app exposes Friday.levels() -> "state,mic,out"
const bridge = window.Friday;
function poll() {
  if (!bridge) return;
  try { const [s, m, o, fy, frac] = String(bridge.levels()).split(','); orb.setState(s); orb.setLevels(+m, +o); orb.setFrame(+fy, +frac); } catch (e) {}
}
if (params.get('manual')) {
  window.orbFrame = (dt) => { orb.step(dt); orb.render(); };
} else {
  let last = performance.now();
  const loop = (now) => {
    const dt = (now - last) / 1000; last = now;
    poll(); orb.step(dt);
    const t0 = performance.now(); orb.render(); orb.adapt(dt * 1000);
    requestAnimationFrame(loop);
  };
  requestAnimationFrame(loop);
}
