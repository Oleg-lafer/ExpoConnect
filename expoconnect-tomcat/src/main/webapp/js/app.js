// ExpoConnect B2B — shared page code (loaded before each page's own script).
// Pages are plain HTML; all data comes from the Java API, ExpoConnect.jsp (see api() below). The pages work served by
// Tomcat, hosted elsewhere (e.g. S3) or opened from disk: the API address comes from js/config.js or ?Api=.
'use strict';

const LANG_KEY = 'expo.lang';
const APP_ASSET_QUERY = document.currentScript ? new URL(document.currentScript.src).search : '';
let dict = {};

const state = { lang: 'en', me: null, event: null, google: null, account: null, approval: null, rejectionReason: null };

// ------------------------------------------------------------------ i18n

function t(key, params = {}) {
  let s = dict[key] ?? key;
  for (const [k, v] of Object.entries(params)) s = s.split(`{${k}}`).join(v ?? '');
  return s;
}

function storedLang() {
  try { return localStorage.getItem(LANG_KEY); } catch { return null; }
}

/** Loads a script by tag (works from disk too, unlike fetch). */
function loadScript(src) {
  return new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = src;
    s.onload = resolve;
    s.onerror = () => reject(new Error(`Can't load ${src}`));
    document.head.append(s);
  });
}

async function loadLang(lang) {
  if (!window.EXPO_I18N?.[lang]) await loadScript(`i18n/${lang}.js${APP_ASSET_QUERY}`);
  dict = window.EXPO_I18N[lang];
  state.lang = lang;
  document.documentElement.lang = lang;
  document.documentElement.dir = lang === 'he' ? 'rtl' : 'ltr';
}

function applyI18n(root = document) {
  root.querySelectorAll('[data-i18n]').forEach(el => { el.textContent = t(el.dataset.i18n); });
  root.querySelectorAll('[data-i18n-ph]').forEach(el => { el.placeholder = t(el.dataset.i18nPh); });
  root.querySelectorAll('[data-i18n-title]').forEach(el => { el.title = t(el.dataset.i18nTitle); });
}

function switchLang() {
  const next = state.lang === 'he' ? 'en' : 'he';
  try { localStorage.setItem(LANG_KEY, next); } catch { /* private mode */ }
  location.reload();
}

const locale = () => (state.lang === 'he' ? 'he-IL' : 'en-GB');

// ------------------------------------------------------------------ API

class ApiError extends Error {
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
  if (typeof EXPO_WORKSTATION_API === 'string') return new URL(EXPO_WORKSTATION_API, location.href).href;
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
function setToken(value) { try { if (value) localStorage.setItem(TOKEN_KEY, value); else localStorage.removeItem(TOKEN_KEY); } catch { /* private mode */ } }

/** This page's file name, for "come back here after signing in" (works from disk and under any folder). */
function pageName() { return location.pathname.split('/').pop() || 'index.html'; }

/** The form for one command: Command, Token, Lang, the fields, and Data (JSON) for structured input. */
function commandForm(command, fields = {}, data) {
  const form = new URLSearchParams({ Command: command, Lang: state.lang });
  const tok = token();
  if (tok) form.set('Token', tok);
  for (const [k, v] of Object.entries(fields || {})) if (v != null && v !== '') form.set(k, Array.isArray(v) ? v.join(',') : String(v));
  if (data !== undefined) form.set('Data', JSON.stringify(data));
  return form;
}

/** A public command's address for a link or an image, e.g. apiUrl('GetLogo', { Id: 5 }). */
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
async function readApi(command, fields, signal) {
  const deadline = AbortSignal.timeout(15_000);
  try {
    return await api(command, fields, undefined, signal ? AbortSignal.any([signal, deadline]) : deadline);
  } catch (error) {
    if (error === deadline.reason) throw new ApiError(0, { message: t('common.requestTimeout') });
    throw error;
  }
}

function markExpo(name) {
  const label = `expo:${name}`;
  performance.clearMarks(label);
  performance.mark(label);
}

/** Runs a command that answers with a file (CSV, calendar) and saves it. */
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
function downloadButton(label, command, fields = {}, cls = 'btn btn-outline btn-sm', iconName = 'download') {
  return h('button', { type: 'button', class: cls, onclick: () => download(command, fields) }, icon(iconName, 14), label);
}

// ------------------------------------------------------------------ DOM helpers

function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
    else if (k === 'html') el.innerHTML = v; // trusted static markup only (icons)
    else if (v === true) el.setAttribute(k, '');
    else el.setAttribute(k, v);
  }
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

function clear(el) { while (el.firstChild) el.firstChild.remove(); return el; }

const ICONS = {
  search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  left: '<path d="m15 18-6-6 6-6"/>',
  right: '<path d="m9 18 6-6-6-6"/>',
  x: '<path d="M18 6 6 18M6 6l12 12"/>',
  calendar: '<rect x="3" y="4" width="18" height="18" rx="2"/><path d="M16 2v4M8 2v4M3 10h18"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  pin: '<path d="M12 21s-7-6.2-7-11.5A7 7 0 0 1 19 9.5C19 14.8 12 21 12 21z"/><circle cx="12" cy="9.5" r="2.5"/>',
  check: '<path d="M20 6 9 17l-5-5"/>',
  globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"/>',
  menu: '<path d="M4 6h16M4 12h16M4 18h16"/>',
  more: '<circle cx="12" cy="5" r="1.5"/><circle cx="12" cy="12" r="1.5"/><circle cx="12" cy="19" r="1.5"/>',
  download: '<path d="M12 3v12m0 0-4-4m4 4 4-4M4 21h16"/>',
  users: '<circle cx="9" cy="8" r="3.5"/><path d="M2.5 20a6.5 6.5 0 0 1 13 0M16 4.5a3.5 3.5 0 0 1 0 7M21.5 20a6.5 6.5 0 0 0-4-6"/>',
  video: '<rect x="3" y="6" width="13" height="12" rx="2"/><path d="m16 10 5-3v10l-5-3z"/>',
  table: '<rect x="3" y="7" width="18" height="4" rx="1"/><path d="M6 11v8M18 11v8"/>',
  trash: '<path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/>',
  logout: '<path d="M15 4h4v16h-4M10 8l-4 4 4 4M6 12h11"/>',
  spark: '<path d="M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.5 2.5M15.5 15.5 18 18M6 18l2.5-2.5M15.5 8.5 18 6"/>',
  linkedin: '<rect x="3" y="3" width="18" height="18" rx="3"/><path d="M8 10v7M8 7v.01M12 17v-4a2 2 0 0 1 4 0v4M12 10v7"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7.5v.01"/>',
  mail: '<rect x="3" y="5" width="18" height="14" rx="2"/><path d="m3 7 9 6 9-6"/>',
  ban: '<circle cx="12" cy="12" r="9"/><path d="m5.7 5.7 12.6 12.6"/>',
  arrow: '<path d="M5 12h14m-5-5 5 5-5 5"/>',
  warn: '<path d="M12 3.5 2.5 20h19L12 3.5z"/><path d="M12 10v4.5M12 17.5v.01"/>',
  home: '<path d="m3 11 9-7 9 7"/><path d="M5 10v10h5v-6h4v6h5V10"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
  chart: '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/>',
  settings: '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  bell: '<path d="M6 8a6 6 0 1 1 12 0c0 7 3 9 3 9H3s3-2 3-9"/><path d="M10.3 21a1.9 1.9 0 0 0 3.4 0"/>',
  copy: '<rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1"/>',
  upload: '<path d="M12 21V9m0 0-4 4m4-4 4 4M4 3h16"/>',
  link: '<path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7"/><path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7"/>',
  edit: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/>',
  print: '<path d="M6 9V2h12v7"/><rect x="2" y="9" width="20" height="8" rx="2"/><path d="M6 14h12v8H6z"/>',
  star: '<path d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2L12 17.3 6.4 20.2l1.1-6.2L3 9.6l6.2-.9z"/>',
  starFill: '<path fill="currentColor" d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2L12 17.3 6.4 20.2l1.1-6.2L3 9.6l6.2-.9z"/>',
  eyeOff: '<path d="M3 3l18 18M10.6 6.1A9.8 9.8 0 0 1 12 6c5 0 9 6 9 6a17 17 0 0 1-3.2 3.7M6.6 7.6C4.4 9.1 3 12 3 12s4 6 9 6c1.6 0 3-.4 4.3-1.1M9.9 9.9a3 3 0 0 0 4.2 4.2"/>',
  briefcase: '<rect x="3" y="7" width="18" height="13" rx="2"/><path d="M8 7V5a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2M3 13h18"/>',
  note: '<path d="M5 3h10l4 4v14H5z"/><path d="M15 3v4h4M8 12h8M8 16h6"/>',
  qr: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><path d="M14 14h3v3h-3zM20 14v.01M14 20h.01M17 17h4v4h-4"/>',
  map: '<path d="M9 4 3 6v14l6-2 6 2 6-2V4l-6 2z"/><path d="M9 4v14M15 6v14"/>',
  bookmark: '<path d="M6 3h12v18l-6-4-6 4z"/>',
  userPlus: '<circle cx="9" cy="8" r="4"/><path d="M2 21a7 7 0 0 1 14 0M19 8v6M16 11h6"/>',
  shield: '<path d="M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6z"/>',
  chat: '<path d="M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z"/>',
  send: '<path d="M22 2 11 13M22 2l-7 20-4-9-9-4z"/>',
  lock: '<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>',
  wifiOff: '<path d="M2 2l20 20M8.5 16.4a5 5 0 0 1 7 0M5 12.8a10 10 0 0 1 4.2-2.6M19 12.8a10 10 0 0 0-2.4-1.8M1.4 9a15 15 0 0 1 4.4-2.8M22.6 9A15 15 0 0 0 10.7 5M12 20h.01"/>',
  flag: '<path d="M4 22V4M4 4h13l-2 4 2 4H4"/>',
  code: '<path d="m8 18-6-6 6-6M16 6l6 6-6 6"/>',
  history: '<path d="M3 12a9 9 0 1 0 3-6.7L3 8M3 3v5h5M12 7v5l3 2"/>',
};

function icon(name, size = 18) {
  return h('span', {
    class: 'ic', 'aria-hidden': 'true', style: 'display:inline-flex',
    html: `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${ICONS[name] || ''}</svg>`,
  });
}

// ------------------------------------------------------------------ dates (event-local strings)

function parseDay(day) { const [y, m, d] = day.split('-').map(Number); return new Date(Date.UTC(y, m - 1, d)); }
function dayStr(date) { return date.toISOString().slice(0, 10); }
function addDays(day, n) { const d = parseDay(day); d.setUTCDate(d.getUTCDate() + n); return dayStr(d); }
function weekday(day) { return parseDay(day).getUTCDay(); }
function fmtDay(day, opts = { weekday: 'short', day: 'numeric', month: 'short' }) {
  return new Intl.DateTimeFormat(locale(), { timeZone: 'UTC', ...opts }).format(parseDay(day));
}
function fmtLongDay(day) { return fmtDay(day, { weekday: 'long', day: 'numeric', month: 'long' }); }

/** Today's date and current minute in the event's time zone. */
function eventNow(tz) {
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-CA', {
    timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date()).map(p => [p.type, p.value]));
  return { day: `${parts.year}-${parts.month}-${parts.day}`, minutes: Number(parts.hour) * 60 + Number(parts.minute) };
}
function hhmm(minutes) { const m = Math.max(0, Math.min(24 * 60, Math.round(minutes))); return `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`; }
function toMinutes(time) { const [a, b] = time.split(':').map(Number); return a * 60 + b; }
/** Why someone can't sign up for an event right now: not open yet, past the deadline, or closed. */
function registrationClosedText(ev) {
  const fmt = d => fmtDay(d, { day: 'numeric', month: 'long', year: 'numeric' });
  if (ev?.registrationState === 'NOT_YET' && ev.registrationOpens) return t('auth.registrationNotYet', { date: fmt(ev.registrationOpens) });
  if (ev?.registrationCloses && ['OPEN', 'LIVE'].includes(ev.status)) return t('auth.registrationEnded', { date: fmt(ev.registrationCloses) });
  return t('auth.registrationClosed');
}

function eventDatesLabel(ev) {
  const a = parseDay(ev.startDate), b = parseDay(ev.endDate);
  return new Intl.DateTimeFormat(locale(), { timeZone: 'UTC', day: 'numeric', month: 'short', year: 'numeric' }).formatRange
    ? new Intl.DateTimeFormat(locale(), { timeZone: 'UTC', day: 'numeric', month: 'short', year: 'numeric' }).formatRange(a, b)
    : `${fmtDay(ev.startDate)} – ${fmtDay(ev.endDate)}`;
}

// ------------------------------------------------------------------ small components

function avatarEl(p, cls = '') {
  return h('span', { class: `avatar ${cls}`, style: `--c:${p.color || '#1B6EC2'}`, title: p.fullName || p.name || '' }, p.initials || '?');
}

function orgLogoEl(o, cls = 'sq') {
  const url = o.logoUrl || o.orgLogoUrl;
  if (url) return h('span', { class: `avatar logo ${cls}` }, h('img', { src: url, alt: o.name || o.orgName || '', loading: 'lazy' }));
  return h('span', { class: `avatar ${cls}`, style: `--c:${o.color || o.orgColor || '#0B1D3A'}` }, o.initials || (o.name || o.orgName || '?').slice(0, 2).toUpperCase());
}

function personEl(p, sub, cls = '') {
  return h('div', { class: 'person' }, avatarEl(p, cls), h('div', { class: 'who' }, h('b', {}, p.fullName), sub ? h('span', {}, sub) : null));
}

function personSub(p) {
  const org = p.orgName || p.organization?.name;
  return [p.title, org].filter(Boolean).join(' · ');
}

function statusEl(status) { return h('span', { class: `status st-${status}` }, t(`status.${status}`)); }

function catChip(c) { return h('span', { class: 'chip cat', style: `--c:${c.color}` }, c.name); }

function ring(score, cls = '') {
  return h('div', { class: `ring ${cls}`, style: `--p:${score}`, title: `${score}% ${t('discover.match')}` },
    h('span', {}, h('div', {}, String(score), h('small', {}, t('discover.match')))));
}

function loadingEl(text) { return h('div', { class: 'loading' }, h('span', { class: 'spinner' }), text || t('common.loading')); }

function toast(message, kind = '') {
  let host = document.querySelector('.toasts');
  if (!host) { host = h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' }); document.body.append(host); }
  const el = h('div', { class: `toast ${kind}` }, message);
  host.append(el);
  setTimeout(() => el.remove(), kind === 'error' ? 6000 : 3500);
}

function showError(err) { toast(err?.message || t('common.error'), 'error'); }

// ------------------------------------------------------------------ dialogs

let dialogSeq = 0;

function modal({ title, subtitle, wide = false, drawer = false, onClose } = {}) {
  const prevFocus = document.activeElement;
  const titleId = `dlg-title-${++dialogSeq}`;
  const overlay = h('div', { class: `overlay${drawer ? ' drawer-overlay' : ''}` });
  const box = h('div', { class: drawer ? 'drawer' : `dialog${wide ? ' wide' : ''}`, role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': titleId });
  const closeBtn = h('button', { class: 'btn btn-ghost btn-icon', 'aria-label': t('common.close'), onclick: () => close() }, icon('x'));
  const head = h('div', { class: 'dialog-head' },
    h('div', { style: 'flex:1;min-width:0' }, h('h2', { id: titleId }, title || ''), subtitle ? h('p', { class: 'muted' }, subtitle) : null), closeBtn);
  const body = h('div', { class: 'dialog-body' });
  const footer = h('div', { class: 'dialog-foot', hidden: true });
  box.append(head, body, footer);
  overlay.append(box);
  overlay.addEventListener('mousedown', e => { if (e.target === overlay) close(); });
  // keyboard: Escape closes, Tab stays inside the dialog (WCAG 2.4.3 / 2.1.2)
  const isTop = () => { const all = document.querySelectorAll('.overlay'); return all[all.length - 1] === overlay; };
  const onKey = e => {
    if (e.key === 'Escape') { if (isTop()) close(); return; }
    if (e.key !== 'Tab' || !isTop()) return;
    const items = [...box.querySelectorAll('a[href], button:not([disabled]), input:not([disabled]):not([type=hidden]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])')]
      .filter(el => el.offsetParent !== null);
    if (!items.length) return;
    const first = items[0], last = items[items.length - 1];
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  };
  document.addEventListener('keydown', onKey);
  document.body.append(overlay);
  setTimeout(() => closeBtn.focus(), 0);
  function close() {
    overlay.remove();
    document.removeEventListener('keydown', onKey);
    prevFocus?.focus?.();
    onClose?.();
  }
  return {
    close, body, el: box, head,
    setFooter(...nodes) { clear(footer); footer.append(...nodes.flat()); footer.hidden = nodes.flat().length === 0; },
  };
}

function confirmDialog({ title, text, confirmLabel, danger = false, withReason = false }) {
  return new Promise(resolve => {
    let done = false;
    const m = modal({ title, onClose: () => { if (!done) resolve({ ok: false }); } });
    if (text) m.body.append(h('p', { class: 'muted', style: 'margin-bottom:12px' }, text));
    const reason = withReason ? h('textarea', { class: 'input', rows: 2, placeholder: t('meeting.reasonPh') }) : null;
    if (reason) m.body.append(reason);
    m.setFooter(
      h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')),
      h('button', { class: `btn ${danger ? 'btn-danger' : 'btn-primary'}`, onclick: () => { done = true; m.close(); resolve({ ok: true, reason: reason?.value || '' }); } }, confirmLabel || t('common.save')),
    );
  });
}

// ------------------------------------------------------------------ page bootstrap + header

const hang = () => new Promise(() => {});

/**
 * Loads the language and (unless auth: false) who is signed in, sends people to the right page, and draws
 * the header. registering: the page itself handles "already in an event" (joining another event).
 */
async function init(page, { auth = true, registering = false } = {}) {
  const lang = storedLang() || ((navigator.language || 'en').toLowerCase().startsWith('he') ? 'he' : 'en');
  await loadLang(lang === 'he' ? 'he' : 'en');
  if (auth) {
    const me = await api('GetMe');
    state.account = me.account;
    state.event = me.event;
    state.events = me.events || [];
    state.chatUnread = me.chatUnread;
    if (me.registration === 'REQUIRED') {
      state.registration = me;
      if (page === 'settings') {
        // account settings (security, privacy) work before joining any event
        renderHeader(page);
      } else if (me.account.superAdmin) {
        // a super-admin who hasn't opened one of their events yet
        if (page !== 'events' && page !== 'register') { location.replace('events.html'); await hang(); }
        if (page === 'events') renderHeader(page);
      } else if (page !== 'register') {
        location.replace('register.html'); await hang();
      }
    } else {
      state.me = me.participant;
      state.google = me.google;
      state.approval = me.approval;
      state.rejectionReason = me.rejectionReason;
      state.profileComplete = me.profileComplete;
      state.package = me.package || null;
      if (page === 'register' && !registering) { location.replace(landingPage()); await hang(); }
      if (page !== 'register') {
        renderHeader(page);
        // rejected: nothing of the event on any page, only their account settings (security, privacy tools)
        if (isRejected() && page !== 'settings') { await showRejected(); await hang(); }
        renderApprovalBanner();
      }
    }
  }
  applyI18n();
  document.title = `${t(`nav.${page}`) || ''} · ${t('app.name')}`;
  setupPage();
  return state;
}

/** Every page: "skip to content" link, offline banner, and the service worker (offline copy + push). */
function setupPage() {
  const main = document.querySelector('main');
  if (main) {
    if (!main.id) main.id = 'main';
    main.setAttribute('tabindex', '-1');
    if (!document.querySelector('.skip-link')) document.body.prepend(h('a', { class: 'skip-link', href: `#${main.id}` }, t('a11y.skip')));
  }
  // screen readers: a field that has only a placeholder (no <label>) gets it as its accessible name
  const FIELDS = 'input:not([type=hidden]):not([aria-label]), textarea:not([aria-label])';
  const nameOne = el => {
    if (el.closest('label') || el.getAttribute('aria-labelledby') || (el.id && document.querySelector(`label[for="${CSS.escape(el.id)}"]`))) return;
    const ph = el.getAttribute('placeholder');
    if (ph) el.setAttribute('aria-label', ph);
  };
  const nameFields = root => {
    if (root.matches?.(FIELDS)) nameOne(root);
    root.querySelectorAll?.(FIELDS).forEach(nameOne);
  };
  nameFields(document.body);
  new MutationObserver(list => list.forEach(m => m.addedNodes.forEach(n => { if (n.nodeType === 1) nameFields(n); }))).observe(document.body, { childList: true, subtree: true });
  const banner = h('div', { class: 'offline-banner', role: 'status', hidden: navigator.onLine }, icon('wifiOff', 16), h('span', {}, t('offline.banner')));
  document.body.append(banner);
  window.addEventListener('offline', () => { banner.hidden = false; });
  window.addEventListener('online', () => { banner.hidden = true; });
  if ('serviceWorker' in navigator && (location.protocol === 'https:' || (location.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(location.hostname)))) {
    navigator.serviceWorker.register('sw.js').catch(() => { /* offline copy just won't be there */ });
  }
}

/** Opens the chat with someone. */
function openChat(participantId) {
  location.href = `messages.html?with=${participantId}`;
}

/** Event staff: organizer or meeting coordinator (approved). */
function isStaff(p = state.me) {
  return !!p && (p.type === 'ORGANIZER' || p.type === 'COORDINATOR') && (p !== state.me || state.approval === 'APPROVED');
}

function isOrganizer() {
  return !!state.me && state.me.type === 'ORGANIZER' && state.approval === 'APPROVED';
}

/** The page to open after signing in. */
function landingPage() {
  if (!state.me) return state.account?.superAdmin ? 'events.html' : 'register.html';
  return isStaff() ? 'admin.html' : 'home.html';
}

/** Company logo picker: checks type/size in the browser, uploads as a data URL via upload(dataUrl) → {logoUrl}. */
function logoEditor(o, upload) {
  const preview = h('span', {}, orgLogoEl(o));
  const fileIn = h('input', { type: 'file', accept: 'image/png,image/jpeg,image/webp,image/svg+xml', hidden: true, onchange: async e => {
    const file = e.target.files[0];
    if (!file) return;
    if (file.size > 512 * 1024) { toast(t('company.logoTooLarge'), 'error'); return; }
    const dataUrl = await new Promise(res => { const r = new FileReader(); r.onload = () => res(r.result); r.readAsDataURL(file); });
    try {
      const r = await upload(dataUrl);
      clear(preview).append(orgLogoEl({ ...o, logoUrl: r.logoUrl }));
      toast(t('company.logoSaved'), 'ok');
    } catch (err) { showError(err); }
  } });
  return h('div', { class: 'logo-edit' }, preview, h('div', { class: 'stack', style: 'gap:4px' },
    h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => fileIn.click() }, icon('upload', 14), t('company.uploadLogo')),
    h('span', { class: 'small muted' }, t('company.logoHint'))), fileIn);
}

/** Copy to the clipboard (with a fallback for older browsers) and say so. */
async function copyText(text, message) {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const ta = h('textarea', { style: 'position:fixed;opacity:0' }, text);
    document.body.append(ta);
    ta.select();
    try { document.execCommand('copy'); } catch { /* ignore */ }
    ta.remove();
  }
  toast(message || t('common.copied'), 'ok');
}

async function signOut() {
  try { await api('SignOut'); } catch { /* signed out anyway */ }
  setToken(null);
  // the offline copy of this person's data goes too (shared computers at a trade show)
  try { if ('caches' in window) await caches.delete('expo-data'); } catch { /* ignore */ }
  location.href = 'index.html';
}

/** The organizer rejected this registration: the server answers 403 for everything about the event. */
function isRejected() {
  return !!state.me && state.approval === 'REJECTED';
}

/** Replaces the page with the decision: the reason, other events of this account, settings and sign out. */
async function showRejected() {
  // an offline copy from before the rejection must not show the event either
  try { if ('caches' in window) await caches.delete('expo-data'); } catch { /* ignore */ }
  [...document.body.children].forEach(el => { if (!el.matches('.app-header, script')) el.remove(); });
  const others = (state.events || []).filter(e => !e.current);
  document.body.append(h('main', { class: 'page rejected-page' },
    h('section', { class: 'card card-pad rejected-card' },
      h('span', { class: 'rejected-icon' }, icon('ban', 28)),
      h('h1', {}, t('approval.rejectedHeading')),
      h('p', {}, t('approval.rejectedFor', { event: state.event?.name || '' })),
      ...(state.rejectionReason ? [h('p', { class: 'reason', dir: 'auto' }, t('approval.rejectedReason', { reason: state.rejectionReason }))] : []),
      h('p', { class: 'muted' }, t('approval.rejectedNoAccess')),
      h('p', { class: 'muted' }, t('approval.rejected')),
      ...(others.length ? [h('h2', {}, t('header.yourEvents')),
        h('div', { class: 'stack', style: 'gap:8px' }, others.map(e => h('button', { class: 'btn btn-outline', onclick: () => switchEvent(e.participantId) },
          icon('calendar', 16), h('span', { class: 'ellipsis' }, e.eventName))))] : []),
      h('div', { class: 'row wrap', style: 'justify-content:center;margin-top:8px' },
        h('a', { class: 'btn btn-outline', href: 'settings.html' }, icon('lock', 16), t('nav.settings')),
        h('button', { class: 'btn btn-primary', onclick: signOut }, icon('logout', 16), t(state.account?.method === 'demo' ? 'header.switchUser' : 'header.signOut'))),
      h('p', { class: 'small muted' }, t('approval.rejectedData')))));
  applyI18n();
  document.title = `${t('approval.rejectedHeading')} · ${t('app.name')}`;
  setupPage();
}

/** Shown on every page while the organizer has not approved this registration. */
function renderApprovalBanner() {
  if (!state.approval || state.approval === 'APPROVED') return;
  const rejected = state.approval === 'REJECTED';
  const text = rejected
    ? (state.rejectionReason ? t('approval.rejectedReason', { reason: state.rejectionReason }) : t('approval.rejected'))
    : t('approval.pending');
  document.querySelector('.app-header')?.after(h('div', { class: `approval-banner${rejected ? ' rejected' : ''}`, role: 'status' },
    icon(rejected ? 'ban' : 'clock', 18),
    h('div', {}, h('b', {}, t(rejected ? 'approval.rejectedTitle' : 'approval.pendingTitle')), ' ', h('span', {}, text))));
}

const NAV_ICONS = {
  home: 'home', discover: 'search', calendar: 'calendar', meetings: 'clock', profile: 'user', admin: 'chart', event: 'settings', events: 'grid', arrivals: 'userPlus',
  leads: 'note', company: 'briefcase', reports: 'spark',
};

function navItems() {
  const items = [];
  if (state.account?.superAdmin) items.push(['events', 'events.html']);
  if (!state.me || isRejected()) return items;
  if (isStaff()) {
    items.push(['admin', 'admin.html']);
    // coordinators work the entrance desk: of event setup they get only the Arrivals tab
    items.push(isOrganizer() ? ['event', 'event.html'] : ['arrivals', 'event.html#arrivals']);
    items.push(['reports', 'reports.html'], ['discover', 'discover.html'], ['meetings', 'meetings.html']);
  } else {
    items.push(['home', 'home.html'], ['discover', 'discover.html'], ['calendar', 'calendar.html'], ['meetings', 'meetings.html'],
      ['leads', 'leads.html'], ['company', 'company.html']);
  }
  return items;
}

/** The organizer's brand color (event branding): replaces the LeadSpotting blue for buttons, links and highlights. */
function applyBrand(color) {
  if (!color || !/^#[0-9a-f]{6}$/i.test(color)) return;
  const s = document.documentElement.style;
  s.setProperty('--blue', color);
  s.setProperty('--blue-600', `color-mix(in srgb, ${color} 82%, #000)`);
  s.setProperty('--blue-50', `color-mix(in srgb, ${color} 10%, #fff)`);
  s.setProperty('--accent', color);
  s.setProperty('--gradient', `linear-gradient(120deg, ${color} 0%, color-mix(in srgb, ${color} 55%, #0F9D7A) 100%)`);
}

/** 1–5 stars (read only), e.g. on a meeting card. */
function starsEl(n, size = 13) {
  if (!n) return null;
  return h('span', { class: 'stars', title: t('notes.ratingN', { n }), 'aria-label': t('notes.ratingN', { n }) },
    [1, 2, 3, 4, 5].map(i => icon(i <= n ? 'starFill' : 'star', size)));
}

function renderHeader(page) {
  const me = state.me;
  const items = navItems();
  if (state.event?.brandColor) applyBrand(state.event.brandColor);
  const badge = h('span', { class: 'badge', hidden: true });
  const nav = h('nav', { class: 'main-nav', 'aria-label': t('nav.main') },
    items.map(([key, href]) => [key, href, key === page || (key === 'arrivals' && page === 'event')]).map(([key, href, on]) => h('a', { href, class: on ? 'active' : '', 'aria-current': on ? 'page' : null },
      icon(NAV_ICONS[key], 18), h('span', { class: 'lbl' }, t(`nav.${key}`)), key === 'meetings' ? badge : null)));

  const demo = state.account?.method === 'demo';
  const others = (state.events || []).filter(e => !e.current);
  const menuList = h('div', { class: 'menu-list', hidden: true, role: 'menu' },
    h('div', { class: 'menu-account' },
      h('b', {}, demo && !state.account?.superAdmin ? t('header.demoSession') : state.account?.email || ''),
      h('span', {}, t(`header.via.${state.account?.method || 'demo'}`), state.account?.superAdmin ? ` · ${t('header.superAdmin')}` : '')),
    others.length ? h('div', { class: 'menu-section' }, t('header.yourEvents')) : null,
    others.map(e => h('button', { role: 'menuitem', onclick: () => switchEvent(e.participantId) }, icon('calendar', 16),
      h('span', { class: 'ellipsis' }, e.eventName, h('small', { class: 'muted' }, ` · ${t(`type.${e.type}`)}`)))),
    me && !isStaff() && !isRejected() ? h('a', { href: 'profile.html', role: 'menuitem' }, icon('user', 16), t('nav.profile')) : null,
    me && !isRejected() && state.event?.mapUrl ? h('button', { role: 'menuitem', onclick: () => { closeMenus(); mapDialog(); } }, icon('map', 16), t('map.venue')) : null,
    h('a', { href: 'settings.html', role: 'menuitem' }, icon('lock', 16), t('nav.settings')),
    h('button', { onclick: signOut, role: 'menuitem' }, icon('logout'), t(demo ? 'header.switchUser' : 'header.signOut')));
  const who = me || { fullName: state.account?.name || state.account?.email || '', initials: (state.account?.email || '?').slice(0, 2).toUpperCase(), color: '#0B1D3A' };
  const chip = h('button', { class: 'user-chip', 'aria-haspopup': 'true', 'aria-label': t('header.account'), onclick: e => { e.stopPropagation(); closeMenus(menuList); menuList.hidden = !menuList.hidden; } },
    avatarEl(who, 'sm'), h('span', { class: 'who' }, h('b', {}, who.fullName), h('span', {}, me ? t(`type.${me.type}`) : t('header.superAdmin'))));
  document.addEventListener('click', e => { if (!e.target.closest('.menu, .notif')) closeMenus(); });

  const header = h('header', { class: 'app-header' },
    h('a', { class: 'brand', href: landingPage() },
      h('img', { class: 'wordmark', src: 'assets/ls-logo.gif', alt: 'LeadSpotting' }),
      state.event?.logoUrl ? h('img', { class: 'event-logo', src: state.event.logoUrl, alt: state.event.name || '' }) : null,
      h('span', { class: 'product' }, t('app.name'), h('small', {}, state.event?.name || t('header.platform')))),
    items.length ? nav : null,
    h('div', { class: 'header-tools' },
      me && !isRejected() ? chatButton(page) : null,
      me && !isRejected() ? notificationBell() : null,
      h('button', { class: 'btn btn-ghost btn-sm lang-btn', onclick: switchLang, title: 'Language / שפה' }, icon('globe', 16), h('span', { class: 'lbl' }, t('header.otherLanguage'))),
      h('div', { class: 'menu' }, chip, menuList)));
  document.body.prepend(header);
  if (items.length) document.body.classList.add('has-tabbar');

  if (me && !isStaff() && !isRejected()) {
    api('GetDashboard').then(d => {
      if (d.stats.awaitingMe > 0) { badge.textContent = d.stats.awaitingMe; badge.hidden = false; }
    }).catch(() => {});
  }
}

function closeMenus(except) {
  document.querySelectorAll('.menu-list, .notif-panel').forEach(el => { if (el !== except) el.hidden = true; });
}

async function switchEvent(participantId) {
  try {
    const r = await api('SwitchEvent', { participantId });
    location.href = r.next;
  } catch (err) { showError(err); }
}

// ------------------------------------------------------------------ messages (header icon)

function chatButton(page) {
  const count = h('span', { class: 'badge', hidden: true });
  const link = h('a', { class: `btn btn-ghost btn-icon bell${page === 'messages' ? ' active' : ''}`, href: 'messages.html', 'aria-label': t('nav.messages'), title: t('nav.messages') },
    icon('chat', 19), count);
  const renderUnread = unread => {
    count.textContent = unread > 99 ? '99+' : unread;
    count.hidden = !unread;
    link.setAttribute('aria-label', unread ? `${t('nav.messages')} (${unread})` : t('nav.messages'));
  };
  const load = async () => {
    try {
      const r = await api('GetChatUnread');
      renderUnread(r.unread);
    } catch { /* offline */ }
  };
  if (typeof state.chatUnread === 'number') renderUnread(state.chatUnread);
  else load();
  setInterval(() => { if (!document.hidden) load(); }, 30_000);
  window.addEventListener('expo:chat-read', load); // the messages page opened a conversation
  return link;
}

/** While the tab is in the background, a desktop notification (when allowed and no push subscription does it already). */
let lastSeenNotification = null;
function desktopNotify(n) {
  if (!n || n.read || lastSeenNotification === null || n.id <= lastSeenNotification) return;
  if (!document.hidden || !('Notification' in window) || Notification.permission !== 'granted') return;
  try { if (localStorage.getItem('expo.push') === 'on') return; } catch { /* ignore */ }
  try { new Notification('ExpoConnect', { body: n.text, icon: 'assets/small-logo.png', tag: `n${n.id}` }); } catch { /* not supported */ }
}

// ------------------------------------------------------------------ notifications (bell)

function notificationBell() {
  const count = h('span', { class: 'badge', hidden: true });
  const list = h('div', { class: 'notif-list' });
  const panel = h('div', { class: 'notif-panel', hidden: true, role: 'dialog', 'aria-label': t('notif.title') },
    h('div', { class: 'notif-head' }, h('b', {}, t('notif.title')),
      h('button', { class: 'btn btn-ghost btn-sm', onclick: async () => {
        try { await api('MarkAllNotificationsRead'); load(); } catch (err) { showError(err); }
      } }, t('notif.markAll'))),
    list);
  const btn = h('button', { class: 'btn btn-ghost btn-icon bell', 'aria-label': t('notif.title'), 'aria-haspopup': 'true', onclick: e => {
    e.stopPropagation();
    closeMenus(panel);
    panel.hidden = !panel.hidden;
    if (!panel.hidden) load();
  } }, icon('bell', 19), count);

  async function load() {
    try {
      const r = await api('GetNotifications', { limit: 25 });
      count.textContent = r.unread > 99 ? '99+' : r.unread;
      count.hidden = r.unread === 0;
      if (r.items.length) {
        desktopNotify(r.items[0]);
        lastSeenNotification = Math.max(lastSeenNotification ?? 0, r.items[0].id);
      } else if (lastSeenNotification === null) lastSeenNotification = 0;
      if (panel.hidden) return;
      clear(list);
      if (!r.items.length) list.append(h('p', { class: 'empty' }, t('notif.empty')));
      r.items.forEach(n => list.append(h('button', { class: `notif-item${n.read ? '' : ' unread'}`, onclick: async () => {
        panel.hidden = true;
        if (!n.read) { try { await api('MarkNotificationRead', { id: n.id }); } catch { /* ignore */ } }
        load();
        if (n.meetingId) openMeetingDialog(n.meetingId, () => location.reload(), { notes: n.type === 'RATE_MEETING' || n.type === 'FOLLOW_UP_DUE' });
        else if (n.type === 'NEW_REGISTRATION') location.href = 'admin.html#registrations';
        else if (n.type === 'NEW_MESSAGE') location.href = 'messages.html';
        else if (n.type === 'CHAT_REPORT') location.href = 'admin.html#chat-reports';
        else if (n.type === 'DAILY_SUMMARY') location.href = 'home.html';
      } }, icon(NOTIF_ICONS[n.type] || 'info', 16), h('span', { class: 'txt' }, h('span', {}, n.text), h('small', {}, fmtStamp(n.at))))));
    } catch { /* offline: keep the old count */ }
  }
  load();
  setInterval(() => { if (!document.hidden) load(); }, 60_000);
  return h('div', { class: 'notif' }, btn, panel);
}

const NOTIF_ICONS = {
  REQUEST_RECEIVED: 'mail', ACCEPTED: 'check', PROPOSAL_ACCEPTED: 'check', DECLINED: 'ban', PROPOSAL_DECLINED: 'clock', PROPOSAL: 'clock',
  REQUEST_MOVED: 'clock', CANCELLED: 'ban', LOCATION_CHANGED: 'table', BOOKED_FOR_YOU: 'calendar', REQUEST_SENT_FOR_YOU: 'mail', EXPIRED: 'info',
  REMINDER_24H: 'bell', REMINDER_30M: 'bell', EXPIRING: 'warn', NEW_REGISTRATION: 'user', REGISTRATION_APPROVED: 'check', REGISTRATION_REJECTED: 'ban',
  COMPANY_REQUEST: 'briefcase', GUEST_INVITED: 'userPlus', GUEST_ACCEPTED: 'users', GUEST_DECLINED: 'ban', GUEST_REMOVED: 'ban',
  GUEST_TIME_CHANGED: 'clock', TABLE_ASSIGNED: 'table', RATE_MEETING: 'star', FOLLOW_UP_DUE: 'note',
  NEW_MESSAGE: 'chat', CHAT_REPORT: 'flag', DAILY_SUMMARY: 'calendar',
};

/** "2026-11-18 10:30" → "Wed 18 Nov · 10:30" */
function fmtStamp(s) {
  if (!s) return '';
  return `${fmtDay(s.slice(0, 10))} · ${s.slice(11, 16)}`;
}

// ------------------------------------------------------------------ meeting actions (shared)

function meetingTitle(m) {
  return m.subject || t('meeting.noSubject');
}

function locationEl(m) {
  if (!m.locationText) return h('span', { class: 'chip' }, icon('pin', 14), t('meeting.locationLater'));
  if (m.locationType === 'WAITLIST') return h('span', { class: 'chip chip-warn', title: t('waitlist.help') }, icon('clock', 14), m.locationText);
  const ic = m.locationType === 'ONLINE' ? 'video' : m.locationType === 'TABLE' ? 'table' : 'pin';
  if (m.pin) {
    return h('button', { type: 'button', class: 'chip chip-link', title: t('map.show'), onclick: e => { e.stopPropagation(); mapDialog(m.pin, m.locationText); } },
      icon(ic, 14), m.locationText, icon('map', 13));
  }
  return h('span', { class: 'chip' }, icon(ic, 14), m.locationText);
}

/** Small chip for a group meeting: "+2 people". */
function guestsChip(m) {
  const n = (m.guests || []).length;
  if (!n) return null;
  return h('span', { class: 'chip', title: m.guests.map(g => g.person.fullName).join(', ') }, icon('users', 13), t('guests.count', { n }));
}

// ------------------------------------------------------------------ scheduling conflicts

/** True when the meeting clashes with the viewer's schedule (not just a heads-up). */
function hasClash(m) { return (m.conflicts || []).some(c => c.level !== 'INFO'); }

/** List of clashes on a meeting: red = cannot accept, amber = needs confirmation, grey = heads-up. */
function conflictList(conflicts) {
  if (!conflicts?.length) return null;
  return h('ul', { class: 'conflicts', 'aria-label': t('conflict.marker') }, conflicts.map(c =>
    h('li', { class: `conflict cf-${c.level}` }, icon(c.level === 'INFO' ? 'info' : 'warn', 14), h('span', {}, c.text))));
}

/** Asks before accepting a meeting that clashes. Resolves 'accept', 'reschedule' or null. */
function conflictDialog(m, conflicts) {
  return new Promise(resolve => {
    let result = null;
    const slot = m.proposal ? `${fmtDay(m.proposal.date)} · ${m.proposal.start}–${m.proposal.end}` : `${fmtDay(m.date)} · ${m.start}–${m.end}`;
    const d = modal({ title: t('conflict.title'), subtitle: `${m.counterpart.fullName} · ${slot}`, onClose: () => resolve(result) });
    d.body.append(h('p', { class: 'muted', style: 'margin-bottom:10px' }, t('conflict.intro')), conflictList(conflicts),
      h('p', { style: 'margin-top:14px' }, t('conflict.question')));
    const pick = value => { result = value; d.close(); };
    d.setFooter([
      h('button', { class: 'btn btn-ghost', onclick: () => pick(null) }, t('common.cancel')),
      h('span', { class: 'spacer' }),
      m.actions?.reschedule ? h('button', { class: 'btn btn-outline', onclick: () => pick('reschedule') }, icon('clock', 16), t('conflict.propose')) : null,
      h('button', { class: 'btn btn-warn', onclick: () => pick('accept') }, icon('warn', 16), t('conflict.acceptAnyway')),
    ].filter(Boolean));
  });
}

/**
 * No table is free at that time. Choices: propose one of the times when a table is free (one click), meet at the
 * booth (if either company has one) or online instead, pick another time yourself, or accept now and wait for
 * the first table that frees up. Resolves to {time}, 'BOOTH', 'ONLINE', 'reschedule', 'waitlist' or null.
 */
function waitlistDialog(m, alternatives, booth) {
  return new Promise(resolve => {
    let result = null;
    const d = modal({ title: t('waitlist.title'), subtitle: `${m.counterpart.fullName} · ${fmtDay(m.proposal?.date || m.date)} ${m.proposal?.start || m.start}`, onClose: () => resolve(result) });
    const pick = v => { result = v; d.close(); };
    const canMove = !!m.actions?.reschedule;
    d.body.append(h('p', { class: 'muted', style: 'margin-bottom:14px' }, t('waitlist.intro')));
    if (canMove) {
      d.body.append(h('div', { class: 'stack', style: 'gap:6px;margin-bottom:14px' },
        h('b', { class: 'small' }, t(alternatives?.length ? 'waitlist.otherTimes' : 'waitlist.noOtherTimes')),
        alternatives?.length ? h('div', { class: 'row wrap' }, alternatives.map(a => h('button', {
          type: 'button', class: 'btn btn-outline btn-sm', title: t('waitlist.proposeTime', { name: m.counterpart.fullName }),
          onclick: () => pick({ time: a }),
        }, icon('clock', 14), `${fmtDay(a.date)} · ${a.time}`))) : null));
    }
    d.body.append(h('div', { class: 'stack', style: 'gap:6px' },
      h('b', { class: 'small' }, t('waitlist.elsewhere')),
      h('div', { class: 'row wrap' },
        booth ? h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => pick('BOOTH') }, icon('pin', 14), t('waitlist.atBooth', { booth })) : null,
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => pick('ONLINE') }, icon('video', 14), t('waitlist.online')))));
    d.setFooter([
      h('button', { class: 'btn btn-ghost', onclick: () => pick(null) }, t('common.cancel')),
      h('span', { class: 'spacer' }),
      canMove ? h('button', { class: 'btn btn-outline', onclick: () => pick('reschedule') }, icon('clock', 16), t('waitlist.otherTime')) : null,
      h('button', { class: 'btn btn-primary', onclick: () => pick('waitlist') }, icon('table', 16), t('waitlist.accept')),
    ].filter(Boolean));
  });
}

async function acceptMeeting(m, onDone, opts = {}) {
  const clashes = (m.conflicts || []).filter(c => c.level === 'CONFIRM');
  if (clashes.length && !opts.confirmed) {
    const choice = await conflictDialog(m, clashes);
    if (choice === 'reschedule') return runAction('reschedule', m, onDone);
    if (choice !== 'accept') return;
  }
  try {
    const r = await api('AcceptMeetingRequest', { id: m.id },
      { allowConflict: clashes.length > 0, allowWaitlist: !!opts.waitlist, locationPreference: opts.location || null });
    toast(m.role === 'GUEST' ? t('guests.joined') : opts.waitlist ? t('waitlist.accepted')
      : opts.location ? t('waitlist.acceptedElsewhere', { place: r.locationText || t(`location.${opts.location}`) })
      : t(clashes.length ? 'conflict.acceptedMsg' : 'meeting.accepted'), 'ok');
    onDone?.(r);
  } catch (err) {
    // the schedule changed after this page loaded: show the clash now and ask
    if (err.status === 409 && err.body?.error === 'conflictConfirm' && !clashes.length) {
      return acceptMeeting({ ...m, conflicts: err.body.conflicts || [] }, onDone, opts);
    }
    if (err.status === 409 && err.body?.error === 'noTable') {
      const choice = await waitlistDialog(m, err.body.alternatives, err.body.booth);
      if (choice === 'reschedule') return runAction('reschedule', m, onDone);
      if (choice === 'waitlist') return acceptMeeting(m, onDone, { ...opts, confirmed: true, waitlist: true });
      if (choice === 'BOOTH' || choice === 'ONLINE') return acceptMeeting(m, onDone, { ...opts, confirmed: true, location: choice });
      if (choice?.time) {
        // one click: propose that time (a table is free then); the other side answers it
        const r = await api('RescheduleMeeting', { id: m.id }, { date: choice.time.date, time: choice.time.time });
        toast(t('request.proposed', { name: m.counterpart.fullName }), 'ok');
        return onDone?.(r);
      }
      return;
    }
    throw err;
  }
}

/** Buttons for what the current user can do with this meeting. */
function meetingActions(m, onDone, { compact = false, only = null } = {}) {
  const all = m.actions || {};
  const a = only ? Object.fromEntries(Object.entries(all).filter(([k]) => only.includes(k))) : all;
  const btns = [];
  const sm = compact ? ' btn-sm' : '';
  const proposal = m.status === 'RESCHEDULE_PROPOSED';
  const guest = m.role === 'GUEST';
  const blocked = (m.conflicts || []).some(c => c.level === 'BLOCK');
  const clash = hasClash(m);
  if (a.accept) btns.push(h('button', {
    class: `btn btn-primary${sm}`, disabled: blocked, title: blocked ? t('conflict.cannotAccept') : clash ? t('conflict.marker') : null,
    onclick: () => runAction('accept', m, onDone),
  }, icon(clash ? 'warn' : 'check', 16), t(guest ? 'guests.join' : proposal ? 'meeting.acceptNewTime' : 'meeting.accept')));
  if (a.decline) btns.push(h('button', { class: `btn btn-outline${sm}`, onclick: () => runAction('decline', m, onDone) },
    t(guest ? 'guests.notThisTime' : proposal && m.previouslyConfirmed ? 'meeting.keepOriginal' : 'meeting.decline')));
  if (a.checkIn) btns.push(h('button', { class: `btn btn-cta${sm}`, onclick: () => runAction('checkIn', m, onDone) }, icon('check', 16), t('meeting.checkIn')));
  if (a.reschedule) btns.push(h('button', { class: `btn btn-ghost${sm}`, onclick: () => runAction('reschedule', m, onDone) }, icon('clock', 16), t('meeting.reschedule')));
  if (a.cancel && !(guest && a.decline)) {
    const withdraw = m.status === 'PENDING' && m.role === 'REQUESTER';
    btns.push(h('button', { class: `btn btn-danger${sm}`, onclick: () => runAction('cancel', m, onDone) },
      t(guest ? 'guests.leave' : withdraw ? 'meeting.withdraw' : 'meeting.cancel')));
  }
  return btns;
}

async function runAction(action, m, onDone) {
  try {
    if (action === 'accept') {
      await acceptMeeting(m, onDone);
    } else if (action === 'decline') {
      const guest = m.role === 'GUEST';
      const c = await confirmDialog({ title: t(guest ? 'guests.declineTitle' : 'meeting.declineTitle'), withReason: true,
        confirmLabel: t(guest ? 'guests.notThisTime' : 'meeting.decline'), danger: true });
      if (!c.ok) return;
      const r = await api('DeclineMeetingRequest', { id: m.id }, { reason: c.reason });
      toast(t(guest ? 'guests.declinedMsg' : 'meeting.declinedMsg'));
      onDone?.(r);
    } else if (action === 'cancel') {
      const guest = m.role === 'GUEST';
      const c = await confirmDialog({ title: t(guest ? 'guests.leaveTitle' : 'meeting.cancelTitle'), withReason: true,
        confirmLabel: t(guest ? 'guests.leave' : 'meeting.cancel'), danger: true });
      if (!c.ok) return;
      const r = await api('CancelMeeting', { id: m.id }, { reason: c.reason });
      toast(t(guest ? 'guests.leftMsg' : 'meeting.cancelledMsg'));
      onDone?.(r);
    } else if (action === 'checkIn') {
      const r = await api('CheckInMeeting', { id: m.id });
      toast(t('meeting.checkedInMsg'), 'ok');
      onDone?.(r);
    } else if (action === 'reschedule') {
      openRequestDialog({ person: m.counterpart, meeting: m, onDone });
    }
  } catch (err) {
    if (err.status === 409 && err.body?.alternatives?.length && action === 'accept') {
      toast(err.message, 'error');
    } else {
      showError(err);
    }
  }
}

// ------------------------------------------------------------------ request / reschedule dialog

/**
 * Book a meeting with {person} (or propose a new time for {meeting}).
 * Shows the free slots both people share, per event day.
 */
function meetingInviteePicker(onChange) {
  const input = h('input', { class: 'input', type: 'search', autocomplete: 'off',
    'aria-label': t('request.invitee'), placeholder: t('calendar.searchPerson') });
  const selected = h('div', { class: 'row wrap', hidden: true });
  const results = h('div', { class: 'row wrap', role: 'group', 'aria-label': t('request.invitee') });
  const status = h('div', { class: 'small muted', role: 'status' });
  const more = h('button', { type: 'button', class: 'btn btn-outline btn-sm', hidden: true,
    onclick: () => search(nextPage) }, t('common.more'));
  let request;
  let timer;
  let nextPage;

  function cancel() {
    clearTimeout(timer);
    request?.abort();
  }

  async function search(page) {
    cancel();
    const q = input.value.trim();
    if (!q) return;
    const current = request = new AbortController();
    more.hidden = true;
    status.textContent = t('common.loading');
    try {
      const result = await readApi('GetParticipants', { eventId: state.event.id, q, page, size: 12 }, current.signal);
      if (current.signal.aborted) return;
      for (const { participant } of result.items) {
        results.append(h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => choose(participant) },
          avatarEl(participant, 'sm'), h('span', {}, participant.fullName, ' · ', participant.organization.name)));
      }
      nextPage = page + 1;
      more.hidden = !result.hasMore;
      status.textContent = results.childElementCount || result.hasMore ? '' : t('discover.noResults');
    } catch (error) {
      if (current.signal.aborted) return;
      clear(status).append(error.message, ' ',
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => search(page) }, t('common.retry')));
    }
  }

  function choose(person) {
    cancel();
    clear(results);
    clear(status);
    more.hidden = true;
    input.hidden = true;
    clear(selected).hidden = false;
    selected.append(personEl(person, person.organization.name, 'sm'),
      h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => {
        selected.hidden = true;
        input.hidden = false;
        input.value = '';
        input.focus();
        onChange(null);
      } }, t('request.changeInvitee')));
    selected.querySelector('button').focus();
    onChange(person);
  }

  input.addEventListener('input', () => {
    cancel();
    clear(results);
    clear(status);
    more.hidden = true;
    if (input.value.trim()) timer = setTimeout(() => search(0), 200);
  });
  return { element: h('div', { class: 'field' }, h('span', {}, t('request.invitee')), input, selected, status, results, more), input, cancel };
}

function openRequestDialog({ person = null, meeting = null, date = null, time = null, duration = null, onDone, companyMembers = 1 }) {
  if (state.approval && state.approval !== 'APPROVED') {
    toast(t(state.approval === 'REJECTED' ? 'approval.rejectedTitle' : 'approval.cantBook'), 'error');
    return;
  }
  const ev = state.event;
  const reschedule = !!meeting;
  const chooseInvitee = !person;
  const company = person?.organization || (person?.orgId ? { id: person.orgId, name: person.orgName } : null);
  // "meet the company": anyone free from that company, picked by the system (spec 5.4)
  let toCompany = false;
  let name = person?.fullName;
  let availability;
  let picker;
  const m = modal({
    title: t(reschedule ? 'request.rescheduleTitle' : chooseInvitee ? 'request.book' : 'request.title'),
    subtitle: reschedule ? meetingTitle(meeting) : null,
    wide: true,
    onClose: () => { picker?.cancel(); availability?.abort(); },
  });
  const requestKeys = new Map();
  let selDay = date || (meeting ? meeting.date : null);
  let selTime = time;
  let dur = duration || (meeting ? meeting.durationMinutes : ev.defaultDurationMinutes);
  let days = [];
  let location = 'TABLE';
  let submitting = false;

  const errorBox = h('div', { hidden: true });
  const dayTabs = h('div', { class: 'day-tabs', role: 'tablist' });
  const slotsBox = h('div', { class: 'slots' });
  const durSel = h('select', { class: 'input', style: 'width:auto' },
    ev.durations.map(d => h('option', { value: d, selected: d === dur }, t('common.minutes', { n: d }))));
  durSel.addEventListener('change', () => { dur = Number(durSel.value); selTime = null; load(); });

  const subject = h('input', { class: 'input', placeholder: t('request.subjectPh'), maxlength: 120 });
  const message = h('textarea', { class: 'input', rows: 3, placeholder: t('request.messagePh'), maxlength: 1500 });
  const locSeg = h('div', { class: 'seg' }, ['TABLE', 'BOOTH', 'ONLINE'].map(l =>
    h('button', { type: 'button', class: l === location ? 'active' : '', onclick: e => {
      location = l; locSeg.querySelectorAll('button').forEach(b => b.classList.toggle('active', b === e.currentTarget));
      renderSlots();
    } }, t(`location.${l}`))));
  // the picked time has no free table: say what happens, and that the booth or online avoids it
  const tableHint = h('p', { class: 'small table-hint', hidden: true });

  const sendBtn = h('button', { class: 'btn btn-primary', disabled: true, onclick: submit },
    t(reschedule ? 'request.sendProposal' : chooseInvitee ? 'request.sendInvitation' : 'request.send'));

  const whoSeg = !reschedule && company && companyMembers > 1 ? h('div', { class: 'seg wrap-seg', role: 'radiogroup', 'aria-label': t('request.who') },
    [[false, person.fullName.split(' ')[0]], [true, t('request.anyoneFrom', { company: company.name })]].map(([v, label]) => h('button', {
      type: 'button', role: 'radio', class: v === toCompany ? 'active' : '', 'aria-checked': String(v === toCompany),
      onclick: e => {
        toCompany = v;
        name = v ? company.name : person.fullName;
        whoSeg.querySelectorAll('button').forEach(b => { b.classList.toggle('active', b === e.currentTarget); b.setAttribute('aria-checked', String(b === e.currentTarget)); });
        companyHint.hidden = !v;
        selTime = null;
        load();
      },
    }, label))) : null;
  const companyHint = h('p', { class: 'small muted', hidden: true }, t('request.companyHint', { company: company?.name || '', n: companyMembers }));

  if (chooseInvitee) {
    picker = meetingInviteePicker(p => {
      person = p;
      name = p?.fullName;
      selDay = null;
      selTime = null;
      errorBox.hidden = true;
      load();
    });
    setTimeout(() => picker.input.focus(), 0);
  }
  const fields = h('fieldset', { class: 'stack', style: 'border:0;margin:0;padding:0;min-width:0' },
    picker?.element || personEl(person, personSub(person)),
    whoSeg ? h('div', { class: 'field' }, h('span', {}, t('request.who')), whoSeg, companyHint) : null,
    errorBox,
    h('div', { class: 'row wrap', style: 'justify-content:space-between' },
      h('label', { class: 'field' }, h('span', {}, t('request.day'))),
      h('label', { class: 'row' }, h('span', { class: 'muted small' }, t('request.duration')), durSel)),
    dayTabs,
    h('div', { class: 'field' }, h('span', {}, t('request.time')), slotsBox),
    reschedule ? null : h('label', { class: 'field' }, h('span', {}, t('request.subject')), subject),
    reschedule ? null : h('label', { class: 'field' }, h('span', {}, `${t('request.message')} (${t('common.optional')})`), message),
    reschedule ? null : h('div', { class: 'field' }, h('span', {}, t('request.location')), locSeg),
    tableHint);
  m.body.append(fields);
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')), sendBtn);

  async function load() {
    availability?.abort();
    days = [];
    clear(dayTabs);
    clear(slotsBox);
    tableHint.hidden = true;
    sendBtn.disabled = true;
    if (!person) {
      slotsBox.append(h('p', { class: 'small muted' }, t('request.pickInvitee')));
      return;
    }
    const current = availability = new AbortController();
    slotsBox.append(loadingEl());
    try {
      const q = toCompany ? { company: company.id, duration: dur } : { with: person.id, duration: dur, exclude: meeting?.id };
      const result = await readApi('GetAvailability', q, current.signal);
      if (current.signal.aborted) return;
      days = result.days;
      if (!selDay || !days.some(d => d.date === selDay)) {
        selDay = (days.find(d => d.slots.some(s => s.free)) || days[0])?.date;
      }
      if (!days.length) {
        selTime = null;
        clear(slotsBox).append(h('p', { class: 'small muted' }, t('request.noSlots')));
        return;
      }
      renderDays();
      renderSlots();
    } catch (err) {
      if (current.signal.aborted) return;
      clear(slotsBox).append(h('div', { class: 'alert error', role: 'alert' }, err.message, ' ',
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: load }, t('common.retry'))));
    }
  }

  function renderDays() {
    clear(dayTabs);
    for (const d of days) {
      const free = d.slots.filter(s => s.free).length;
      dayTabs.append(h('button', {
        type: 'button', class: `day-tab${d.date === selDay ? ' active' : ''}`, role: 'tab', 'aria-selected': d.date === selDay ? 'true' : 'false',
        onclick: () => { selDay = d.date; selTime = null; renderDays(); renderSlots(); },
      }, fmtDay(d.date), h('small', {}, `${free} ✓`)));
    }
  }

  function slotReason(r) {
    if (!r) return '';
    if (r === 'inPast') return t('request.slot.inPast');
    if (r.startsWith('me:')) return t('request.slot.me');
    if (r === 'them:companyBusy') return t('request.slot.companyBusy', { company: company?.name || '' });
    return t('request.slot.them', { name });
  }

  function renderSlots() {
    const d = days.find(x => x.date === selDay);
    if (!d) return;
    clear(slotsBox);
    const picked = d.slots.find(s => s.free && s.time === selTime);
    if (!picked) selTime = null;
    // a meeting at a table can't get one when every table is taken (booth and online meetings don't need one)
    const tableMatters = location === 'TABLE';
    for (const s of d.slots) {
      // times inside their "open to meet" window are highlighted: they asked for meetings then
      const open = s.free && s.open;
      const full = s.free && s.noTable && tableMatters;
      slotsBox.append(h('button', {
        type: 'button', class: `slot${s.time === selTime ? ' selected' : ''}${open ? ' open' : ''}${full ? ' no-table' : ''}`, disabled: !s.free,
        title: s.free ? `${s.time}–${s.end}${open ? ` · ${t('request.openToMeet', { name })}` : ''}${full ? ` · ${t('request.noTableSlot')}` : ''}` : slotReason(s.reason),
        onclick: () => { selTime = s.time; errorBox.hidden = true; renderSlots(); },
      }, s.time));
    }
    if (d.slots.some(s => s.free && s.open)) {
      slotsBox.append(h('p', { class: 'small', style: 'grid-column:1/-1;color:var(--teal);display:flex;gap:6px;align-items:center' },
        h('i', { class: 'open-dot' }), t('request.openLegend', { name })));
    }
    if (tableMatters && d.slots.some(s => s.free && s.noTable)) {
      slotsBox.append(h('p', { class: 'small muted', style: 'grid-column:1/-1;display:flex;gap:6px;align-items:center' },
        h('i', { class: 'no-table-dot' }), t('request.noTableLegend')));
    }
    if (!d.slots.some(s => s.free)) slotsBox.append(h('p', { class: 'muted small', style: 'grid-column:1/-1' }, t('request.noSlots')));
    tableHint.hidden = !(picked?.noTable && tableMatters);
    tableHint.textContent = tableHint.hidden ? '' : t(reschedule ? 'request.noTablePickedMove' : 'request.noTablePicked', { time: selTime });
    sendBtn.disabled = submitting || !picked;
  }

  function showConflict(err) {
    clear(errorBox).hidden = false;
    const alts = err.body?.alternatives || [];
    errorBox.append(h('div', { class: 'alert error' }, err.message,
      alts.length ? h('div', { style: 'margin-top:8px' }, h('div', { class: 'small' }, err.body.hint),
        h('div', { class: 'row wrap', style: 'margin-top:6px' }, alts.map(a => h('button', {
          class: 'btn btn-outline btn-sm', type: 'button',
          onclick: () => { selDay = a.date; selTime = a.time; errorBox.hidden = true; load(); },
        }, `${fmtDay(a.date)} · ${a.time}`)))) : null));
  }

  async function submit() {
    if (submitting || !person || !selDay || !selTime) return;
    submitting = true;
    sendBtn.disabled = true;
    fields.disabled = true;
    errorBox.hidden = true;
    try {
      let r;
      if (reschedule) {
        r = await api('RescheduleMeeting', { id: meeting.id }, { date: selDay, time: selTime, durationMinutes: dur });
        toast(r.status === 'PENDING' ? t('request.moved') : t('request.proposed', { name }), 'ok');
      } else {
        const data = {
          recipientId: toCompany ? null : person.id, organizationId: toCompany ? company.id : null, date: selDay, time: selTime,
          durationMinutes: dur, subject: subject.value, message: message.value, locationPreference: location,
        };
        const payload = JSON.stringify(data);
        if (!requestKeys.has(payload)) {
          requestKeys.set(payload, crypto.randomUUID ? crypto.randomUUID() : String(Date.now() + Math.random()));
        }
        r = await api('RequestMeeting', { idempotencyKey: requestKeys.get(payload) }, data);
        toast(toCompany ? t('request.sentCompany', { name: r.recipient.fullName, company: company.name }) : t('request.sent', { name }), 'ok');
      }
      if (m.el.isConnected) m.close();
      onDone?.(r);
    } catch (err) {
      if (err.status === 409 && m.el.isConnected) {
        selTime = null;
        showConflict(err);
        load();
      } else {
        showError(err);
      }
    } finally {
      submitting = false;
      fields.disabled = false;
      sendBtn.disabled = !selTime;
    }
  }

  load();
  return m;
}

// ------------------------------------------------------------------ SalesBrief drawer

async function openBrief(participantId, { title } = {}) {
  const m = modal({ title: title || t('brief.title'), drawer: true });
  m.body.append(loadingEl(t('brief.loading')));
  try {
    const data = await api('GetSalesBrief', { participantId });
    clear(m.body).append(briefContent(data));
  } catch (err) {
    clear(m.body).append(h('div', { class: 'alert error' }, err.message));
  }
  return m;
}

function briefContent(data) {
  const info = data.info || {};
  const p = info.person || {};
  const c = info.company || null;
  const b = info.brief || null;
  const src = info.source;
  const wrap = h('div', { class: 'stack' });

  const tag = src === 'salesbrief'
    ? h('span', { class: 'source-tag live' }, icon('check', 14), t('brief.source.salesbrief'))
    : h('span', { class: 'source-tag sample' }, icon('info', 14), src === 'sample' ? t('brief.source.sample') : t(`brief.source.${src}`));
  wrap.append(h('div', {}, tag));
  if (src === 'notFound' || src === 'error') return wrap;

  const photo = p.imageUrl
    ? h('img', { class: 'photo', src: p.imageUrl, alt: '', referrerpolicy: 'no-referrer', loading: 'lazy' })
    : h('span', { class: 'avatar lg', style: '--c:#1B6EC2' }, (p.name || '?').split(/\s+/).map(x => x[0]).slice(0, 2).join(''));
  wrap.append(h('div', { class: 'brief-hero' }, photo,
    h('div', { style: 'min-width:0' },
      h('h2', {}, p.name || ''),
      h('div', { class: 'muted' }, [p.role, c?.name].filter(Boolean).join(' · ')),
      p.location ? h('div', { class: 'muted small' }, icon('pin', 13), ' ', p.location) : null,
      info.linkedinUrl ? h('a', { href: info.linkedinUrl, target: '_blank', rel: 'noopener', class: 'small' }, icon('linkedin', 14), ' ', t('brief.openLinkedin')) : null)));

  if (p.email) wrap.append(h('div', { class: 'row small' }, icon('mail', 15), h('a', { href: `mailto:${p.email}` }, p.email)));
  else if (!data.emailVisible) wrap.append(h('div', { class: 'muted small row' }, icon('mail', 15), t('brief.emailHidden')));

  if (p.summary) wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.summary')), h('p', {}, p.summary)));

  if (b && (b.painPoints?.length || b.iceBreaker || b.talkingPoints || b.commonGrounds)) {
    wrap.append(h('div', { class: 'prep' },
      h('h3', { class: 'row' }, icon('spark', 16), t('brief.prep')),
      b.painPoints?.length ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.pains')), h('ul', {}, b.painPoints.map(x => h('li', {}, x)))) : null,
      b.iceBreaker ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.iceBreaker')), h('p', {}, b.iceBreaker)) : null,
      b.talkingPoints ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.talk')), h('p', {}, b.talkingPoints)) : null,
      b.commonGrounds ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.commonGrounds')), h('p', {}, b.commonGrounds)) : null));
  }

  const personRows = [['brief.role', p.role], ['brief.tenure', p.tenure], ['brief.seniority', p.seniority], ['brief.location', p.location], ['brief.education', p.education]]
    .filter(([, v]) => v);
  if (personRows.length || p.pastExperience) {
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.person')),
      h('dl', { class: 'kv' }, personRows.map(([k, v]) => [h('dt', {}, t(k)), h('dd', {}, v)])),
      p.pastExperience ? h('div', { style: 'margin-top:10px' }, h('b', { class: 'small' }, t('brief.experience')),
        h('ul', { style: 'margin:4px 0 0;padding-inline-start:18px' }, p.pastExperience.replace(/\.$/, '').split(/;\s*/).map(x => h('li', {}, x)))) : null));
  }

  if (c) {
    const rows = [['brief.industry', c.industry], ['brief.size', c.size], ['brief.location', c.location], ['brief.founded', c.founded],
      ['brief.audience', c.audience], ['brief.businessModel', c.businessModel], ['brief.maturity', c.maturity], ['brief.funding', c.funding],
      ['brief.clients', c.leadingClients], ['brief.techStack', c.techStack]].filter(([, v]) => v);
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.company')),
      h('div', { class: 'row', style: 'margin-bottom:8px' },
        c.logoUrl ? h('img', { class: 'company-logo', src: c.logoUrl, alt: '', referrerpolicy: 'no-referrer', loading: 'lazy' }) : null,
        h('div', {}, h('b', {}, c.name), c.linkedinUrl ? h('div', {}, h('a', { href: c.linkedinUrl, target: '_blank', rel: 'noopener', class: 'small' }, t('brief.openLinkedin'))) : null)),
      c.description ? h('p', { class: 'muted', style: 'margin-bottom:8px' }, c.description) : null,
      rows.length ? h('dl', { class: 'kv' }, rows.map(([k, v]) => [h('dt', {}, t(k)), h('dd', {}, v)])) : null));
  }

  if (b && (b.personalPostSummary || b.personalPosts?.length || b.companyPostSummary || b.companyPosts?.length)) {
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.posts')),
      b.personalPostSummary ? h('p', { class: 'small' }, b.personalPostSummary) : null,
      (b.personalPosts || []).slice(0, 3).map(x => h('div', { class: 'post small' }, x)),
      b.companyPostSummary || b.companyPosts?.length ? h('b', { class: 'small', style: 'display:block;margin-top:10px' }, t('brief.companyPosts')) : null,
      b.companyPostSummary ? h('p', { class: 'small' }, b.companyPostSummary) : null,
      (b.companyPosts || []).slice(0, 3).map(x => h('div', { class: 'post small' }, x))));
  }
  return wrap;
}

// ------------------------------------------------------------------ meeting details dialog (home / meetings)

async function openMeetingDialog(id, onChange, { notes = false } = {}) {
  // changes made inside (guests, notes) refresh the page once the dialog closes
  let changed = false;
  const m = modal({ title: t('meeting.noSubject'), wide: true, onClose: () => { if (changed) onChange?.(); } });
  m.body.append(loadingEl());
  const reload = async () => {
    const data = await api('GetMeeting', { id });
    const mt = data.meeting;
    m.head.querySelector('h2').textContent = meetingTitle(mt);
    const refresh = () => { changed = true; reload().catch(showError); };
    clear(m.body).append(meetingDetails(mt, data.history, refresh));
    const done = r => { changed = false; m.close(); onChange?.(r); };
    m.setFooter(
      downloadButton(t('meeting.ics'), 'GetMeetingIcs', { id: mt.id }, 'btn btn-ghost'),
      h('span', { class: 'spacer' }),
      meetingActions(mt, done));
    return mt;
  };
  try {
    const mt = await reload();
    if (notes && mt.actions?.notes) noteDialog(mt, () => { changed = true; reload().catch(showError); });
  } catch (err) {
    clear(m.body).append(h('div', { class: 'alert error' }, err.message));
  }
}

function meetingDetails(mt, history = [], onChange) {
  const box = h('div', { class: 'stack' });
  box.append(h('div', { class: 'row wrap' }, statusEl(mt.status),
    mt.role === 'GUEST' ? h('span', { class: 'chip' }, icon('userPlus', 13), t(mt.awaitingMe ? 'guests.invitedYou' : 'guests.youJoin')) : null,
    mt.awaitingMe && mt.role !== 'GUEST' ? h('span', { class: 'chip' }, t('meeting.awaitingYou')) : null,
    mt.awaitingThem ? h('span', { class: 'chip' }, t('meeting.awaitingThem', { name: mt.counterpart.fullName })) : null,
    mt.viaCompany ? h('span', { class: 'chip', title: t('company.viaHelp') }, icon('briefcase', 13), t(mt.role === 'RECIPIENT' ? 'company.picked' : 'company.via')) : null,
    mt.bookedByName ? h('span', { class: 'chip' }, icon('calendar', 13), t('meeting.bookedBy', { name: mt.bookedByName })) : null));
  box.append(h('div', { class: 'row' }, icon('clock', 16), `${fmtLongDay(mt.date)} · ${mt.start}–${mt.end}`));
  const clashes = conflictList(mt.conflicts);
  if (clashes) box.append(clashes);
  if (mt.proposal) {
    box.append(h('div', { class: 'alert info' }, mt.proposal.byMe
      ? t('meeting.proposalByMe', { day: fmtDay(mt.proposal.date), start: mt.proposal.start })
      : t('meeting.proposalBy', { name: mt.proposal.byName, day: fmtDay(mt.proposal.date), start: mt.proposal.start })));
  }
  box.append(h('div', { class: 'row wrap' }, locationEl(mt)));
  if (mt.locationType === 'WAITLIST') box.append(h('p', { class: 'small muted' }, t('waitlist.help')));
  const people = mt.role === 'ORGANIZER' || mt.role === 'COMPANY' || mt.role === 'GUEST' ? [mt.requester, mt.recipient] : [mt.counterpart];
  box.append(h('div', { class: 'row wrap', style: 'gap:18px' }, people.map(p => h('div', { class: 'row wrap' }, personEl(p, personSub(p)),
    h('button', { class: 'btn btn-outline btn-sm', onclick: () => openBrief(p.id, { title: t('meeting.brief') }) }, icon('linkedin', 14), t('discover.brief')),
    state.me && p.id !== state.me.id ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openChat(p.id) }, icon('chat', 14), t('chat.message')) : null))));
  // group meeting: the other people in it
  if (mt.guests?.length || mt.actions?.addGuest) {
    const list = h('div', { class: 'guests' }, (mt.guests || []).map(g => h('div', { class: 'guest-row' },
      personEl(g.person, personSub(g.person), 'sm'),
      h('span', { class: `chip small ${g.accepted ? 'chip-ok' : ''}` }, icon(g.accepted ? 'check' : 'clock', 12), t(g.accepted ? (g.checkedIn ? 'guests.checkedIn' : 'guests.accepted') : 'guests.invited')),
      mt.actions?.addGuest || mt.role === 'ORGANIZER' ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('guests.remove'), 'aria-label': t('guests.remove'), onclick: async () => {
        const c = await confirmDialog({ title: t('guests.removeTitle', { name: g.person.fullName }), confirmLabel: t('guests.remove'), danger: true });
        if (!c.ok) return;
        try { await api('RemoveMeetingGuest', { id: mt.id, participantId: g.person.id }); toast(t('guests.removed')); onChange?.(); } catch (err) { showError(err); }
      } }, icon('x', 14)) : null)));
    box.append(h('div', {}, h('div', { class: 'section-title row', style: 'justify-content:space-between' }, h('span', {}, t('guests.title')),
      mt.actions?.addGuest ? h('button', { class: 'btn btn-outline btn-sm', onclick: () => guestDialog(mt, onChange) }, icon('userPlus', 14), t('guests.add')) : null),
    mt.guests?.length ? list : h('p', { class: 'small muted' }, t('guests.none'))));
  }
  if (mt.message) box.append(h('div', {}, h('div', { class: 'section-title' }, t('meeting.message')), h('p', {}, mt.message)));
  // my private notes, rating and lead (spec 12)
  if (mt.actions?.notes) {
    const notesBox = h('div', { class: 'notes-box' }, loadingEl());
    box.append(h('div', {}, h('div', { class: 'section-title row', style: 'gap:6px' }, icon('note', 14), t('notes.title'),
      h('span', { class: 'small muted', style: 'font-weight:400;text-transform:none;letter-spacing:0' }, `· ${t('notes.private')}`)), notesBox));
    api('GetMeetingNote', { id: mt.id }).then(r => {
      const n = r.note;
      clear(notesBox).append(n
        ? h('div', { class: 'stack', style: 'gap:6px' },
          h('div', { class: 'row wrap' }, starsEl(n.rating, 15), n.interest ? h('span', { class: 'chip' }, t(`notes.interest.${n.interest}`)) : null,
            h('span', { class: `chip lead-${n.leadStatus}` }, t(`lead.status.${n.leadStatus}`)),
            n.followUpDate ? h('span', { class: `chip ${n.followUpDue ? 'chip-warn' : ''}` }, icon('clock', 12), `${t('notes.followUpOn')} ${fmtDay(n.followUpDate)}`) : null),
          n.notes ? h('p', { class: 'small', style: 'white-space:pre-wrap', dir: 'auto' }, n.notes) : null,
          n.followUp ? h('p', { class: 'small' }, h('b', {}, `${t('notes.next')}: `), h('span', { dir: 'auto' }, n.followUp)) : null,
          h('div', {}, h('button', { class: 'btn btn-outline btn-sm', onclick: () => noteDialog(mt, onChange) }, icon('edit', 14), t('notes.edit'))))
        : h('div', { class: 'row wrap', style: 'justify-content:space-between' }, h('span', { class: 'small muted' }, t('notes.empty')),
          h('button', { class: 'btn btn-primary btn-sm', onclick: () => noteDialog(mt, onChange) }, icon('star', 14),
            t(new Date(mt.startAt) <= new Date() ? 'notes.rate' : 'notes.prepare'))));
    }).catch(() => clear(notesBox));
  }
  if (mt.cancelReason) box.append(h('p', { class: 'muted' }, t('meeting.reasonLabel', { reason: mt.cancelReason })));
  if (history.length) {
    box.append(h('div', {}, h('div', { class: 'section-title' }, t('meeting.history')),
      h('ul', { class: 'small', style: 'margin:0;padding-inline-start:18px' }, history.map(x => h('li', {},
        `${x.at.slice(5)} · ${t(`history.${x.action}`)} · ${x.actorName || t('history.system')}`,
        x.newStart && x.oldStart ? ` (${x.oldStart.slice(11)} → ${x.newStart.slice(11)})` : '',
        x.note ? ` — ${x.note}` : '')))));
  }
  return box;
}

// ------------------------------------------------------------------ meeting notes, rating and lead (spec 12)

const LEAD_STATUSES = ['NEW', 'IN_PROGRESS', 'OPPORTUNITY', 'CLOSED', 'NOT_RELEVANT'];

/** Write or edit my private note on a meeting: rating (once it started), interest, notes, follow-up and lead status. */
async function noteDialog(mt, onSaved) {
  const d = modal({ title: t('notes.title'), subtitle: `${mt.role === 'GUEST' || mt.role === 'COMPANY' ? `${mt.requester.fullName} & ${mt.recipient.fullName}` : mt.counterpart.fullName} · ${fmtDay(mt.date)} ${mt.start}`, wide: true });
  d.body.append(loadingEl());
  let n = null;
  try { n = (await api('GetMeetingNote', { id: mt.id })).note; } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); return; }
  const started = new Date(mt.startAt) <= new Date();
  let rating = n?.rating || 0;
  let interest = n?.interest || '';
  const starBox = h('div', { class: 'star-input', role: 'radiogroup', 'aria-label': t('notes.rating') });
  const drawStars = () => {
    clear(starBox).append(...[1, 2, 3, 4, 5].map(i => h('button', { type: 'button', role: 'radio', 'aria-checked': String(i === rating), class: i <= rating ? 'on' : '',
      title: t('notes.ratingN', { n: i }), 'aria-label': t('notes.ratingN', { n: i }), disabled: !started,
      onclick: () => { rating = rating === i ? 0 : i; drawStars(); } }, icon(i <= rating ? 'starFill' : 'star', 24))));
  };
  drawStars();
  const intSeg = h('div', { class: 'seg' }, ['LOW', 'MEDIUM', 'HIGH'].map(k => h('button', { type: 'button', class: k === interest ? 'active' : '',
    onclick: e => { interest = interest === k ? '' : k; intSeg.querySelectorAll('button').forEach(b => b.classList.toggle('active', b === e.currentTarget && interest === k)); } },
    t(`notes.interest.${k}`))));
  const notes = h('textarea', { class: 'input', rows: 4, maxlength: 4000, placeholder: t('notes.notesPh') }, n?.notes || '');
  const discovered = h('input', { class: 'input', maxlength: 1000, value: n?.discoveredInterests || '', placeholder: t('notes.discoveredPh') });
  const followUp = h('input', { class: 'input', maxlength: 1000, value: n?.followUp || '', placeholder: t('notes.followUpPh') });
  const followUpDate = h('input', { class: 'input', type: 'date', value: n?.followUpDate || '' });
  const status = h('select', { class: 'input' }, LEAD_STATUSES.map(s => h('option', { value: s, selected: s === (n?.leadStatus || 'NEW') }, t(`lead.status.${s}`))));
  const value = h('input', { class: 'input', type: 'number', min: 0, step: 1000, value: n?.estimatedValue ?? '', placeholder: '0' });
  const currency = h('select', { class: 'input', style: 'width:auto' }, ['EUR', 'USD', 'ILS', 'GBP'].map(c => h('option', { value: c, selected: c === (n?.currency || 'EUR') }, c)));
  const fld = (label, control, hint) => h('label', { class: 'field' }, h('span', {}, label), control, hint ? h('span', { class: 'hint small muted' }, hint) : null);
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.replaceChildren(h('div', { class: 'stack', style: 'gap:14px' },
    h('p', { class: 'small muted row', style: 'gap:6px' }, icon('shield', 14), t('notes.privacy')),
    h('div', { class: 'form-grid' },
      h('div', { class: 'field' }, h('span', {}, t('notes.rating')), starBox, started ? null : h('span', { class: 'hint small muted' }, t('notes.rateLater'))),
      h('div', { class: 'field' }, h('span', {}, t('notes.interest')), intSeg),
      h('div', { class: 'full' }, fld(t('notes.notes'), notes)),
      h('div', { class: 'full' }, fld(t('notes.discovered'), discovered)),
      fld(t('notes.followUp'), followUp), fld(t('notes.followUpDate'), followUpDate),
      fld(t('lead.status'), status), h('div', { class: 'field' }, h('span', {}, t('lead.value')), h('div', { class: 'row', style: 'gap:6px;flex-wrap:nowrap' }, value, currency))),
    err));
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    try {
      await api('SaveMeetingNote', { id: mt.id }, {
        rating: started ? rating : undefined, interest, notes: notes.value, discoveredInterests: discovered.value, followUp: followUp.value,
        followUpDate: followUpDate.value, leadStatus: status.value, estimatedValue: value.value === '' ? 0 : Number(value.value), currency: currency.value,
      });
      d.close();
      toast(t('notes.saved'), 'ok');
      onSaved?.();
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, icon('check', 16), t('common.save'));
  d.setFooter(h('a', { class: 'btn btn-ghost', href: 'leads.html' }, icon('note', 15), t('notes.allLeads')), h('span', { class: 'spacer' }),
    h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

// ------------------------------------------------------------------ group meetings: add a person

/** Invite someone else to join a meeting: colleagues first, people who are busy at that time are marked. */
async function guestDialog(mt, onDone) {
  const d = modal({ title: t('guests.addTitle'), subtitle: `${meetingTitle(mt)} · ${fmtDay(mt.date)} ${mt.start}–${mt.end}`, wide: true });
  d.body.append(loadingEl());
  let people;
  try {
    const [team, all] = await Promise.all([api('GetCompany'), api('GetParticipants', { eventId: state.event.id })]);
    const inMeeting = new Set([mt.requester.id, mt.recipient.id, ...(mt.guests || []).map(g => g.person.id)]);
    const colleagues = team.members.map(x => x.person).filter(p => !inMeeting.has(p.id) && p.type !== 'ORGANIZER' && p.type !== 'COORDINATOR');
    const counterpartCompany = all.map(r => r.participant).filter(p => p.organization.id === mt.counterpart.orgId && !inMeeting.has(p.id));
    const others = all.map(r => r.participant).filter(p => !inMeeting.has(p.id) && p.organization.id !== mt.counterpart.orgId);
    people = [...colleagues.map(p => ({ p, group: 'mine' })), ...counterpartCompany.map(p => ({ p, group: 'theirs' })), ...others.map(p => ({ p, group: 'other' }))];
  } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); return; }
  let free = {};
  try {
    const ids = people.slice(0, 60).map(x => x.p.id);
    if (ids.length) (await api('GetAvailabilityAt', { date: mt.date, time: mt.start, duration: mt.durationMinutes, ids: ids.join(',') })).forEach(x => { free[x.id] = x.free; });
  } catch { free = {}; }
  const q = h('input', { class: 'input', type: 'search', placeholder: t('guests.searchPh'), 'aria-label': t('guests.searchPh') });
  const list = h('div', { class: 'guest-pick' });
  const draw = () => {
    const term = q.value.trim().toLowerCase();
    clear(list);
    let lastGroup = null;
    people.filter(x => !term || `${x.p.fullName} ${x.p.organization.name}`.toLowerCase().includes(term)).slice(0, 40).forEach(x => {
      if (x.group !== lastGroup) { lastGroup = x.group; list.append(h('div', { class: 'menu-section' }, t(`guests.group.${x.group}`, { company: mt.counterpart.orgName }))); }
      const busy = free[x.p.id] === false;
      list.append(h('button', { type: 'button', class: `pick-row${busy ? ' busy' : ''}`, disabled: busy, title: busy ? t('guests.busy') : null, onclick: async () => {
        try {
          await api('AddMeetingGuest', { id: mt.id }, { participantId: x.p.id });
          d.close();
          toast(t('guests.invitedMsg', { name: x.p.fullName }), 'ok');
          onDone?.();
        } catch (err) { showError(err); }
      } }, personEl(x.p, `${x.p.title || ''}${x.p.title ? ' · ' : ''}${x.p.organization.name}`, 'sm'),
      h('span', { class: `chip small ${busy ? 'chip-warn' : 'chip-ok'}` }, t(busy ? 'guests.busy' : 'guests.free'))));
    });
    if (!list.children.length) list.append(h('p', { class: 'empty' }, t('discover.noResults')));
  };
  q.addEventListener('input', draw);
  d.body.replaceChildren(h('div', { class: 'stack', style: 'gap:10px' }, h('p', { class: 'small muted' }, t('guests.help')), q, list));
  draw();
  setTimeout(() => q.focus(), 50);
}

// ------------------------------------------------------------------ venue map

/** The venue map (spec 9.3). With a pin: that place is highlighted, e.g. the table of a meeting. */
async function mapDialog(pin = null, label = '') {
  const d = modal({ title: t('map.venue'), subtitle: label || null, wide: true });
  d.el.classList.add('map-dialog');
  d.body.append(loadingEl());
  try {
    const v = await api('GetVenue');
    if (!v.mapUrl) { clear(d.body).append(h('p', { class: 'empty' }, t('map.none'))); return; }
    const marks = [
      ...v.tables.filter(x => x.x != null).map(x => ({ x: x.x, y: x.y, label: x.code, kind: 'table', title: `${x.code} · ${x.zone}` })),
      ...v.booths.filter(x => x.x != null).map(x => ({ x: x.x, y: x.y, label: x.booth, kind: 'booth', title: `${x.booth} · ${x.name}` })),
    ];
    const stage = h('div', { class: 'map-stage' }, h('img', { src: v.mapUrl, alt: t('map.venue') }),
      marks.map(k => h('span', { class: `map-dot ${k.kind}${pin && Math.abs(pin.x - k.x) < 0.01 && Math.abs(pin.y - k.y) < 0.01 ? ' hit' : ''}`,
        style: `left:${k.x}%;top:${k.y}%`, title: k.title })),
      pin ? h('span', { class: 'map-pin', style: `left:${pin.x}%;top:${pin.y}%` }, icon('pin', 30), h('b', {}, pin.label)) : null);
    clear(d.body).append(h('div', { class: 'stack', style: 'gap:10px' },
      pin ? h('div', { class: 'alert info row', style: 'gap:8px' }, icon('pin', 16), h('span', {}, t('map.directions', { place: label || pin.label }))) : null,
      h('div', { class: 'map-scroll' }, stage),
      h('div', { class: 'legend small muted row wrap' }, h('span', { class: 'row', style: 'gap:6px' }, h('i', { class: 'map-dot table static' }), t('map.legend.table')),
        h('span', { class: 'row', style: 'gap:6px' }, h('i', { class: 'map-dot booth static' }), t('map.legend.booth')))));
  } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); }
}
