// Buddy cut-out stickers: background removal on the phone itself.
// Runs U²-Net-p (the light model that rembg ships, Apache-2.0) with ONNX Runtime Web (MIT), WebAssembly, one thread.
// The page sends a 320x320 RGBA picture; the worker answers with a 320x320 mask (0..1). Nothing leaves the phone.
import * as ort from './ort.wasm.bundle.min.mjs';
const BASE = new URL('./', import.meta.url).href;
ort.env.wasm.numThreads = 1;
ort.env.wasm.proxy = false;
ort.env.wasm.wasmPaths = { wasm: BASE + 'ort-wasm-simd-threaded.wasm' }; // the loader is inside the bundle; only the .wasm file is fetched
const N = 320, MEAN = [0.485, 0.456, 0.406], STD = [0.229, 0.224, 0.225];
let sess = null, loading = null;
async function fetchModel() {
  const r = await fetch(BASE + 'u2netp.onnx');
  if (!r.ok) throw new Error('model ' + r.status);
  const tot = +r.headers.get('content-length') || 4574861;
  if (!r.body || !r.body.getReader) return new Uint8Array(await r.arrayBuffer());
  const rd = r.body.getReader(), parts = []; let got = 0, last = 0;
  for (;;) { const { done, value } = await rd.read(); if (done) break; parts.push(value); got += value.length;
    const p = Math.min(.99, got / tot); if (p - last > .03) { last = p; postMessage({ op: 'progress', p: .1 + p * .8 }); } }
  const buf = new Uint8Array(got); let o = 0; for (const x of parts) { buf.set(x, o); o += x.length; }
  return buf;
}
function load() {
  if (sess) return Promise.resolve(sess);
  if (!loading) loading = (async () => {
    postMessage({ op: 'progress', p: .05 });
    const buf = await fetchModel();
    postMessage({ op: 'progress', p: .92 });
    sess = await ort.InferenceSession.create(buf, { executionProviders: ['wasm'], graphOptimizationLevel: 'all' });
    postMessage({ op: 'progress', p: 1 });
    return sess;
  })().catch(e => { loading = null; throw e; });
  return loading;
}
async function seg(rgba) {
  const s = await load();
  const px = N * N, x = new Float32Array(3 * px);
  let mx = 1; for (let i = 0; i < px; i++) { const a = rgba[i * 4], b = rgba[i * 4 + 1], c = rgba[i * 4 + 2]; if (a > mx) mx = a; if (b > mx) mx = b; if (c > mx) mx = c; }
  for (let i = 0; i < px; i++) for (let k = 0; k < 3; k++) x[k * px + i] = (rgba[i * 4 + k] / mx - MEAN[k]) / STD[k];
  const feeds = {}; feeds[s.inputNames[0]] = new ort.Tensor('float32', x, [1, 3, N, N]);
  const t0 = performance.now();
  const out = await s.run(feeds);
  const ms = performance.now() - t0;
  const d = out[s.outputNames[0]].data;
  let lo = Infinity, hi = -Infinity; for (let i = 0; i < px; i++) { if (d[i] < lo) lo = d[i]; if (d[i] > hi) hi = d[i]; }
  const m = new Float32Array(px), k = hi - lo > 1e-6 ? 1 / (hi - lo) : 0;
  for (let i = 0; i < px; i++) m[i] = (d[i] - lo) * k;
  for (const v of Object.values(out)) try { v.dispose && v.dispose(); } catch (e) {}
  return { m, ms };
}
onmessage = async e => {
  const { id, op } = e.data || {};
  try {
    if (op === 'load') { await load(); postMessage({ id, ok: 1 }); return; }
    if (op === 'seg') { const r = await seg(e.data.rgba); postMessage({ id, ok: 1, m: r.m, ms: r.ms }, [r.m.buffer]); return; }
    postMessage({ id, ok: 0, err: 'op' });
  } catch (err) { postMessage({ id, ok: 0, err: String(err && err.message || err).slice(0, 200) }); }
};
