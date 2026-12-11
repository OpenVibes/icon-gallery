import * as api from "../api.js";
import { ago, date, h, icon, oops, plural, thumb, toast } from "../ui.js";
import { go, link, refresh, render, state } from "../app.js";
import { newCollection, wall } from "../wall.js";

export async function collectionsPage() {
  state.sum = await api.get("/summary"); wall.active = false;
  const { collections: cs } = state.sum;
  const make = () => newCollection(async (c) => { await refresh(); go("#/collection/" + c.id); });
  return h("div", { class: "page" }, h("div", { class: "head" }, h("h1", {}, "Collections", h("small", {}, cs.length)), h("button", { class: "btn", onclick: make }, icon("plus", 16), "New collection")),
    cs.length ? h("div", { class: "rooms" }, cs.map((c, n) => h("a", { class: "room", href: "#/collection/" + c.id, style: { "--n": n } },
      h("span", { class: "covers c" + c.covers.length }, c.covers.map((x) => h("img", { src: thumb(x), alt: "", loading: "lazy" }))), h("b", {}, c.name), h("small", {}, plural(c.count, "picture")))))
      : h("div", { class: "empty" }, h("div", { class: "hook" }, h("i")), h("h2", {}, "No collections yet"), h("p", {}, "Group pictures by mood, project or anything else. One picture can be in many."), h("button", { class: "btn primary", onclick: make }, "Make one")));
}

export async function activityPage() {
  const rows = await api.get("/activity?limit=200"); wall.active = false;
  return h("div", { class: "page narrow" }, h("h1", {}, "Activity"), rows.length ? h("ul", { class: "log" }, rows.map((r) => h("li", { class: r.undone ? "off" : "" },
    r.v ? h("img", { src: thumb({ id: r.item_id, v: r.v }), alt: "", width: 44, height: 44, loading: "lazy" }) : h("span", { class: "noimg" }),
    h("div", {}, r.v && !r.deleted ? h("a", { href: link("/", { p: r.item_id }) }, r.title) : h("span", {}, r.title || "A deleted picture"), h("div", { class: "dim small" }, r.action, r.detail ? `: ${r.detail}` : "", r.via !== "web" ? h("span", { class: "tag" }, r.via === "mcp" ? "agent" : r.via) : null, r.undone ? h("span", { class: "tag" }, "undone") : null)),
    h("time", { class: "dim small", title: date(r.at) }, ago(r.at)),
    r.can_undo ? h("button", { class: "btn small", onclick: () => api.post(`/activity/${r.id}/undo`).then(async () => { toast("Undone", "good"); await refresh(); render(true); }).catch(oops) }, "Undo") : h("span")))) : h("p", { class: "dim" }, "Nothing yet. Additions and edits show up here."));
}
