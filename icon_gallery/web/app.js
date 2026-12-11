import * as api from "./api.js";
import { $, h, icon, oops, toast } from "./ui.js";
import { signIn, firstRun, invite, reset } from "./pages/auth.js";
import { accountPage } from "./pages/account.js";
import { activityPage, collectionsPage } from "./pages/lists.js";
import { wallPage, wall } from "./wall.js";
import { closeViewer, openViewer } from "./viewer.js";
import { pickFiles, watchDrops } from "./upload.js";

export const state = { me: null, sum: null };

// The address after # is "/page/arg?filters"; ?p=<id> opens a picture over whatever page is showing.
export function where() {
  const [path, query = ""] = (location.hash.slice(1) || "/").split("?");
  return { path, params: new URLSearchParams(query) };
}
export function link(path, params) {
  const p = new URLSearchParams(params);
  for (const [k, v] of [...p]) if (!v || v === "undefined") p.delete(k);
  return "#" + path + (p.size ? "?" + p : "");
}
export function go(hash) { if (location.hash === hash) render(true); else location.hash = hash; }
export function setParams(changes, replace = false) {
  const { path, params } = where();
  const hash = link(path, { ...Object.fromEntries(params), ...changes });
  if (replace) { history.replaceState(null, "", hash); render(); } else location.hash = hash;
}
export async function refresh() { state.sum = await api.get("/summary"); topBar(); }

const routes = [
  [/^\/$/, () => wallPage({})],
  [/^\/kind\/([\w-]+)$/, (m) => wallPage({ kind: m[1] })],
  [/^\/collections$/, () => collectionsPage()],
  [/^\/collection\/([\w-]+)$/, (m) => wallPage({ collection: m[1] })],
  [/^\/favorites$/, () => wallPage({ favorite: true })],
  [/^\/trash$/, () => wallPage({ trash: true })],
  [/^\/activity$/, () => activityPage()],
  [/^\/account$/, () => accountPage()],
];

function topBar() {
  if (!state.me || !state.sum) return;
  const { path, params } = where();
  const a = (href, text, n) => h("a", { href: "#" + href, "aria-current": path === href || (href === "/collections" && path.startsWith("/collection/")) ? "page" : undefined }, text, n ? h("small", {}, n) : null);
  const old = $("#q"), typing = old && document.activeElement === old;
  if (typing) return $("nav", $("#top")).replaceChildren(...links());
  function links() {
    return [a("/", "Everything", state.sum.total), ...state.sum.kinds.map((k) => a("/kind/" + k.key, k.name, k.count)), a("/collections", "Collections", state.sum.collections.length)];
  }
  let wait;
  const q = h("input", { id: "q", type: "search", placeholder: "Search", "aria-label": "Search your gallery", value: params.get("q") || "", autocomplete: "off",
    oninput: () => { clearTimeout(wait); wait = setTimeout(() => {
      if (wall.active) setParams({ q: q.value.trim(), p: "" }, true); else if (q.value.trim()) location.hash = link("/", { q: q.value.trim() });
    }, 220); } });
  $("#top").replaceChildren(h("div", { class: "bar" },
    h("a", { class: "brand", href: "#/", "aria-label": "Icon Gallery, everything" }, h("img", { src: "icon.svg", alt: "", width: 28, height: 28 }), h("span", {}, "Icon Gallery")),
    h("nav", { "aria-label": "Main" }, links()),
    h("label", { class: "search" }, icon("search", 16), q, h("kbd", {}, "/")),
    h("button", { class: "btn primary", onclick: pickFiles, title: "Add pictures (U)" }, icon("plus", 17), h("span", {}, "Add")),
    h("a", { class: "me", href: "#/account", "aria-label": "Your account", "aria-current": path === "/account" ? "page" : undefined }, (state.me.name || state.me.email)[0].toUpperCase())));
}

let seq = 0, shown = null;
export async function render(force = false) {
  const mine = ++seq, main = $("#main"), { path, params } = where();
  const special = path.match(/^\/(invite|reset)\/([\w-]+)$/);
  try {
    if (special) { $("#top").replaceChildren(); shown = null; closeViewer(); return main.replaceChildren(special[1] === "invite" ? invite(special[2]) : reset(special[2])); }
    if (!state.me) { state.me = await api.get("/me"); }
    if (!state.sum) state.sum = await api.get("/summary");
  } catch (e) {
    if (e.status !== 401) { main.replaceChildren(h("div", { class: "lonely" }, h("h1", {}, "Can't open the gallery"), h("p", { class: "dim" }, e.message), h("button", { class: "btn", onclick: () => render() }, "Try again"))); return; }
    const s = await api.get("/auth/status").catch(() => ({ has_users: true }));
    $("#top").replaceChildren(); shown = null; closeViewer();
    return main.replaceChildren(s.has_users ? signIn(s.registration_open) : firstRun());
  }
  if (mine !== seq) return;
  topBar();
  const r = routes.find(([re]) => re.test(path));
  if (!r) return go("#/");
  const picture = params.get("p");
  params.delete("p");
  const page = path + "?" + params;
  if (page !== shown || force) {
    const same = shown && shown.split("?")[0] === path;
    try {
      const el = await r[1](path.match(r[0]));
      if (mine !== seq) return;
      shown = page;
      main.replaceChildren(el);
      if (!same) { scrollTo(0, 0); if (!picture) main.focus({ preventScroll: true }); }
    } catch (e) {
      if (mine !== seq || e.status === 401) return;
      shown = null;
      main.replaceChildren(h("div", { class: "lonely" }, h("h1", {}, e.status === 404 ? "Not here" : "Something went wrong"), h("p", { class: "dim" }, e.message), h("a", { class: "btn", href: "#/" }, "Back to the gallery")));
    }
  }
  if (picture) openViewer(picture).catch((e) => { oops(e); setParams({ p: "" }, true); });
  else closeViewer();
}

// ⌘K: jump to a page, a collection or a tag, or search for what was typed
function jump() {
  if ($("dialog[open]") || !state.sum) return;
  const s = state.sum;
  const all = [{ label: "Everything", hash: "#/" }, ...s.kinds.map((k) => ({ label: k.name, sub: `${k.count}`, hash: "#/kind/" + k.key })),
    ...s.collections.map((c) => ({ label: c.name, sub: "collection", hash: "#/collection/" + c.id })), ...s.tags.map((t) => ({ label: "#" + t.tag, sub: `${t.count}`, hash: link("/", { tag: t.tag }) })),
    { label: "Favourites", hash: "#/favorites" }, { label: "Collections", hash: "#/collections" }, { label: "Activity", hash: "#/activity" }, { label: "Trash", hash: "#/trash" }, { label: "Account", hash: "#/account" }];
  let sel = 0, list = all;
  const ul = h("ul", { role: "listbox" }), d = h("dialog", { class: "dlg jumpbox", "aria-label": "Jump to" });
  const input = h("input", { placeholder: "Jump to…", "aria-label": "Jump to", autocomplete: "off" });
  const pick = (i) => { if (list[i]) { d.close(); go(list[i].hash); } };
  const draw = () => { ul.replaceChildren(...list.map((x, i) => h("li", { role: "option", "aria-selected": String(i === sel), onclick: () => pick(i) }, x.label, x.sub ? h("small", {}, x.sub) : null))); ul.children[sel]?.scrollIntoView({ block: "nearest" }); };
  input.addEventListener("input", () => {
    const q = input.value.trim();
    list = all.filter((x) => x.label.toLowerCase().includes(q.toLowerCase()));
    if (q) list.push({ label: `Search for “${q}”`, hash: link("/", { q }) });
    sel = 0; draw();
  });
  input.addEventListener("keydown", (e) => {
    const step = { ArrowDown: 1, ArrowUp: -1 }[e.key];
    if (step) { sel = Math.max(0, Math.min(list.length - 1, sel + step)); draw(); e.preventDefault(); } else if (e.key === "Enter") { pick(sel); e.preventDefault(); }
  });
  d.append(input, ul); d.addEventListener("close", () => d.remove()); d.addEventListener("click", (e) => e.target === d && d.close());
  document.body.append(d); draw(); d.showModal(); input.focus();
}

addEventListener("keydown", (e) => {
  if (!state.me) return;
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") { e.preventDefault(); return jump(); }
  if (e.metaKey || e.ctrlKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName) || $("dialog[open]")) return;
  if (e.key === "/") { e.preventDefault(); $("#q")?.focus(); }
  if (e.key === "u") pickFiles();
});
addEventListener("hashchange", () => render());
addEventListener("signed-out", () => { if (state.me) { state.me = state.sum = null; render(); } });
addEventListener("unhandledrejection", (e) => { if (e.reason?.status !== 401) toast(e.reason?.message || "Something went wrong", "bad"); });
watchDrops();
render();
