"use strict";
const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
const fine = matchMedia("(hover: hover) and (pointer: fine)").matches;
const $ = (s, el = document) => el.querySelector(s), $$ = (s, el = document) => [...el.querySelectorAll(s)];
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/** Runs `on(true|false)` as an element comes into view or leaves, or the tab is hidden. */
function whileSeen(el, on) {
  let seen = false, now = false;
  const tell = () => { const v = seen && !document.hidden; if (v !== now) on(now = v); };
  new IntersectionObserver(([e]) => { seen = e.isIntersecting; tell(); }).observe(el);
  document.addEventListener("visibilitychange", tell);
}

/* ---- the headline's last word swings in like a sign on a hinge ---- */
const swap = $("#swap"), words = ["love", "made", "found", "drew", "kept"];
if (!reduce) (async () => {
  for (let i = 1; ; i++) {
    await wait(2800);
    if (document.hidden) { i--; continue; }
    swap.className = "swap fall"; await wait(260);
    swap.textContent = words[i % words.length]; swap.className = "swap drop";
  }
})();

/* ---- everything on the wall is a pendulum: push it and it swings ---- */
const wall = $("#wall"), hung = $$("#hang .hung, .hung.still").map((el, i) => ({ el, a: reduce ? 0 : (i % 2 ? -1 : 1) * (4 + i * 1.3), v: 0, k: 26 + (i * 7) % 12, c: 1.3 }));
let swinging = 0;
function swing(t) {
  const dt = Math.min(.032, (t - swinging) / 1000 || .016); swinging = t;
  let busy = false;
  for (const p of hung) {
    p.v += (-p.k * p.a - p.c * p.v) * dt; p.a += p.v * dt;
    if (Math.abs(p.a) + Math.abs(p.v) > .04) busy = true; else p.a = p.v = 0;
    p.el.style.setProperty("--a", p.a.toFixed(2) + "deg");
  }
  if (busy) requestAnimationFrame(swing); else swinging = 0;
}
const push = (p, v) => { if (reduce) return; p.v = Math.max(-70, Math.min(70, p.v + v)); if (!swinging) { swinging = performance.now(); requestAnimationFrame(swing); } };
for (const p of hung) {
  const heavy = p.el.matches(".big, .still") ? .16 : 1;
  if (heavy < 1) p.a *= .35;
  if (fine) p.el.addEventListener("pointermove", (e) => push(p, -e.movementX * .5 * heavy), { passive: true });
  if (p.el.matches("button")) p.el.addEventListener("click", () => {
    push(p, 60);
    for (const q of hung) if (q !== p && !q.el.matches(".still")) push(q, (Math.random() - .5) * 18);
    wall.style.setProperty("--wall", p.el.dataset.wall);
  });
}
if (!reduce) { swinging = performance.now(); requestAnimationFrame(swing); }
const last = hung.find((p) => p.el.matches(".still"));
if (last) whileSeen(last.el, (v) => v && push(last, 14));

/* ---- a picture light that follows the pointer, with dust drifting through it ---- */
(() => {
  const c = $("#dust"), x = c.getContext("2d"); let w, h, run = false, mx = .66, my = .34, specks = [];
  const size = () => { const d = Math.min(2, devicePixelRatio || 1); w = c.clientWidth; h = c.clientHeight; c.width = w * d; c.height = h * d; x.setTransform(d, 0, 0, d, 0, 0); specks = Array.from({ length: Math.round(w / 16) }, () => ({ x: Math.random() * w, y: Math.random() * h, r: .6 + Math.random() * 1.5, s: .1 + Math.random() * .3, p: Math.random() * 6 })); };
  const draw = (t) => {
    x.clearRect(0, 0, w, h);
    for (const s of specks) {
      s.y -= s.s; s.x += Math.sin(t / 1900 + s.p) * .18; if (s.y < -4) { s.y = h + 4; s.x = Math.random() * w; }
      const lit = Math.max(0, 1 - Math.hypot(s.x - mx * w, s.y - my * h) / 520);
      x.globalAlpha = .06 + lit * .55; x.fillStyle = "#FFE9B8"; x.beginPath(); x.arc(s.x, s.y, s.r, 0, 7); x.fill();
    }
    if (run) requestAnimationFrame(draw);
  };
  addEventListener("resize", size); size();
  if (fine) wall.addEventListener("pointermove", (e) => { const r = wall.getBoundingClientRect(); mx = (e.clientX - r.left) / r.width; my = (e.clientY - r.top) / r.height; wall.style.setProperty("--mx", mx * 100 + "%"); wall.style.setProperty("--my", my * 100 + "%"); }, { passive: true });
  if (reduce) draw(0); else whileSeen(wall, (v) => { run = v; if (v) requestAnimationFrame(draw); });
})();

/* ---- the live demo: files drop in and the gallery sorts them ---- */
const tile = (src, kind, ar) => { const s = document.createElement("span"); s.className = kind === "icon" ? "icon" : ""; s.style.setProperty("--ar", ar); const i = new Image(); i.src = `assets/pics/${src}`; i.alt = ""; s.append(i); return s; };
(async () => {
  const box = $("#tiles"), file = $("#file"), hang = $("#hang"), nav = (k) => $(`.w-nav [data-k=${k}]`);
  const start = [["ripple.webp", "icon", 1], ["sunset-ridge.webp", "wallpaper", 1.6], ["gold-frame.webp", "frame", 1.2], ["pale-coast.webp", "wallpaper", .7], ["summit.webp", "icon", 1], ["moss.webp", "wallpaper", 1.6], ["tally.webp", "icon", 1], ["print-no-3.webp", "image", 1]];
  const drops = [["final-3.png", "bloom.webp", "icon", 1], ["IMG_2041.heic", "print-no-8.webp", "wallpaper", 1.6], ["untitled (7).svg", "leaf.svg", "icon", 1], ["frame_FINAL.png", "wide-mat.webp", "frame", 1], ["Screenshot 12.png", "print-no-4.webp", "image", 1.6]];
  const base = Object.fromEntries($$(".w-nav em").map((e) => [e.dataset.k, +$("s", e).textContent]));
  let count;
  const reset = () => { box.replaceChildren(...start.map((t) => tile(...t))); count = { ...base }; show(); };
  const show = () => { for (const k in count) $("s", nav(k)).textContent = count[k]; };
  reset();
  if (reduce) return;
  let on = false; whileSeen(hang, (v) => { on = v; });
  for (let i = 0; ; i++) {
    if (i && i % drops.length === 0) { await wait(1800); reset(); }
    await wait(1500);
    while (!on) await wait(400);
    const [name, src, kind, ar] = drops[i % drops.length], h = hang.getBoundingClientRect(), b = box.getBoundingClientRect();
    file.textContent = name;
    const to = [b.left - h.left + 14, b.top - h.top + 30], from = [to[0] - Math.min(170, h.width * .2), to[1] + 250];
    await file.animate([{ transform: `translate(${from[0]}px,${from[1]}px) rotate(-9deg)`, opacity: 0 }, { opacity: 1, offset: .25 }, { transform: `translate(${to[0]}px,${to[1]}px) rotate(2deg)`, opacity: 1, offset: .85 }, { transform: `translate(${to[0]}px,${to[1]}px) scale(.5)`, opacity: 0 }], { duration: 1150, easing: "cubic-bezier(.4,0,.2,1)" }).finished;
    const t = tile(src, kind, ar); t.classList.add("new"); box.prepend(t);
    while (box.children.length > 11) box.lastChild.remove();
    push(hung[0], 5);
    count.all++; count[kind]++; show();
    const n = nav(kind); n.classList.add("hit"); setTimeout(() => n.classList.remove("hit"), 1100);
  }
})();

/* ---- count-ups ---- */
const counts = new IntersectionObserver((es) => es.forEach((e) => {
  if (!e.isIntersecting) return; counts.unobserve(e.target);
  const to = +e.target.dataset.count, from = +(e.target.dataset.from || 0), t0 = performance.now();
  const step = (t) => { const k = Math.min(1, (t - t0) / 600); e.target.textContent = Math.round(from + (to - from) * (1 - (1 - k) ** 3)); if (k < 1) requestAnimationFrame(step); };
  if (!reduce) requestAnimationFrame(step);
}), { threshold: .6 });
$$("[data-count]").forEach((b) => counts.observe(b));

/* ---- tilt on the framed features ---- */
if (fine && !reduce) $$(".exhibit").forEach((el) => {
  const pic = $(".pic", el);
  el.addEventListener("pointermove", (e) => { const r = pic.getBoundingClientRect(); pic.style.setProperty("--ry", ((e.clientX - r.left) / r.width - .5) * 9 + "deg"); pic.style.setProperty("--rx", -Math.max(-.5, Math.min(.5, (e.clientY - r.top) / r.height - .5)) * 9 + "deg"); }, { passive: true });
  el.addEventListener("pointerleave", () => { pic.style.setProperty("--rx", "0deg"); pic.style.setProperty("--ry", "0deg"); });
});

/* ---- find it by colour (these are the colours the gallery itself found) ---- */
(() => {
  const pics = [["sunset-ridge", "", 1.6, "orange pink purple"], ["leaf.svg", "icon", 1, "green"], ["print-no-5", "", .75, "orange red pink purple"], ["crescent", "icon", 1, "blue"], ["midnight-dunes", "", 1.6, "blue black"], ["rings", "icon", 1, "yellow white pink"], ["moss", "", 1.6, "green"], ["pale-coast", "", .7, "blue"], ["tent", "icon", 1, "orange yellow"], ["ember", "", 1.6, "black"], ["petal", "icon", 1, "green yellow"], ["print-no-3", "", 1, "orange pink purple"], ["ripple", "icon", 1, "white blue orange"], ["mango-sky", "", 1.6, "orange red pink purple"], ["bars", "icon", 1, "purple"], ["print-no-2", "", .75, "blue"], ["print-no-7", "", 1, "green"], ["tally", "icon", 1, "yellow"]];
  const colours = { red: "#E0483B", orange: "#F08A3C", yellow: "#FFD34E", green: "#4F9A63", blue: "#3E78D6", purple: "#8A55C8", pink: "#E46BA6", black: "#000000", white: "#FFFFFF" };
  const box = $("#finds"), row = $("#swatches"), said = $("#found");
  const els = pics.map(([n, k, ar]) => tile(n.includes(".") ? n : n + ".webp", k, ar)); els.forEach((e) => { $("img", e).loading = "lazy"; }); box.append(...els);
  const choose = (c) => {
    let n = 0; pics.forEach((p, i) => { const yes = !c || p[3].split(" ").includes(c); els[i].classList.toggle("no", !yes); n += yes; });
    said.textContent = c ? `${n} of ${pics.length} pictures have ${c} in them` : `${pics.length} pictures`;
    $$("button", row).forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.c === c)));
  };
  for (const c of ["", ...Object.keys(colours)]) { const b = document.createElement("button"); b.type = "button"; b.dataset.c = c; if (c) { b.style.setProperty("--c", colours[c]); b.setAttribute("aria-label", c); b.title = c; } else { b.className = "all"; b.textContent = "All"; b.style.setProperty("--c", "#2d2a25"); } b.onclick = () => choose(c); row.append(b); }
  choose("orange");
})();

/* ---- screens ---- */
(() => {
  const tabs = $$(".tabs [role=tab]"), img = $("#shot-img"), phones = $("#shot-phones"), panel = $("#shot");
  const pick = (t, focus) => {
    tabs.forEach((x) => { x.setAttribute("aria-selected", String(x === t)); x.tabIndex = x === t ? 0 : -1; });
    panel.setAttribute("aria-labelledby", t.id);
    const android = t.dataset.shot === "android"; phones.hidden = !android; img.hidden = android; img.style.display = android ? "none" : "";
    if (!android) { img.src = `assets/shots/${t.dataset.shot}.webp`; img.alt = t.dataset.alt; }
    const el = android ? phones : img; el.classList.remove("swapin"); void el.offsetWidth; el.classList.add("swapin");
    if (focus) t.focus();
  };
  tabs.forEach((t, i) => { t.onclick = () => pick(t); t.onkeydown = (e) => { const d = { ArrowRight: 1, ArrowLeft: -1 }[e.key]; if (d) pick(tabs[(i + d + tabs.length) % tabs.length], true); }; });
  $$("[data-tab]").forEach((a) => a.addEventListener("click", () => pick($("#t-" + a.dataset.tab))));
})();

/* ---- copy buttons, with a fallback for plain-HTTP pages ---- */
$$(".copy").forEach((b) => b.addEventListener("click", async () => {
  const text = $("code", b.parentElement).textContent; let ok = true;
  try { await navigator.clipboard.writeText(text); } catch { const t = document.createElement("textarea"); t.value = text; t.style.cssText = "position:fixed;opacity:0"; document.body.append(t); t.select(); ok = document.execCommand("copy"); t.remove(); }
  b.textContent = ok ? "Copied" : "Select and copy"; setTimeout(() => { b.textContent = "Copy"; }, 1600);
}));

/* ---- launch film reveal & player ---- */
(() => {
  const hang = $("#film-hang"), box = $("#film-box"), vid = $("#film-vid"), play = $("#film-play"), err = $("#film-err");
  if (!hang || !box || !vid || !play) return;
  if (reduce) hang.classList.add("seen");
  else new IntersectionObserver(([e], o) => { if (e.isIntersecting) { hang.classList.add("seen"); o.disconnect(); } }, { threshold: .12 }).observe(hang);
  const fail = () => { box.classList.remove("playing"); if (err) err.hidden = false; };
  play.addEventListener("click", () => {
    if (err) err.hidden = true;
    const p = vid.play();
    if (p && p.catch) p.catch(fail);
  });
  vid.addEventListener("play", () => box.classList.add("playing"));
  vid.addEventListener("ended", () => box.classList.remove("playing"));
  vid.addEventListener("error", fail);
  $("source", vid)?.addEventListener("error", fail);
})();
