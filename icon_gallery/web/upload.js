// Adding pictures: the file picker, drag and drop, paste, and the tray that shows how it's going.
import * as api from "./api.js";
import { $, h, icon, plural, thumb, oops } from "./ui.js";
import { refresh, render, setParams, state, where } from "./app.js";

const queue = [];
let running = 0, done = 0, failed = 0, dupes = 0;

export function pickFiles() {
  const i = h("input", { type: "file", multiple: true, accept: "image/*,.svg,.icns,.ico,.heic,.heif,.avif" });
  i.addEventListener("change", () => add([...i.files]));
  i.click();
}

// Whatever page you're on says where new pictures go.
function target() {
  const { path } = where(), k = path.match(/^\/kind\/([\w-]+)$/), c = path.match(/^\/collection\/([\w-]+)$/);
  return { kind: k?.[1] || "", collection: c?.[1] || "" };
}

export function add(files) {
  if (!state.me) return;
  const to = target();
  for (const f of files) {
    if (!f.size || f.name.startsWith(".")) continue;
    const bar = h("i"), note = h("small", {}, "waiting");
    const row = h("li", {}, h("span", { class: "mini" }), h("div", {}, h("b", {}, f.name || "Pasted picture"), note, h("div", { class: "prog" }, bar)));
    queue.push({ f, to, row, bar, note });
  }
  if (!queue.length) return;
  tray(); pump();
}

function tray() {
  let ul = $("#tray ul");
  if (!ul) {
    done = failed = dupes = 0;
    ul = h("ul");
    $("#tray").replaceChildren(h("div", { class: "box" }, h("header", {}, h("strong", {}), h("button", { class: "x", "aria-label": "Close", onclick: () => !running && $("#tray").replaceChildren() }, icon("x", 16))), ul));
  }
  for (const j of queue) if (!j.row.isConnected) ul.prepend(j.row);
  headline();
}
function headline() {
  const s = $("#tray header strong"); if (!s) return;
  const left = queue.length + running;
  s.textContent = left ? `Hanging ${plural(left, "picture")}…` : [done ? `${plural(done, "picture")} added` : "", dupes ? `${dupes} already here` : "", failed ? `${failed} failed` : ""].filter(Boolean).join(", ");
  $("#tray").classList.toggle("busy", left > 0);
}

async function pump() {
  while (running < 2 && queue.length) { running++; one(queue.shift()); }
}
async function one(j) {
  try {
    const it = await api.addFile(j.f, j.to, (p) => { j.bar.style.width = p * 100 + "%"; j.note.textContent = p < 1 ? "sending" : "looking at it"; });
    it.existing ? dupes++ : done++;
    $(".prog", j.row).remove();
    $(".mini", j.row).append(h("img", { src: thumb(it), alt: "" }));
    j.note.replaceChildren(it.existing ? "Already here, in " : "Hung in ", h("select", { "aria-label": "Kind of " + it.title, onchange: (e) => api.patch("/items/" + it.id, { kind: e.target.value }).then(() => { refresh(); render(true); }).catch(oops) },
      state.sum.kinds.map((k) => h("option", { value: k.key, selected: k.key === it.kind }, k.name))));
    $("b", j.row).replaceChildren(h("button", { class: "link", onclick: () => setParams({ p: it.id }) }, it.title));
  } catch (e) {
    failed++; j.row.classList.add("bad"); $(".prog", j.row)?.remove(); j.note.textContent = e.message;
  }
  running--; headline(); pump();
  if (!running && !queue.length) { await refresh(); render(true); }
}

export function watchDrops() {
  const zone = $("#dropzone");
  let depth = 0;
  const files = (e) => [...(e.dataTransfer?.types || [])].includes("Files") && state.me;
  addEventListener("dragenter", (e) => {
    if (!files(e)) return;
    depth++; const to = target();
    const name = to.kind ? state.sum?.kinds.find((k) => k.key === to.kind)?.name : to.collection ? state.sum?.collections.find((c) => c.id === to.collection)?.name : "";
    $("span", zone).textContent = name ? "in " + name : "The gallery works out which are icons, wallpapers, frames or images.";
    zone.hidden = false;
  });
  addEventListener("dragleave", () => { if (--depth <= 0) { depth = 0; zone.hidden = true; } });
  addEventListener("dragover", (e) => files(e) && e.preventDefault());
  addEventListener("drop", async (e) => {
    if (!files(e)) return;
    e.preventDefault(); depth = 0; zone.hidden = true;
    const entries = [...e.dataTransfer.items].map((i) => i.webkitGetAsEntry?.()).filter(Boolean);
    add(entries.length ? (await Promise.all(entries.map(walk))).flat() : [...e.dataTransfer.files]);
  });
  addEventListener("paste", (e) => {
    if (/^(INPUT|TEXTAREA)$/.test(document.activeElement?.tagName)) return;
    const got = [...(e.clipboardData?.files || [])].filter((f) => f.type.startsWith("image/"));
    if (got.length) { e.preventDefault(); add(got.map((f) => new File([f], f.name === "image.png" ? `Pasted ${new Date().toLocaleString().replace(/[/:]/g, "-")}.png` : f.name, { type: f.type }))); }
  });
}
// Every picture in a dropped folder.
async function walk(entry) {
  if (entry.isFile) { const f = await new Promise((ok, no) => entry.file(ok, no)).catch(() => null); return f && (/^image\//.test(f.type) || /\.(svg|icns|ico|heic|heif|avif|png|jpe?g|webp)$/i.test(f.name)) ? [f] : []; }
  const reader = entry.createReader(), out = [];
  for (;;) { const part = await new Promise((ok) => reader.readEntries(ok, () => ok([]))); if (!part.length) break; out.push(...(await Promise.all(part.map(walk))).flat()); }
  return out;
}
