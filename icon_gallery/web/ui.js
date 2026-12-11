// Small DOM helpers. Text is always set as text, never as HTML.
export function h(tag, props = {}, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k === "class") el.className = v;
    else if (k.startsWith("on")) el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === "style" && typeof v === "object") for (const [p, x] of Object.entries(v)) p.startsWith("--") ? el.style.setProperty(p, x) : (el.style[p] = x);
    else if (k in el && !["list", "form", "type"].includes(k) && typeof v !== "string") el[k] = v;
    else if (k === "value") el.value = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  el.append(...kids.flat(Infinity).filter((x) => x !== null && x !== undefined && x !== false));
  return el;
}

export const $ = (s, r = document) => r.querySelector(s);

export function toast(text, kind = "") {
  const t = h("div", { class: "toast " + kind }, text);
  const box = $("#toasts");
  box.popover = "manual"; if (box.matches(":popover-open")) box.hidePopover();
  box.append(t); box.showPopover();   // again each time, so it's above any dialog
  setTimeout(() => t.classList.add("out"), 3600);
  setTimeout(() => t.remove(), 4000);
}
export const oops = (e) => toast(e.message || String(e), "bad");

export function bytes(n) {
  if (n < 1000) return n + " B";
  for (const u of ["KB", "MB", "GB", "TB"]) { n /= 1000; if (n < 1000) return (n < 10 ? n.toFixed(1) : Math.round(n)) + " " + u; }
}
const rtf = new Intl.RelativeTimeFormat(undefined, { numeric: "auto" });
export function ago(sec) {
  if (!sec) return "never";
  const d = sec - Date.now() / 1000, a = Math.abs(d);
  if (a < 60) return "just now";
  if (a < 3600) return rtf.format(Math.round(d / 60), "minute");
  if (a < 86400) return rtf.format(Math.round(d / 3600), "hour");
  if (a < 86400 * 30) return rtf.format(Math.round(d / 86400), "day");
  return new Date(sec * 1000).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" });
}
export const date = (sec) => new Date(sec * 1000).toLocaleString();
export const api1 = "/api/v1/items/";
export const thumb = (i, size = "s") => `${api1}${i.id}/preview/${size}?v=${i.v}`;
// What to show big: the original when browsers can draw it, otherwise the large preview.
export const full = (i) => (["png", "jpg", "webp", "gif", "avif"].includes(i.ext) && i.size < 25e6 ? `${api1}${i.id}/file?v=${i.v}` : thumb(i, "l"));
export const plural = (n, one, many = one + "s") => `${n} ${n === 1 ? one : many}`;
export function download(href) { const a = h("a", { href, download: "" }); document.body.append(a); a.click(); a.remove(); }

const PATHS = {
  heart: "M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78L12 21.23l8.84-8.84a5.5 5.5 0 0 0 0-7.78z", plus: "M12 5v14M5 12h14", search: "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16.5 16.5 21 21",
  down: "M12 4v11M7 11l5 5 5-5M5 20h14", bin: "M5 7h14M9 7V4h6v3M7 7l1 13h8l1-13", left: "M15 5l-7 7 7 7", right: "M9 5l7 7-7 7", x: "M6 6l12 12M18 6 6 18",
  check: "M5 12.5 10 17l9-10", back: "M4 9h10a5 5 0 0 1 0 10H9M8 5 4 9l4 4",
};
export function icon(name, size = 18) {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg"), p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  for (const [k, v] of Object.entries({ viewBox: "0 0 24 24", width: size, height: size, fill: "none", stroke: "currentColor", "stroke-width": 1.8, "stroke-linecap": "round", "stroke-linejoin": "round", "aria-hidden": "true", class: "i i-" + name })) s.setAttribute(k, v);
  p.setAttribute("d", PATHS[name]); s.append(p); return s;
}

export async function copy(text, done = "Copied") {
  try { await navigator.clipboard.writeText(text); } catch {  // plain-HTTP pages have no Clipboard API
    const t = h("textarea", { style: { position: "fixed", opacity: 0 } }); t.value = text;
    document.body.append(t); t.select(); document.execCommand("copy"); t.remove();
  }
  toast(done, "good");
}

export function dialog(title, body, actions = []) {
  const d = h("dialog", { class: "dlg", "aria-label": title });
  const close = () => d.close();
  d.append(h("form", { method: "dialog", class: "dlg-in", onsubmit: (e) => e.preventDefault() },
    h("header", {}, h("h2", {}, title), h("button", { type: "button", class: "x", "aria-label": "Close", onclick: close }, "✕")),
    h("div", { class: "dlg-body" }, body),
    actions.length ? h("footer", {}, actions.map((a) => h("button", {
      type: a.primary ? "submit" : "button", class: "btn " + (a.primary ? "primary" : a.danger ? "danger" : ""),
      onclick: async (e) => {
        e.preventDefault();
        const b = e.currentTarget; b.disabled = true;
        try { if (await a.run?.() !== false) close(); } catch (err) { oops(err); } finally { b.disabled = false; }
      } }, a.label))) : null));
  d.addEventListener("close", () => d.remove());
  d.addEventListener("click", (e) => e.target === d && close());
  document.body.append(d); d.showModal();
  return { el: d, close };
}
export const confirmBox = (title, text, label, run) =>
  dialog(title, h("p", {}, text), [{ label: "Cancel" }, { label, danger: true, run }]);

export function field(label, input, hint) {
  return h("label", { class: "field" }, h("span", {}, label), input, hint ? h("small", {}, hint) : null);
}
export const empty = (title, text, ...more) => h("div", { class: "empty" }, h("img", { src: "icon.svg", alt: "", width: 56, height: 56 }), h("h2", {}, title), h("p", {}, text), ...more);
