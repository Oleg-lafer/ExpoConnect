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
