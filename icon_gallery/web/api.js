// Talks to the server. The session is an HttpOnly cookie, so there is no token to keep here.
export class ApiError extends Error {
  constructor(status, body) {
    super(body?.error?.message || (typeof body?.detail === "string" ? body.detail : `The server answered ${status}.`));
    this.status = status;
    this.code = body?.error?.code;
  }
}

async function call(method, path, body, form) {
  const opt = { method, headers: {}, credentials: "same-origin" };
  if (form) opt.body = form;
  else if (body !== undefined) { opt.headers["Content-Type"] = "application/json"; opt.body = JSON.stringify(body); }
  let r;
  try { r = await fetch("/api/v1" + path, opt); } catch { throw new ApiError(0, { error: { message: "Can't reach the server." } }); }
  const json = await r.json().catch(() => null);
  if (!r.ok) {
    if (r.status === 401 && !path.startsWith("/auth/")) window.dispatchEvent(new Event("signed-out"));
    throw new ApiError(r.status, json);
  }
  return json;
}

export const get = (p) => call("GET", p);
export const post = (p, b = {}) => call("POST", p, b);
export const patch = (p, b) => call("PATCH", p, b);
export const put = (p, b) => call("PUT", p, b);
export const del = (p) => call("DELETE", p);

// POST one picture with its details, reporting progress (fetch can't).
export function addFile(file, fields, onProgress) {
  return new Promise((ok, fail) => {
    const f = new FormData(), x = new XMLHttpRequest();
    for (const [k, v] of Object.entries(fields)) if (v) f.append(k, v);
    f.append("file", file, file.name || "pasted.png");
    x.open("POST", "/api/v1/items");
    x.upload.onprogress = (e) => e.lengthComputable && onProgress(e.loaded / e.total);
    x.onload = () => {
      let b = null; try { b = JSON.parse(x.responseText); } catch { /* not JSON */ }
      x.status >= 200 && x.status < 300 ? ok(b) : fail(new ApiError(x.status, b));
    };
    x.onerror = () => fail(new ApiError(0, { error: { message: "The upload was cut off. The file may be too large." } }));
    x.send(f);
  });
}
