'use strict';
// Live wallpapers for the new tab page: drawn on a canvas (stars, aurora, nebula) or a video/picture the person chose.
(() => {
  const C = window.comet; let stop = null;
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const cv = document.createElement('canvas'); cv.id = 'wp';
  cv.style.cssText = 'position:fixed;inset:0;width:100%;height:100%;z-index:-1;pointer-events:none';
  document.body.prepend(cv);
  const g = cv.getContext('2d');
  let W = 0; let H = 0;
  const fit = () => { W = cv.width = Math.ceil(innerWidth / 1.5); H = cv.height = Math.ceil(innerHeight / 1.5); };
  addEventListener('resize', fit); fit();

  function loop(draw) {
    let raf = 0; let last = 0; let alive = true;
    const t0 = performance.now();
    const step = (t) => {
      if (!alive) return;
      raf = requestAnimationFrame(step);
      if (document.hidden || t - last < 33) return; // about 30 pictures a second is plenty and light on the battery
      last = t; draw((t - t0) / 1000);
    };
    raf = requestAnimationFrame(step);
    return () => { alive = false; cancelAnimationFrame(raf); };
  }
  const rnd = (a, b) => a + Math.random() * (b - a);

  function stars() {
    const layers = [{ n: 90, s: 6, r: 0.7, a: 0.5 }, { n: 55, s: 14, r: 1.1, a: 0.75 }, { n: 25, s: 28, r: 1.7, a: 1 }]
      .map((l) => ({ ...l, p: Array.from({ length: l.n }, () => ({ x: Math.random(), y: Math.random(), t: Math.random() * 6 })) }));
    let shoot = null; let next = 3;
    return loop((t) => {
      g.fillStyle = '#070A11'; g.fillRect(0, 0, W, H);
      const gr = g.createRadialGradient(W * 0.8, -H * 0.1, 0, W * 0.8, -H * 0.1, H * 1.1); gr.addColorStop(0, '#14244a'); gr.addColorStop(1, 'rgba(7,10,17,0)');
      g.fillStyle = gr; g.fillRect(0, 0, W, H);
      for (const l of layers) for (const p of l.p) {
        const x = ((p.x * W - t * l.s) % W + W) % W; const y = p.y * H;
        g.globalAlpha = l.a * (0.55 + 0.45 * Math.sin(t * 1.4 + p.t));
        g.fillStyle = '#cfe9ff'; g.beginPath(); g.arc(x, y, l.r, 0, 6.3); g.fill();
      }
      g.globalAlpha = 1;
      if (!shoot && t > next) { shoot = { x: rnd(0.2, 0.9) * W, y: rnd(0, 0.4) * H, life: 0 }; next = t + rnd(5, 11); }
      if (shoot) {
        shoot.life += 0.035; const k = shoot.life; const x = shoot.x - k * W * 0.35; const y = shoot.y + k * H * 0.25;
        const tr = g.createLinearGradient(x, y, x + 60, y - 40); tr.addColorStop(0, 'rgba(255,255,255,.9)'); tr.addColorStop(1, 'rgba(255,255,255,0)');
        g.strokeStyle = tr; g.lineWidth = 1.6; g.beginPath(); g.moveTo(x, y); g.lineTo(x + 60, y - 40); g.stroke();
        if (k > 1) shoot = null;
      }
    });
  }

  function aurora() {
    const bands = [{ c: '143,214,255', y: 0.32, f: 0.7 }, { c: '120,255,200', y: 0.42, f: 0.5 }, { c: '183,156,255', y: 0.5, f: 0.9 }];
    return loop((t) => {
      g.globalCompositeOperation = 'source-over'; g.fillStyle = '#070A11'; g.fillRect(0, 0, W, H);
      g.globalCompositeOperation = 'lighter';
      for (const b of bands) {
        for (let x = 0; x < W; x += 5) {
          const y = H * b.y + Math.sin(x / W * 5 + t * b.f) * H * 0.07 + Math.sin(x / W * 11 - t * 0.6 * b.f) * H * 0.03;
          const len = H * (0.22 + 0.1 * Math.sin(x / W * 7 + t * 0.5 + b.f * 3));
          const a = 0.16 + 0.1 * Math.sin(x / W * 13 + t * b.f);
          const gr = g.createLinearGradient(0, y, 0, y + len);
          gr.addColorStop(0, `rgba(${b.c},${a})`); gr.addColorStop(1, `rgba(${b.c},0)`);
          g.fillStyle = gr; g.fillRect(x, y, 6, len);
        }
      }
      g.globalCompositeOperation = 'source-over';
    });
  }

  function nebula() {
    const blobs = [{ c: '143,214,255', x: 0.25, y: 0.3, r: 0.5, s: 0.13 }, { c: '183,156,255', x: 0.7, y: 0.4, r: 0.55, s: 0.1 }, { c: '255,201,138', x: 0.5, y: 0.8, r: 0.45, s: 0.16 }];
    const dust = Array.from({ length: 120 }, () => ({ x: Math.random(), y: Math.random(), r: rnd(0.4, 1.3), t: Math.random() * 6 }));
    return loop((t) => {
      g.fillStyle = '#070A11'; g.fillRect(0, 0, W, H);
      for (const b of blobs) {
        const x = (b.x + Math.sin(t * b.s) * 0.12) * W; const y = (b.y + Math.cos(t * b.s * 1.3) * 0.1) * H; const r = b.r * Math.max(W, H);
        const gr = g.createRadialGradient(x, y, 0, x, y, r); gr.addColorStop(0, `rgba(${b.c},.20)`); gr.addColorStop(1, `rgba(${b.c},0)`);
        g.fillStyle = gr; g.fillRect(0, 0, W, H);
      }
      for (const d of dust) { g.globalAlpha = 0.4 + 0.5 * Math.sin(t + d.t); g.fillStyle = '#e8f4ff'; g.beginPath(); g.arc(d.x * W, d.y * H, d.r, 0, 6.3); g.fill(); }
      g.globalAlpha = 1;
    });
  }

  let media = null;
  function file(kind, v) {
    cv.style.display = 'none';
    const isVideo = /^(mp4|webm|m4v|ogv)$/.test(kind);
    media = document.createElement(isVideo ? 'video' : 'img');
    media.src = 'comet://wallpaper/file?' + v;
    if (isVideo) Object.assign(media, { muted: true, loop: true, autoplay: true, playsInline: true });
    media.style.cssText = 'position:fixed;inset:0;width:100%;height:100%;object-fit:cover;z-index:-2;pointer-events:none;filter:brightness(.7)';
    document.body.prepend(media);
    return () => { try { media.remove(); } catch (_) { /* gone */ } media = null; cv.style.display = ''; };
  }

  const modes = { stars, aurora, nebula };
  async function apply() {
    if (stop) { stop(); stop = null; }
    const s = await C.invoke('settings:get'); const m = s.wallpaper;
    g.clearRect(0, 0, W, H); cv.style.display = ''; cv.style.filter = m === 'aurora' ? 'blur(3px)' : '';
    if (m === 'none' || !m) { cv.style.display = 'none'; return; }
    if (m === 'file' && s.wallpaperFile) { const ext = s.wallpaperFile.split('.').pop().toLowerCase(); stop = file(ext, s.wallpaperStamp || 1); return; }
    const draw = modes[m] || stars;
    if (reduce) { const once = draw(); setTimeout(() => once(), 100); return; }
    stop = draw();
  }
  const btn = document.createElement('button');
  btn.textContent = 'Change wallpaper'; btn.title = 'Choose your own video or picture';
  btn.style.cssText = 'position:fixed;right:14px;bottom:14px;background:rgba(20,30,55,.72);color:#cfe9ff;border:1px solid #243456;border-radius:99px;padding:7px 14px;font-size:12px;cursor:pointer;backdrop-filter:blur(6px)';
  btn.onclick = () => C.invoke('settings:wallpaper');
  document.body.append(btn);
  C.on('theme', apply);
  apply();
})();
