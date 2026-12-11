// The viewing room: one picture, big, with its placard.
import * as api from "./api.js";
import { $, bytes, copy, date, download, full, h, icon, oops, thumb, toast } from "./ui.js";
import { refresh, setParams, state } from "./app.js";
import { layoutOf, newCollection, retile, untile, wall } from "./wall.js";

const PLATFORMS = [["", "Any"], ["ios", "iOS"], ["android", "Android"], ["mac", "Mac"], ["web", "Web"]];
let room = null, item = null, dirty = false;

export function closeViewer() {
  if (!room) return;
  const d = room, id = item?.id; room = item = null;
  d.close(); d.remove();
  document.documentElement.classList.remove("viewing");
  if (dirty) { dirty = false; refresh().catch(() => {}); }
  $(`.tile[data-id="${id}"]`)?.focus({ preventScroll: true });
}
const leave = () => setParams({ p: "" }, true);

export async function openViewer(id) {
  if (item?.id === id) return;
  let it = wall.active && wall.items.find((i) => i.id === id);
  if (!it) it = await api.get("/items/" + id);
  // let an edit that's still being typed finish before its picture goes away
  if (room && room.contains(document.activeElement)) document.activeElement.blur();
  item = it;
  if (!room) {
    room = h("dialog", { class: "room-view", tabindex: "-1" });
    room.addEventListener("cancel", (e) => { if (e.target === room) { e.preventDefault(); leave(); } });
    room.addEventListener("keydown", keys);
    document.body.append(room);
    document.documentElement.classList.add("viewing");
    draw(); room.showModal(); room.focus();
  } else draw();
}

async function step(by) {
  if (!wall.active) return;
  const k = wall.items.findIndex((i) => i.id === item.id) + by;
  if (k >= wall.items.length) await wall.more?.();
  if (wall.items[k]) setParams({ p: wall.items[k].id }, true);
}
function keys(e) {
  if (e.metaKey || e.ctrlKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName)) return;
  if (e.key === "ArrowLeft") step(-1); else if (e.key === "ArrowRight") step(1);
  else if (e.key === "f") favorite(); else if (e.key === "d") download(`/api/v1/items/${item.id}/file?download=1`);
  else return;
  e.preventDefault();
}

async function save(changes) {
  const it = item;
  try {
    const now = await api.patch("/items/" + it.id, changes);
    dirty = true; retile(now);
    if (item?.id === now.id) { item = now; const s = $(".saved", room); if (s) { s.textContent = "Saved"; s.classList.remove("in"); void s.offsetWidth; s.classList.add("in"); } }
    return now;
  } catch (e) { oops(e); }
}
async function favorite() {
  const on = !item.favorite;
  if (!await save({ favorite: on })) return;
  const b = $(".fav", room); b?.setAttribute("aria-pressed", String(on)); b?.setAttribute("aria-label", on ? "Remove from favourites" : "Add to favourites");
}

function draw() {
  const i = item, k = wall.items.findIndex((x) => x.id === i.id), many = wall.active && wall.items.length > 1 && k >= 0;
  room.style.setProperty("--c", i.palette[0]?.[0] || "#333");
  room.replaceChildren(stage(i), placard(i),
    h("button", { class: "round close", "aria-label": "Close (Esc)", onclick: leave }, icon("x", 20)),
    ...(many && k > 0 ? [h("button", { class: "round prev", "aria-label": "Previous picture", onclick: () => step(-1) }, icon("left", 22))] : []),
    ...(many && k < wall.total - 1 ? [h("button", { class: "round next", "aria-label": "Next picture", onclick: () => step(1) }, icon("right", 22))] : []));
  room.setAttribute("aria-label", i.title);
  room.focus();
}

// ------------------------------------------------------------------ the picture itself

function stage(i) {
  const tall = i.height > i.width, l = layoutOf(i.kind);
  const modes = [["Picture", () => big(i)]];
  if (l === "icons") modes.push(["On a phone", () => homeScreen(i)], ["Every size", () => sizes(i)]);
  else if (l === "wide" || (l !== "frames" && !i.alpha && Math.abs(i.width / i.height - 1) > 0.15)) modes.push(tall ? ["On a phone", () => lockScreen(i)] : ["On a desktop", () => desktop(i)]);
  if (i.alpha && l !== "icons") modes.push(["With a picture in it", () => filled(i)]);
  const view = h("div", { class: "view" });
  const pick = async (m, b) => {
    tabs.querySelectorAll("button").forEach((x) => x.setAttribute("aria-pressed", String(x === b)));
    try { view.replaceChildren(await m[1]()); } catch (e) { oops(e); }
  };
  const tabs = h("div", { class: "seg modes", role: "group", "aria-label": "How to show it" }, modes.map((m) => h("button", { onclick: (e) => pick(m, e.target) }, m[0])));
  tabs.firstChild.setAttribute("aria-pressed", "true"); view.append(big(i));
  return h("div", { class: "stage" }, view, modes.length > 1 ? tabs : null);
}

function big(i) {
  const img = h("img", { class: "art" + (layoutOf(i.kind) === "icons" ? " as-icon" : "") + (i.alpha ? " see" : ""), src: thumb(i), alt: i.title, style: { aspectRatio: `${i.width}/${i.height}`, "--w": Math.max(i.width, i.ext === "svg" ? 512 : 0) + "px", "--r": i.width / i.height } });
  const real = new Image(); real.onload = () => { if (img.isConnected) img.src = real.src; }; real.src = full(i);
  return img;
}

const some = async (q) => (await api.get("/items?" + new URLSearchParams(q))).items;
const fromKinds = async (layouts, limit) => (await Promise.all(state.sum.kinds.filter((k) => layouts.includes(k.layout)).map((k) => some({ kind: k.key, limit })))).flat();

async function homeScreen(i) {
  const [icons, papers] = await Promise.all([fromKinds(["icons"], 24), fromKinds(["wide"], 60)]);
  const others = icons.filter((x) => x.id !== i.id).slice(0, 19), paper = papers.find((x) => x.height > x.width);
  const cell = (x) => h("div", { class: "app" + (x === i ? " me-here" : "") }, x ? h("img", { src: thumb(x), alt: "" }) : h("i"), h("span", {}, x?.title || ""));
  const cells = Array.from({ length: 20 }, (_, n) => (n === 5 ? i : others[n > 5 ? n - 1 : n]));
  return h("div", { class: "phone" + (i.platform === "android" ? " round-icons" : ""), style: paper ? { backgroundImage: `url("${thumb(paper, "l")}")` } : {} },
    h("div", { class: "pstatus" }, h("span", {}, "9:41"), h("span", {}, "●●●")), h("div", { class: "apps" }, cells.map(cell)));
}
function sizes(i) {
  return h("div", { class: "sizes" }, ["dark", "light"].map((t) => h("div", { class: t }, [180, 120, 80, 58, 40, 29, 16].map((s) => h("figure", {}, h("img", { src: thumb(i), alt: "", style: { width: s + "px" } }), h("figcaption", {}, s))))));
}
function lockScreen(i) {
  const now = new Date();
  return h("div", { class: "phone lock", style: { backgroundImage: `url("${thumb(i, "l")}")` } }, h("div", { class: "day" }, now.toLocaleDateString(undefined, { weekday: "long", month: "long", day: "numeric" })), h("div", { class: "clock" }, now.toLocaleTimeString("en-GB", { hour: "numeric", minute: "2-digit" })));
}
async function desktop(i) {
  const icons = (await fromKinds(["icons"], 9)).slice(0, 9);
  return h("div", { class: "desk" }, h("div", { class: "screen", style: { backgroundImage: `url("${thumb(i, "l")}")` } }, h("div", { class: "menubar" }, h("span", {}, "File   Edit   View"), h("span", {}, "9:41")), icons.length ? h("div", { class: "dock" }, icons.map((x) => h("img", { src: thumb(x), alt: "" }))) : null));
}
async function filled(i) {
  const all = (await fromKinds(["wall", "wide"], 80)).filter((x) => !x.alpha);
  if (!all.length) return h("p", { class: "dim" }, "Add an image or a wallpaper first, then try it in this frame.");
  // pictures shaped like the frame come first
  const r = i.width / i.height, off = (x) => Math.abs(Math.log(x.width / x.height / r));
  all.sort((a, b) => off(a) - off(b));
  let n = 0;
  const under = h("img", { class: "under", src: thumb(all[0], "l"), alt: "" });
  return h("div", { class: "filled" }, h("div", { class: "fit", style: { aspectRatio: `${i.width}/${i.height}`, "--r": r } }, under, h("img", { class: "over", src: full(i), alt: i.title })),
    all.length > 1 ? h("button", { class: "btn small", onclick: () => { under.src = thumb(all[++n % all.length], "l"); } }, "Another picture") : null);
}

// ------------------------------------------------------------------ the placard

function placard(i) {
  const isIcon = layoutOf(i.kind) === "icons", kinds = state.sum.kinds;
  const title = h("textarea", { class: "title", rows: 1, value: i.title, "aria-label": "Title", maxlength: 120, onkeydown: (e) => { if (e.key === "Enter") { e.preventDefault(); e.target.blur(); } }, onchange: (e) => e.target.value.trim() ? save({ title: e.target.value }) : (e.target.value = item.title) });
  const note = h("textarea", { rows: 2, value: i.note, placeholder: "What you like about it", onchange: (e) => save({ note: e.target.value }) });
  const source = h("input", { value: i.source, placeholder: "A link, or who made it", onchange: (e) => save({ source: e.target.value }) });
  const dl = (path, text) => h("button", { class: "link", onclick: () => download(`/api/v1/items/${i.id}/${path}`) }, text);
  const raw = !["png", "jpg", "webp", "gif", "avif"].includes(i.ext);
  return h("aside", { class: "placard" },
    h("div", { class: "p-top" }, title, h("button", { class: "fav", "aria-pressed": String(i.favorite), "aria-label": i.favorite ? "Remove from favourites" : "Add to favourites", title: "Favourite (F)", onclick: favorite }, icon("heart", 20))),
    h("p", { class: "medium" }, [i.ext.toUpperCase(), i.ext === "svg" ? "vector" : `${i.width} × ${i.height}`, bytes(i.size), i.animated ? "animated" : null].filter(Boolean).join(", "), h("br"), "Hung ", date(i.created).split(",")[0]),
    i.palette.length ? h("div", { class: "pal" }, i.palette.map(([c]) => h("button", { style: { "--c": c }, title: `Copy ${c}`, "aria-label": `Copy ${c}`, onclick: () => copy(c, `Copied ${c}`) }))) : null,
    h("div", { class: "getit" }, h("button", { class: "btn primary wide", onclick: () => download(`/api/v1/items/${i.id}/file?download=1`) }, icon("down", 17), "Download"),
      h("div", { class: "also" }, isIcon ? [h("span", { class: "dim" }, "As a set:"), dl("iconset/ios", "iOS"), dl("iconset/android", "Android"), dl("iconset/mac", "Mac"), dl("iconset/web", "Web")] : null, raw ? dl("png", "PNG") : null)),
    h("div", { class: "two" }, pair("Kind", h("select", { onchange: async (e) => { await save({ kind: e.target.value }); if (item?.id === i.id) draw(); } }, kinds.map((k) => h("option", { value: k.key, selected: k.key === i.kind }, k.name)))),
      isIcon ? pair("Platform", h("select", { onchange: (e) => save({ platform: e.target.value }) }, PLATFORMS.map(([v, t]) => h("option", { value: v, selected: v === i.platform }, t)))) : null),
    h("div", { class: "pair" }, h("span", {}, "Tags"), tagBox(i)), h("div", { class: "pair" }, h("span", {}, "Collections"), inBox(i)),
    pair("Note", note), pair("From", source),
    h("div", { class: "p-end" }, h("button", { class: "link bad", onclick: async () => { try { await api.del("/items/" + i.id); dirty = true; next(i); toast("Moved to the trash", "good"); } catch (e) { oops(e); } } }, "Move to trash"), h("span", { class: "saved", role: "status" })));
}
const pair = (label, input) => h("label", { class: "pair" }, h("span", {}, label), input);

function next(i) {
  const k = wall.items.findIndex((x) => x.id === i.id);
  untile(i.id);
  const to = wall.items[k] || wall.items[k - 1];
  if (to && k >= 0) setParams({ p: to.id }, true); else leave();
}

function tagBox(i) {
  let tags = [...i.tags];
  const box = h("div", { class: "tags" });
  const set = async (t) => { const now = await save({ tags: t }); if (now) { tags = now.tags; show(); $("input", box).focus(); } };
  const show = () => {
    const input = h("input", { placeholder: tags.length ? "Add" : "Add a tag", "aria-label": "Add a tag", list: "alltags", size: 8 });
    const commit = () => { const v = input.value.trim(); if (v) { input.value = ""; set([...tags, ...v.split(",")]); } };
    input.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === ",") { e.preventDefault(); commit(); } else if (e.key === "Backspace" && !input.value && tags.length) set(tags.slice(0, -1)); });
    input.addEventListener("change", commit);
    box.replaceChildren(...tags.map((t) => h("span", { class: "chip" }, t, h("button", { "aria-label": "Remove " + t, onclick: () => set(tags.filter((x) => x !== t)) }, "✕"))), input, h("datalist", { id: "alltags" }, state.sum.tags.map((t) => h("option", { value: t.tag }))));
  };
  show();
  return box;
}
function inBox(i) {
  const box = h("div", { class: "tags" });
  const show = () => box.replaceChildren(...state.sum.collections.map((c) => {
    const on = i.collections.includes(c.id);
    return h("button", { class: "chip", "aria-pressed": String(on), onclick: async () => {
      try { await api.post("/items/bulk", { ids: [i.id], action: on ? "uncollect" : "collect", value: c.id }); i.collections = on ? i.collections.filter((x) => x !== c.id) : [...i.collections, c.id]; dirty = true; show(); } catch (e) { oops(e); }
    } }, c.name);
  }), h("button", { class: "chip plus", onclick: () => newCollection(async (c) => { await api.post("/items/bulk", { ids: [i.id], action: "collect", value: c.id }); i.collections = [...i.collections, c.id]; await refresh(); show(); }) }, icon("plus", 13), "New"));
  show();
  return box;
}
