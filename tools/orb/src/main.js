import { createOrb } from './orb.js';
const canvas = document.getElementById('c');
const params = new URLSearchParams(location.search);
const bridge0 = window.Friday;
const fail = (m) => { try { bridge0 && bridge0.failed(String(m)); } catch (e) {} };
window.addEventListener('error', (e) => fail((e.message || 'error') + ' @' + (e.lineno || 0)));
canvas.addEventListener('webglcontextlost', (e) => { e.preventDefault(); fail('webgl context lost'); });
let orb;
try { orb = createOrb(canvas, { particles: +params.get('particles') || 3200 }); }
catch (e) { fail('start: ' + (e && e.message)); throw e; }
// The view can report 0×0 before layout; fall back to the screen size until it has a real size.
const fit = () => {
  const w = innerWidth || document.documentElement.clientWidth || screen.width || 400;
  const h = innerHeight || document.documentElement.clientHeight || screen.height || 800;
  // Size the canvas in CSS pixels too, in case the layout measured 0 before the window had its height.
  canvas.style.width = w + 'px'; canvas.style.height = h + 'px';
  orb.resize(w, h);
};
if (window.ResizeObserver) new ResizeObserver(() => fit()).observe(document.documentElement);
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
  let last = performance.now(), frames = 0, lastW = 0, lastH = 0, readySent = false;
  const loop = (now) => {
    const dt = (now - last) / 1000; last = now;
    if (innerWidth !== lastW || innerHeight !== lastH) { lastW = innerWidth; lastH = innerHeight; if (lastW > 0 && lastH > 0) fit(); }
    try {
      poll(); orb.step(dt); orb.render(); orb.adapt(dt * 1000);
      frames++;
      // Self-check: the bright core must show at the centre. If not, retry without the glow pass, then give up.
      if (frames === 6 || frames === 12) {
        if (canvas.clientHeight < 10) { fit(); if (frames === 12 && canvas.clientHeight < 10) { fail('canvas has no height'); return; } }
        const b = orb.centreBrightness();
        console.log('orb check ' + frames + ': centre=' + b + ' ' + JSON.stringify(orb.info()));
        if (b >= 40) { if (!readySent) { readySent = true; try { bridge0 && bridge0.ready(); } catch (e) {} } }
        else if (frames === 6) orb.useDirect();
        else { fail('blank render ' + JSON.stringify(orb.info())); return; }
      }
    } catch (e) { fail('frame: ' + (e && e.message)); return; }
    schedule();
  };
  // requestAnimationFrame stops while the page thinks it's hidden; a timer keeps the orb moving then.
  const schedule = () => { if (document.hidden) setTimeout(() => loop(performance.now()), 16); else requestAnimationFrame(loop); };
  schedule();
}
