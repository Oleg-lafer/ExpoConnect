// @ts-check

/** @typedef {string | number | boolean} ApiScalar */
/** @typedef {Record<string, ApiScalar | ApiScalar[] | null | undefined>} ApiFields */
/** @typedef {{error?: string, message?: string, [key: string]: unknown}} ApiErrorBody */

// ------------------------------------------------------------------ API

class ApiError extends Error {
  /** @param {number} status @param {ApiErrorBody} body */
  constructor(status, body) {
    super((body && body.message) || t('common.error'));
    this.status = status;
    this.body = body || {};
  }
}

/**
 * The workstation runner sets the LSApi address. Static pages can also set it in js/config.js or in ?Api=,
 * which the browser remembers.
 */
const API_URL = (() => {
  const { EXPO_WORKSTATION_API } = /** @type {Window & {EXPO_WORKSTATION_API?: string}} */ (window);
  if (typeof EXPO_WORKSTATION_API === 'string') return new URL(EXPO_WORKSTATION_API, location.href).href;
  /** @param {string} a */
  const allowed = a => {
    if (/^\/(?!\/)/.test(a) || /^[A-Za-z0-9_./-]+\.jsp$/.test(a)) return true;
    try {
      const u = new URL(a, location.href);
      return (u.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(u.hostname))
        || (u.protocol === 'https:' && (u.hostname === 'leadspotting.com' || u.hostname.endsWith('.leadspotting.com')))
        || u.origin === location.origin;
    } catch { return false; }
  };
  let chosen = new URLSearchParams(location.search).get('Api');
  try {
    if (chosen && allowed(chosen)) localStorage.setItem('expo.api', chosen);
    else chosen = localStorage.getItem('expo.api');
  } catch { /* private mode */ }
  if (!chosen || !allowed(chosen)) {
    chosen = typeof EXPO_API === 'string' && EXPO_API ? EXPO_API
      : location.protocol === 'file:' ? (typeof EXPO_API_FROM_DISK === 'string' ? EXPO_API_FROM_DISK : 'http://localhost:8080/lsapi-expo/expoconnect/ExpoConnect.jsp')
      : 'ExpoConnect.jsp';
  }
  return new URL(chosen, location.href).href;
})();

const TOKEN_KEY = 'expo.token';
/** The sign-in token (kept in this browser; sent with every call). */
function token() { try { return localStorage.getItem(TOKEN_KEY); } catch { return null; } }
/** @param {string | null} value */
function setToken(value) { try { if (value) localStorage.setItem(TOKEN_KEY, value); else localStorage.removeItem(TOKEN_KEY); } catch { /* private mode */ } }

/** This page's file name, for "come back here after signing in" (works from disk and under any folder). */
function pageName() { return location.pathname.split('/').pop() || 'index.html'; }

/** The form for one command: Command, Token, Lang, the fields, and Data (JSON) for structured input. */
/** @param {string} command @param {ApiFields} [fields] @param {unknown} [data] */
function commandForm(command, fields = {}, data) {
  const form = new URLSearchParams({ Command: command, Lang: state.lang });
  const tok = token();
  if (tok) form.set('Token', tok);
  for (const [k, v] of Object.entries(fields || {})) if (v != null && v !== '') form.set(k, Array.isArray(v) ? v.join(',') : String(v));
  if (data !== undefined) form.set('Data', JSON.stringify(data));
  return form;
}

/** A public command's address for a link or an image, e.g. apiUrl('GetLogo', { Id: 5 }). */
/** @param {string} command @param {ApiFields} [fields] */
function apiUrl(command, fields = {}) {
  const q = new URLSearchParams({ Command: command });
  for (const [k, v] of Object.entries(fields)) if (v != null) q.set(k, String(v));
  return `${API_URL}?${q}`;
}

/**
 * Runs one command of the ExpoConnect API: api('AcceptMeetingRequest', { id: 12 }, { allowConflict: true }).
 * fields: simple values (ids, filters); data: structured input, sent as JSON in the "Data" field. Sent as a form post,
 * which browsers send to another site without a CORS preflight. Resolves to the command's result; throws ApiError
 * with the error code in err.body.error (and err.body.alternatives etc. for meeting conflicts).
 * @param {string} command
 * @param {ApiFields} [fields]
 * @param {unknown} [data]
 * @param {AbortSignal} [signal]
 */
async function api(command, fields = {}, data, signal) {
  let res;
  let text;
  try {
    res = await fetch(API_URL, { method: 'POST', body: commandForm(command, fields, data), cache: 'no-store', signal });
    text = await res.text();
    signal?.throwIfAborted();
  } catch {
    if (signal?.aborted) throw signal.reason;
    throw new ApiError(0, { message: t('common.networkError') });
  }
  let body = null;
  if (text) { try { body = JSON.parse(text); } catch { body = { message: text }; } }
  if (!res.ok || body?.status !== 'ok') {
    const e = body?.error || {};
    const err = { ...e, error: e.code || body?.errorCode, message: e.message || body?.message };
    const page = pageName();
    // signed out: sign in, then come back to this page (e.g. a table's QR check-in link)
    if (res.status === 401 && page !== 'index.html') {
      setToken(null);
      location.href = `index.html?next=${encodeURIComponent(page + location.search)}`;
    }
    if (res.status === 403 && err.error === 'registrationRequired' && page !== 'register.html') location.href = 'register.html';
    throw new ApiError(res.status, err);
  }
  return body.result;
}

/** Use this for reads that offer a retry. Writes keep waiting for the server's answer. */
/** @param {string} command @param {ApiFields} [fields] @param {AbortSignal} [signal] */
async function readApi(command, fields, signal) {
  const deadline = AbortSignal.timeout(15_000);
  try {
    return await api(command, fields, undefined, signal ? AbortSignal.any([signal, deadline]) : deadline);
  } catch (error) {
    if (error === deadline.reason) throw new ApiError(0, { message: t('common.requestTimeout') });
    throw error;
  }
}

/** @param {string} name */
function markExpo(name) {
  const label = `expo:${name}`;
  performance.clearMarks(label);
  performance.mark(label);
}

/** Runs a command that answers with a file (CSV, calendar) and saves it. */
/** @param {string} command @param {ApiFields} [fields] @param {unknown} [data] */
async function download(command, fields = {}, data) {
  let res;
  try {
    res = await fetch(API_URL, { method: 'POST', body: commandForm(command, fields, data), cache: 'no-store' });
  } catch { showError(new ApiError(0, { message: t('common.networkError') })); return; }
  const cd = res.headers.get('Content-Disposition') || '';
  // a file always comes with a file name; anything else is the API's JSON answer (an error)
  if (!res.ok || !cd) {
    let body = null;
    try { body = await res.json(); } catch { /* not JSON */ }
    showError(new ApiError(res.status, { error: body?.error?.code || body?.errorCode, message: body?.error?.message }));
    return;
  }
  const blob = await res.blob();
  const m = cd.match(/filename\*=UTF-8''([^;]+)/) || cd.match(/filename="([^"]+)"/);
  const name = m ? decodeURIComponent(m[1]) : 'download';
  const url = URL.createObjectURL(blob);
  const a = h('a', { href: url, download: name, style: 'display:none' });
  document.body.append(a);
  a.click();
  setTimeout(() => { URL.revokeObjectURL(url); a.remove(); }, 1000);
}

/** A button that downloads a command's file (used where the pages had plain download links). */
/** @param {string} label @param {string} command @param {ApiFields} [fields] */
function downloadButton(label, command, fields = {}, cls = 'btn btn-outline btn-sm', iconName = 'download') {
  return h('button', { type: 'button', class: cls, onclick: () => download(command, fields) }, icon(iconName, 14), label);
}
