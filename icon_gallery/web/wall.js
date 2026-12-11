// The wall: every page that shows pictures side by side.
import * as api from "./api.js";
import { $, confirmBox, dialog, download, field, full, h, icon, oops, plural, thumb, toast } from "./ui.js";
import { go, link, refresh, render, setParams, state, where } from "./app.js";
import { pickFiles } from "./upload.js";

// What's on the wall now; the viewer steps through `items`.
export const wall = { active: false, items: [], total: 0, view: null, more: null };
const PAGE = 120;
const keep = (k, d) => localStorage.getItem("ig." + k) || d;
const PLATFORMS = [["ios", "iOS"], ["android", "Android"], ["mac", "Mac"], ["web", "Web"]];
export const SWATCH = { red: "#E5352B", orange: "#F28A2E", yellow: "#F4CF3A", green: "#3FAE5A", teal: "#2BA6A0", blue: "#3B6FE0", purple: "#8A5BD6", pink: "#EA6AA8", brown: "#7A5236", black: "#0B0B0B", grey: "#8B8B8B", white: "#F5F5F5" };

export const layoutOf = (kind) => state.sum?.kinds.find((k) => k.key === kind)?.layout || "wall";

export async function wallPage(view) {
  const { params } = where();
  const filters = { q: params.get("q"), tag: params.get("tag"), color: params.get("color"), platform: params.get("platform"), sort: params.get("sort") };
  const query = (offset) => "/items?" + new URLSearchParams(Object.entries({ ...view, ...filters, limit: PAGE, offset }).filter(([, v]) => v));
  const [got, sum] = await Promise.all([api.get(query(0)), api.get("/summary")]);
  state.sum = sum;
  if (view.collection && !sum.collections.some((c) => c.id === view.collection)) throw Object.assign(new Error("That collection is gone."), { status: 404 });
  Object.assign(wall, { active: true, items: got.items, total: got.total, view: { ...view }, filters });
  const picked = new Set();
  const layout = view.trash ? "wall" : view.kind ? layoutOf(view.kind) : "wall";
  const grid = h("div", { class: "wall " + layout, "data-shape": keep("shape", "rounded") });
  const add = (items, at) => grid.append(...items.map((i, n) => tile(i, n + at)));
  const root = h("div", { class: "page" }, heading(view, got.total, sum, () => picking(true)), tools(view, filters, sum, layout, grid), grid);

  function tile(i, n) {
    const l = layout === "wall" ? layoutOf(i.kind) : layout;
    const ratio = layout === "icons" || l === "icons" ? 1 : Math.max(0.42, Math.min(i.width / i.height, 3));
    const a = h("a", { class: `tile t-${l}${i.alpha ? " see" : ""}`, href: "#", "data-id": i.id, title: i.title, "aria-label": i.title, style: { "--r": ratio.toFixed(3), "--c": i.palette[0]?.[0] || "#222", "--n": Math.min(n, 24) },
      onclick: (e) => {
        if (picking()) { e.preventDefault(); toggle(i.id, a); } else if (!(e.metaKey || e.ctrlKey || e.shiftKey)) { e.preventDefault(); setParams({ p: i.id }); }
      } },
    h("span", { class: "pic" }, h("img", { src: thumb(i), alt: "", loading: n > 30 ? "lazy" : "eager", decoding: "async", onload: (e) => e.target.classList.add("in"), onerror: (e) => e.target.classList.add("in"), onmouseenter: i.animated ? (e) => { e.target.src = full(i); } : undefined })),
    i.favorite ? icon("heart", 15) : null, h("span", { class: "tick" }, icon("check", 15)), h("span", { class: "cap" }, i.title));
    a.href = link(where().path, { ...Object.fromEntries(where().params), p: i.id });
    return a;
  }

  let choosing = false;
  const bar = h("div", { class: "pickbar", hidden: true });
  root.append(bar);
  function picking(on) {
    if (on === undefined) return choosing;
    choosing = on; picked.clear(); root.classList.toggle("picking", on);
    grid.querySelectorAll(".picked").forEach((x) => x.classList.remove("picked"));
    drawBar();
  }
  function toggle(id, el) { picked.has(id) ? picked.delete(id) : picked.add(id); el.classList.toggle("picked", picked.has(id)); drawBar(); }
  async function act(action, value) {
    const n = (await api.post("/items/bulk", { ids: [...picked], action, value })).changed;
    toast({ delete: "Moved to the trash: ", restore: "Restored: ", destroy: "Deleted for good: " }[action] ? { delete: "Moved to the trash: ", restore: "Restored: ", destroy: "Deleted for good: " }[action] + plural(n, "picture") : `Changed ${plural(n, "picture")}`, "good");
    await refresh(); render(true);
  }
  function drawBar() {
    bar.hidden = !choosing;
    const n = picked.size, off = !n, run = (...a) => () => act(...a).catch(oops);
    const choose = (label, options, on) => h("select", { "aria-label": label, disabled: off, onchange: (e) => e.target.value && on(e.target.value) }, h("option", { value: "" }, label), options.map(([v, t]) => h("option", { value: v }, t)));
    bar.replaceChildren(h("strong", {}, n ? plural(n, "picture") : "Pick some pictures"), h("button", { class: "link", onclick: () => { wall.items.forEach((i) => picked.add(i.id)); grid.querySelectorAll(".tile").forEach((x) => x.classList.add("picked")); drawBar(); } }, "All"), h("span", { class: "gap" }),
      ...(view.trash ? [h("button", { class: "btn", disabled: off, onclick: run("restore") }, "Restore"), h("button", { class: "btn danger", disabled: off, onclick: () => confirmBox(`Delete ${plural(n, "picture")} for good?`, "The files are removed from the server. This can't be undone.", "Delete for good", () => act("destroy")) }, "Delete for good")]
        : [choose("Kind…", sum.kinds.map((k) => [k.key, k.name]), (v) => act("kind", v).catch(oops)),
          choose("Collection…", [...sum.collections.map((c) => [c.id, c.name]), ["+", "New collection…"]], async (v) => { try { if (v === "+") { newCollection(async (c) => act("collect", c.id)); drawBar(); } else await act("collect", v); } catch (e) { oops(e); } }),
          h("button", { class: "btn", disabled: off, onclick: () => { const t = h("input", { placeholder: "neon, minimal" }); dialog("Add tags", field("Tags, with commas", t), [{ label: "Cancel" }, { label: "Add", primary: true, run: () => act("tag", t.value) }]); } }, "Tag"),
          h("button", { class: "btn", disabled: off, onclick: () => download("/api/v1/zip?ids=" + [...picked].join(",")) }, icon("down", 16), "Download"),
          h("button", { class: "btn", disabled: off, onclick: run("delete"), "aria-label": "Move to the trash" }, icon("bin", 16))]),
      h("button", { class: "btn", onclick: () => picking(false) }, "Done"));
  }

  add(got.items, 0);
  if (!got.items.length) grid.replaceWith(nothing(view, filters));
  let loading = false;
  wall.more = async () => {
    if (loading || wall.items.length >= wall.total || !grid.isConnected) return false;
    loading = true;
    try {
      const at = wall.items.length, next = await api.get(query(at)), have = new Set(wall.items.map((i) => i.id)), fresh = next.items.filter((i) => !have.has(i.id));
      wall.total = fresh.length ? next.total : wall.items.length;
      wall.items.push(...fresh); add(fresh, at);
      return fresh.length > 0;
    } finally { loading = false; }
  };
  const end = h("div", { class: "end" });
  root.append(end);
  new IntersectionObserver(async (es) => { if (es.some((e) => e.isIntersecting)) while (await wall.more() && end.getBoundingClientRect().top < innerHeight + 600); }, { rootMargin: "600px" }).observe(end);
  return root;
}

// Changes one tile in place after an edit in the viewer.
export function retile(item) {
  const k = wall.items.findIndex((i) => i.id === item.id);
  if (k >= 0) wall.items[k] = item;
  const t = $(`.tile[data-id="${item.id}"]`);
  if (!t) return;
  t.title = item.title; t.setAttribute("aria-label", item.title); $(".cap", t).textContent = item.title;
  $(":scope > .i-heart", t)?.remove();
  if (item.favorite) t.append(icon("heart", 15));
}
export function untile(id) {
  wall.items = wall.items.filter((i) => i.id !== id); wall.total--;
  $(`.tile[data-id="${id}"]`)?.remove();
}

function heading(view, total, sum, select) {
  const c = view.collection && sum.collections.find((x) => x.id === view.collection);
  const title = c ? c.name : view.kind ? sum.kinds.find((k) => k.key === view.kind)?.name || view.kind : view.favorite ? "Favourites" : view.trash ? "Trash" : "Everything";
  const sub = view.trash ? "Pictures here are deleted for good after 30 days." : c?.note;
  return h("div", { class: "head" }, h("div", {}, h("h1", {}, title, h("small", {}, total)), sub ? h("p", { class: "dim" }, sub) : null),
    h("div", { class: "row" },
      c ? [h("button", { class: "btn ghost", onclick: () => editCollection(c) }, "Edit"), total ? h("button", { class: "btn ghost", onclick: () => download("/api/v1/zip?collection=" + c.id) }, icon("down", 16), "Download all") : null] : null,
      view.trash && total ? h("button", { class: "btn ghost", onclick: () => confirmBox("Empty the trash?", `${plural(total, "picture")} will be deleted from the server. This can't be undone.`, "Delete for good", async () => { await api.del("/trash"); await refresh(); render(true); }) }, "Empty the trash") : null,
      total ? h("button", { class: "btn ghost", onclick: select }, "Select") : null));
}

function tools(view, f, sum, layout, grid) {
  if (view.trash || (!sum.total)) return null;
  const chip = (on, text, set) => h("button", { class: "chip", "aria-pressed": String(!!on), onclick: () => setParams(set) }, text);
  const shape = (v, t) => h("button", { "aria-pressed": String(grid.dataset.shape === v), onclick: (e) => { grid.dataset.shape = v; localStorage.setItem("ig.shape", v); e.target.parentNode.querySelectorAll("button").forEach((b) => b.setAttribute("aria-pressed", String(b === e.target))); } }, t);
  return h("div", { class: "tools" },
    f.q ? chip(true, `“${f.q}” ✕`, { q: "" }) : null, f.tag ? chip(true, `#${f.tag} ✕`, { tag: "" }) : null,
    layout === "icons" ? PLATFORMS.map(([v, t]) => chip(f.platform === v, t, { platform: f.platform === v ? "" : v })) : null,
    sum.favorites && !view.kind && !view.collection ? h("a", { class: "chip", href: view.favorite ? "#/" : "#/favorites", "aria-current": view.favorite ? "page" : undefined }, icon("heart", 14), "Favourites") : null,
    h("div", { class: "dots", role: "group", "aria-label": "Filter by colour" }, sum.colors.map((c) => h("button", { class: "dot", style: { "--c": SWATCH[c.name] }, title: `${c.name} (${c.count})`, "aria-label": c.name, "aria-pressed": String(f.color === c.name), onclick: () => setParams({ color: f.color === c.name ? "" : c.name }) }))),
    h("span", { class: "gap" }),
    layout === "icons" ? h("div", { class: "seg", role: "group", "aria-label": "Icon shape" }, shape("rounded", "Rounded"), shape("circle", "Circle"), shape("raw", "As made")) : null,
    h("select", { class: "sort", "aria-label": "Sort", onchange: (e) => setParams({ sort: e.target.value }) }, [["", "Newest"], ["old", "Oldest"], ["name", "Name"], ["big", "Largest"]].map(([v, t]) => h("option", { value: v, selected: (f.sort || "") === v }, t))));
}

function nothing(view, f) {
  const say = (title, text, ...more) => h("div", { class: "empty" }, h("div", { class: "hook" }, h("i")), h("h2", {}, title), h("p", {}, text), ...more);
  const add = h("button", { class: "btn primary", onclick: pickFiles }, icon("plus", 17), "Add pictures");
  if (f.q || f.tag || f.color || f.platform) return say("Nothing matches", "Try another word or colour.", h("a", { class: "btn", href: "#" + where().path }, "Clear the filters"));
  if (view.trash) return say("The trash is empty", "Deleted pictures wait here for 30 days.");
  if (view.favorite) return say("No favourites yet", "Open a picture and press F, or the heart.");
  const l = view.kind && layoutOf(view.kind);
  return say(view.collection ? "An empty collection" : "A bare wall", view.collection ? "Add pictures here, or pick some elsewhere and choose this collection."
    : l === "icons" ? "Drop app icons here: PNG, SVG, ICNS, ICO, anything." : l === "frames" ? "Drop frames here: picture frames, device bezels, borders. See-through ones can be tried on your pictures."
      : l === "wide" ? "Drop wallpapers here, for phones or desktops." : "Drop pictures anywhere on this page, paste one, or choose files.", add);
}

export function newCollection(then) {
  const n = h("input", { placeholder: "Brutalist icons", maxlength: 80 });
  dialog("New collection", field("Name", n), [{ label: "Cancel" }, { label: "Make it", primary: true, run: async () => { const c = await api.post("/collections", { name: n.value }); await then(c); } }]);
  n.focus();
}
function editCollection(c) {
  const n = h("input", { value: c.name, maxlength: 80 }), t = h("textarea", { rows: 2, value: c.note });
  const d = dialog("Edit collection", h("div", { class: "stack" }, field("Name", n), field("Note", t), h("button", { type: "button", class: "link bad", onclick: () => { d.close(); confirmBox(`Delete “${c.name}”?`, "The pictures stay in your gallery.", "Delete the collection", async () => { await api.del("/collections/" + c.id); await refresh(); go("#/collections"); }); } }, "Delete this collection")),
    [{ label: "Cancel" }, { label: "Save", primary: true, run: async () => { await api.patch("/collections/" + c.id, { name: n.value, note: t.value }); await refresh(); render(true); } }]);
}
