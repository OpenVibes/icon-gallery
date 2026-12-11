import * as api from "../api.js";
import { ago, bytes, confirmBox, copy, dialog, field, h, oops, plural, toast } from "../ui.js";
import { go, refresh, render, state } from "../app.js";
import { wall } from "../wall.js";

const LAYOUTS = [["wall", "Mixed sizes"], ["icons", "Small icons"], ["wide", "Large"], ["frames", "Framed, with space around"]];

export async function accountPage() {
  wall.active = false;
  const [keys, sessions, sum] = await Promise.all([api.get("/keys"), api.get("/sessions"), api.get("/summary")]);
  state.sum = sum;
  const cur = h("input", { type: "password", required: true, autocomplete: "current-password" }), nw = h("input", { type: "password", required: true, minlength: 8, autocomplete: "new-password" });
  const row = (k, key) => h("li", {}, h("div", {}, k.name, k.scope === "read" ? h("span", { class: "tag" }, "read only") : null, k.current ? h("span", { class: "tag good" }, "this browser") : null, h("div", { class: "dim small" }, `${k.prefix}… · used ${ago(k.last_used)}`)),
    k.current ? null : h("button", { class: "btn small", onclick: () => confirmBox(key ? `Delete the key “${k.name}”?` : "Sign this device out?", key ? "Anything using it stops working." : "It will have to sign in again.", key ? "Delete" : "Sign out", async () => { await api.del("/keys/" + k.id); render(true); }) }, key ? "Delete" : "Sign out"));
  const section = (title, text, button, ...body) => h("section", {}, h("div", { class: "head" }, h("h2", {}, title), button), text ? h("p", { class: "dim" }, text) : null, ...body);
  return h("div", { class: "page narrow" },
    h("div", { class: "head" }, h("div", {}, h("h1", {}, state.me.name), h("p", { class: "dim" }, state.me.email)), h("button", { class: "btn", onclick: async () => { await api.post("/auth/logout").catch(() => {}); state.me = state.sum = null; go("#/"); render(true); } }, "Sign out")),
    h("div", { class: "facts" }, h("div", {}, h("b", {}, sum.total), plural(sum.total, "picture").replace(/^\d+ /, "")), h("div", {}, h("b", {}, bytes(sum.bytes)), "on your server"), h("a", { href: "#/favorites" }, h("b", {}, sum.favorites), "favourites"), h("a", { href: "#/activity" }, h("b", {}, "Log"), "what changed"), h("a", { href: "#/trash" }, h("b", {}, sum.trash), "in the trash")),
    section("Kinds", "The walls in your top bar. Rename them, change how they hang, or add your own.", h("button", { class: "btn small", onclick: newKind }, "New kind"),
      h("ul", { class: "rows" }, sum.kinds.map((k) => h("li", {}, h("input", { value: k.name, "aria-label": "Name", maxlength: 40, onchange: (e) => save(k, { name: e.target.value }) }), h("select", { "aria-label": "Layout", onchange: (e) => save(k, { layout: e.target.value }) }, LAYOUTS.map(([v, t]) => h("option", { value: v, selected: v === k.layout }, t))),
        h("span", { class: "dim small" }, plural(k.count, "picture")), h("button", { class: "btn small", disabled: k.count > 0, title: k.count ? "Move its pictures first" : "", onclick: () => api.del("/kinds/" + k.key).then(async () => { await refresh(); render(true); }).catch(oops) }, "Remove"))))),
    section("AI access", "A key lets an agent or a script look through your gallery and add to it. Make one per agent.", h("button", { class: "btn small", onclick: newKey }, "New API key"), keys.length ? h("ul", { class: "rows" }, keys.map((k) => row(k, true))) : h("p", { class: "dim small" }, "No keys yet.")),
    section("Signed-in devices", null, sessions.length > 1 ? h("button", { class: "btn small", onclick: () => api.post("/me/signout-all").then((r) => { toast(`Signed out ${plural(r.signed_out, "device")}`, "good"); render(true); }).catch(oops) }, "Sign out everywhere else") : null, h("ul", { class: "rows" }, sessions.map((s) => row(s)))),
    state.me.admin ? section("People", "Everyone you invite gets a gallery of their own; nobody sees anyone else's.", h("button", { class: "btn small", onclick: invite }, "Invite someone")) : null,
    section("Password", null, null, h("form", { class: "stack slim", onsubmit: async (e) => { e.preventDefault(); try { await api.post("/me/password", { current: cur.value, new: nw.value }); toast("Password changed", "good"); render(true); } catch (x) { oops(x); } } },
      field("Current password", cur), field("New password", nw, "At least 8 characters. Other devices are signed out."), h("button", { class: "btn", type: "submit" }, "Change the password"))));
}

const save = (k, body) => api.patch("/kinds/" + k.key, body).then(async () => { toast("Saved", "good"); await refresh(); }).catch((e) => { oops(e); render(true); });

function newKind() {
  const n = h("input", { placeholder: "Film stills", maxlength: 40 }), l = h("select", {}, LAYOUTS.map(([v, t]) => h("option", { value: v }, t)));
  dialog("New kind", h("div", { class: "stack" }, field("Name", n), field("How they hang", l)), [{ label: "Cancel" }, { label: "Add it", primary: true, run: async () => { await api.post("/kinds", { name: n.value, layout: l.value }); await refresh(); render(true); } }]);
}
async function invite() {
  try {
    const r = await api.post("/invites", { role: "member" }), url = `${location.origin}/app/#/invite/${r.token}`;
    dialog("Invite link", h("div", { class: "stack" }, h("p", {}, "Works once, for a week."), h("code", { class: "block" }, url)), [{ label: "Done" }, { label: "Copy", primary: true, run: async () => { await copy(url); return false; } }]);
  } catch (e) { oops(e); }
}
function newKey() {
  const name = h("input", { placeholder: "Claude Code on my laptop" }), scope = h("select", {}, h("option", { value: "full" }, "Look and add"), h("option", { value: "read" }, "Only look"));
  dialog("New API key", h("div", { class: "stack" }, field("Name", name), field("What it can do", scope)), [{ label: "Cancel" }, { label: "Make the key", primary: true, run: async () => {
    const k = await api.post("/keys", { name: name.value || "API key", scope: scope.value });
    const cmd = `claude mcp add --scope user --transport http icon-gallery ${location.origin}/mcp --header "Authorization: Bearer ${k.token}"`;
    dialog("Your new key", h("div", { class: "stack" }, h("p", {}, "Copy it now: it's only shown once."), h("code", { class: "block" }, k.token), h("p", {}, "To connect Claude Code, run:"), h("code", { class: "block" }, cmd)), [{ label: "Done" }, { label: "Copy the command", primary: true, run: async () => { await copy(cmd); return false; } }]);
    render(true);
  } }]);
}
