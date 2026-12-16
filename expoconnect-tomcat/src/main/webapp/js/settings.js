// Account & settings: notification choices (spec 10), browser push, the calendar feed for Outlook / Apple / Google,
// two-step sign-in, password, recent sign-ins, and the privacy tools (download my data, delete my account).
(async () => {
'use strict';


await init('settings');

const root = document.getElementById('settings');
let data;

async function load() {
  clear(root).append(loadingEl());
  try {
    data = await api('GetSettings');
    draw();
  } catch (err) { clear(root); showError(err); }
}

function section(iconName, title, text, ...body) {
  return h('section', { class: 'card' }, h('h2', {}, icon(iconName, 18), title), text ? h('p', { class: 'muted' }, text) : null, ...body);
}

function draw() {
  clear(root);
  if (data.notifications) root.append(notificationsCard(), pushCard(), feedCard());
  root.append(securityCard(), privacyCard());
  if (location.hash) document.querySelector(location.hash)?.scrollIntoView();
}

// ---------------------------------------------------------------- notifications

function notificationsCard() {
  const n = data.notifications;
  const cats = n.categories.filter(c => c !== 'registrations' || isStaff());
  const muted = { email: new Set(n.mutedEmail), push: new Set(n.mutedPush) };
  const save = async () => {
    try {
      const r = await api('SaveNotificationSettings', {}, { mutedEmail: [...muted.email], mutedPush: [...muted.push] });
      data.notifications.mutedEmail = r.mutedEmail;
      data.notifications.mutedPush = r.mutedPush;
      toast(t('settings.saved'), 'ok');
    } catch (err) { showError(err); }
  };
  const box = (kind, c) => {
    const el = h('input', { type: 'checkbox', checked: !muted[kind].has(c), 'aria-label': `${t(`settings.cat.${c}`)}: ${t(`settings.via.${kind}`)}`,
      disabled: kind === 'email' && !n.hasEmail, onchange: () => { if (el.checked) muted[kind].delete(c); else muted[kind].add(c); save(); } });
    return el;
  };
  return h('section', { class: 'card', id: 'notifications' },
    h('h2', {}, icon('bell', 18), t('settings.notifications')),
    h('p', { class: 'muted' }, t('settings.notificationsText')),
    h('div', { style: 'overflow-x:auto' }, h('table', { class: 'prefs' },
      h('thead', {}, h('tr', {}, h('th', {}, t('settings.what')), h('th', { class: 'c' }, t('settings.via.app')), h('th', { class: 'c' }, t('settings.via.email')), h('th', { class: 'c' }, t('settings.via.push')))),
      h('tbody', {}, cats.map(c => h('tr', {},
        h('td', {}, h('b', {}, t(`settings.cat.${c}`)), h('small', {}, t(`settings.catHint.${c}`))),
        h('td', { class: 'c' }, h('input', { type: 'checkbox', checked: true, disabled: true, 'aria-label': `${t(`settings.cat.${c}`)}: ${t('settings.via.app')}` })),
        h('td', { class: 'c' }, box('email', c)),
        h('td', { class: 'c' }, box('push', c))))))),
    !n.hasEmail ? h('p', { class: 'small muted', style: 'margin-top:8px' }, t('settings.noEmail')) : null);
}

// ---------------------------------------------------------------- browser push

function b64ToBytes(s) {
  const pad = '='.repeat((4 - (s.length % 4)) % 4);
  const raw = atob((s + pad).replace(/-/g, '+').replace(/_/g, '/'));
  return Uint8Array.from(raw, c => c.charCodeAt(0));
}

async function currentSubscription() {
  if (!('serviceWorker' in navigator) || !('PushManager' in window)) return null;
  const reg = await navigator.serviceWorker.getRegistration();
  return reg ? reg.pushManager.getSubscription() : null;
}

function pushCard() {
  const n = data.notifications;
  const supported = 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
  const status = h('p', { class: 'small' });
  const buttons = h('div', { class: 'btn-row' });
  const card = section('bell', t('settings.push'), t('settings.pushText'), status, buttons);
  card.id = 'push';

  async function refresh() {
    clear(buttons);
    if (!supported) {
      status.textContent = t('settings.pushUnsupported');
      return;
    }
    const sub = await currentSubscription().catch(() => null);
    const denied = Notification.permission === 'denied';
    status.className = sub ? 'small status-on' : 'small muted';
    status.textContent = denied ? t('settings.pushDenied') : sub ? t('settings.pushOn', { n: n.pushDevices }) : n.pushDevices ? t('settings.pushOtherDevices', { n: n.pushDevices }) : t('settings.pushOff');
    if (denied) return;
    if (!sub) buttons.append(h('button', { class: 'btn btn-primary', onclick: enable }, icon('bell', 16), t('settings.pushEnable')));
    else buttons.append(
      h('button', { class: 'btn btn-outline', onclick: test }, icon('send', 16), t('settings.pushTest')),
      h('button', { class: 'btn btn-ghost', onclick: () => disable(sub) }, icon('x', 16), t('settings.pushDisable')));
  }

  async function enable() {
    try {
      const perm = await Notification.requestPermission();
      if (perm !== 'granted') { refresh(); return; }
      const reg = await navigator.serviceWorker.register('sw.js');
      await navigator.serviceWorker.ready;
      const sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64ToBytes(n.pushKey) });
      const j = sub.toJSON();
      const r = await api('SubscribePush', {}, { endpoint: j.endpoint, keys: j.keys });
      n.pushDevices = r.devices;
      try { localStorage.setItem('expo.push', 'on'); } catch { /* ignore */ }
      toast(t('settings.pushEnabled'), 'ok');
    } catch (err) {
      // no push service reachable (e.g. a browser without one): desktop notifications while the page is open still work
      toast(t('settings.pushFailed'), 'error');
    }
    refresh();
  }

  async function disable(sub) {
    try {
      const r = await api('UnsubscribePush', {}, { endpoint: sub.endpoint });
      await sub.unsubscribe();
      n.pushDevices = r.devices;
      try { localStorage.removeItem('expo.push'); } catch { /* ignore */ }
    } catch (err) { showError(err); }
    refresh();
  }

  async function test() {
    try {
      const r = await api('TestPush');
      const ok = r.sent.filter(s => s >= 200 && s < 300).length;
      toast(ok ? t('settings.pushTestSent', { n: ok }) : t('settings.pushTestFailed'), ok ? 'ok' : 'error');
    } catch (err) { showError(err); }
  }

  refresh();
  return card;
}

// ---------------------------------------------------------------- calendar feed

function feedCard() {
  const f = data.calendarFeed;
  const input = h('input', { class: 'input', readonly: true, value: f.url, 'aria-label': t('settings.feedUrl'), onfocus: e => e.target.select() });
  const card = section('calendar', t('settings.feed'), t('settings.feedText'),
    h('div', { class: 'feed-url' }, input, h('button', { class: 'btn btn-outline', onclick: () => copyText(f.url, t('settings.feedCopied')) }, icon('copy', 16), t('common.copy'))),
    h('div', { class: 'btn-row' },
      h('a', { class: 'btn btn-outline', href: f.outlook, target: '_blank', rel: 'noopener' }, icon('mail', 16), t('settings.feedOutlook')),
      h('a', { class: 'btn btn-outline', href: f.webcal }, icon('calendar', 16), t('settings.feedApple')),
      h('a', { class: 'btn btn-outline', href: f.google, target: '_blank', rel: 'noopener' }, icon('globe', 16), t('settings.feedGoogle')),
      h('a', { class: 'btn btn-ghost', href: f.url, download: 'meetings.ics' }, icon('download', 16), t('settings.feedDownload'))),
    !f.publicAddress ? h('p', { class: 'small muted', style: 'margin-top:10px' }, icon('info', 14), ' ', t('settings.feedLocal')) : null,
    h('p', { class: 'small muted', style: 'margin-top:10px' }, t('settings.feedPrivate'), ' ',
      h('button', { class: 'btn btn-ghost btn-sm', onclick: rotate }, icon('history', 14), t('settings.feedRotate'))));
  card.id = 'calendar-feed';
  async function rotate() {
    if (!confirm(t('settings.feedRotateConfirm'))) return;
    try {
      data.calendarFeed = await api('RotateCalendarFeed');
      draw();
      toast(t('settings.feedRotated'), 'ok');
    } catch (err) { showError(err); }
  }
  return card;
}

// ---------------------------------------------------------------- security

function securityCard() {
  const a = data.account;
  const parts = [];
  parts.push(h('div', { class: 'kv' },
    h('span', { class: 'muted' }, t('settings.signedInAs')), h('b', {}, a.method === 'demo' ? t('header.demoSession') : a.email || '—'),
    h('span', { class: 'muted' }, t('settings.method')), h('span', {}, t(`header.via.${a.method}`)),
    h('span', { class: 'muted' }, t('settings.twoFactor')), h('span', { class: a.twoFactor ? 'status-on' : '' }, a.twoFactor ? t('settings.on') : t('settings.off'))));

  const buttons = h('div', { class: 'btn-row' });
  if (!a.hasAccount) {
    parts.push(h('p', { class: 'small muted', style: 'margin-top:10px' }, t('settings.demoNoSecurity')));
  } else {
    if (!a.twoFactor) buttons.append(h('button', { class: 'btn btn-primary', onclick: setup2fa }, icon('shield', 16), t('settings.twoFactorOn')));
    else buttons.append(h('button', { class: 'btn btn-outline', onclick: off2fa }, icon('shield', 16), t('settings.twoFactorOff')),
      h('span', { class: 'small muted', style: 'align-self:center' }, t('settings.recoveryLeft', { n: a.recoveryCodesLeft })));
    if (a.hasPassword) buttons.append(h('button', { class: 'btn btn-outline', onclick: changePassword }, icon('lock', 16), t('settings.changePassword')));
    parts.push(buttons);
  }
  if (data.signIns.length) {
    parts.push(h('h3', { style: 'font-size:14px;margin:18px 0 4px' }, t('settings.recent')),
      h('ul', { class: 'signins' }, data.signIns.map(s => h('li', {},
        h('span', {}, t(`audit.action.${s.action}`), s.how ? h('span', { class: 'muted' }, ` · ${s.how}`) : null),
        h('span', { class: 'muted small' }, `${fmtDay(s.at.slice(0, 10))} ${new Date(s.at).toLocaleTimeString(state.lang === 'he' ? 'he-IL' : 'en-GB', { hour: '2-digit', minute: '2-digit' })}`)))));
  }
  const card = section('shield', t('settings.security'), t('settings.securityText'), ...parts);
  card.id = 'security';
  return card;
}

async function setup2fa() {
  let s;
  try { s = await api('SetUpTwoFactor'); } catch (err) { showError(err); return; }
  const m = modal({ title: t('settings.twoFactorSetupTitle'), subtitle: t('settings.twoFactorSetupText') });
  const code = h('input', { class: 'input', inputmode: 'numeric', autocomplete: 'one-time-code', maxlength: 6, placeholder: '123456', 'aria-label': t('settings.code'), style: 'max-width:160px;font-size:20px;letter-spacing:.2em' });
  m.body.append(h('div', { class: 'qr-box' },
    h('img', { src: `data:image/svg+xml;charset=utf-8,${encodeURIComponent(s.qrSvg)}`, alt: t('settings.qrAlt') }),
    h('div', { class: 'stack', style: 'gap:8px;flex:1;min-width:200px' },
      h('ol', { style: 'margin:0;padding-inline-start:18px;display:grid;gap:6px' },
        h('li', {}, t('settings.twoFactorStep1')), h('li', {}, t('settings.twoFactorStep2')), h('li', {}, t('settings.twoFactorStep3'))),
      h('span', { class: 'small muted' }, t('settings.cantScan')), h('span', { class: 'secret' }, s.secret.replace(/(.{4})/g, '$1 ').trim()),
      h('label', { class: 'small', style: 'margin-top:6px' }, t('settings.code')), code)));
  const ok = h('button', { class: 'btn btn-primary', onclick: async () => {
    ok.disabled = true;
    try {
      const r = await api('EnableTwoFactor', { code: code.value.trim() });
      m.close();
      showRecovery(r.recoveryCodes);
      data = await api('GetSettings');
      draw();
    } catch (err) { showError(err); ok.disabled = false; code.select(); }
  } }, t('settings.turnOn'));
  code.addEventListener('keydown', e => { if (e.key === 'Enter') ok.click(); });
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')), ok);
  setTimeout(() => code.focus(), 50);
}

function showRecovery(codes) {
  const m = modal({ title: t('settings.recoveryTitle'), subtitle: t('settings.recoveryText') });
  m.body.append(h('div', { class: 'codes' }, codes.map(c => h('span', {}, c))));
  m.setFooter(
    h('button', { class: 'btn btn-outline', onclick: () => copyText(codes.join('\n')) }, icon('copy', 16), t('common.copy')),
    h('button', { class: 'btn btn-primary', onclick: () => m.close() }, t('settings.recoverySaved')));
}

async function off2fa() {
  const m = modal({ title: t('settings.twoFactorOff'), subtitle: t('settings.twoFactorOffText') });
  const code = h('input', { class: 'input', autocomplete: 'one-time-code', maxlength: 12, placeholder: '123456', 'aria-label': t('settings.code') });
  m.body.append(h('label', { class: 'small' }, t('settings.codeOrRecovery')), code);
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')),
    h('button', { class: 'btn btn-danger', onclick: async () => {
      try {
        await api('DisableTwoFactor', { code: code.value.trim() });
        m.close();
        toast(t('settings.twoFactorDisabled'), 'ok');
        data = await api('GetSettings');
        draw();
      } catch (err) { showError(err); }
    } }, t('settings.turnOff')));
  setTimeout(() => code.focus(), 50);
}

function changePassword() {
  const m = modal({ title: t('settings.changePassword') });
  const cur = h('input', { class: 'input', type: 'password', autocomplete: 'current-password', 'aria-label': t('settings.currentPassword') });
  const pw = h('input', { class: 'input', type: 'password', autocomplete: 'new-password', minlength: 8, 'aria-label': t('settings.newPassword') });
  m.body.append(h('div', { class: 'stack', style: 'gap:6px' },
    h('label', { class: 'small' }, t('settings.currentPassword')), cur,
    h('label', { class: 'small', style: 'margin-top:6px' }, t('settings.newPassword')), pw,
    h('span', { class: 'small muted' }, t('settings.passwordHint'))));
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')),
    h('button', { class: 'btn btn-primary', onclick: async () => {
      try {
        await api('ChangePassword', { current: cur.value, password: pw.value });
        m.close();
        toast(t('settings.passwordChanged'), 'ok');
      } catch (err) { showError(err); }
    } }, t('common.save')));
  setTimeout(() => cur.focus(), 50);
}

// ---------------------------------------------------------------- privacy

function privacyCard() {
  const a = data.account;
  const news = h('input', { type: 'checkbox', checked: a.newsEmails, id: 'news', onchange: async () => {
    try { await api('SaveConsent', {}, { terms: true, newsEmails: news.checked }); toast(t('settings.saved'), 'ok'); } catch (err) { showError(err); news.checked = !news.checked; }
  } });
  const card = section('lock', t('settings.privacy'), t('settings.privacyText'),
    a.hasAccount ? h('label', { class: 'row', style: 'gap:8px;align-items:center' }, news, h('span', {}, t('consent.news'))) : null,
    a.termsAcceptedAt ? h('p', { class: 'small muted', style: 'margin-top:6px' }, t('settings.termsAccepted', { date: fmtDay(a.termsAcceptedAt.slice(0, 10)) }), ' · ',
      h('a', { href: 'privacy.html' }, t('consent.privacyLink'))) : h('p', { class: 'small' }, h('a', { href: 'privacy.html' }, t('consent.privacyLink'))),
    h('div', { class: 'btn-row' },
      h('button', { type: 'button', class: 'btn btn-outline', onclick: () => download('ExportMyData') }, icon('download', 16), t('settings.export')),
      a.hasAccount && a.method !== 'demo' ? h('button', { class: 'btn btn-danger', onclick: deleteAccount }, icon('trash', 16), t('settings.delete')) : null));
  card.id = 'privacy';
  card.classList.add('danger-zone');
  return card;
}

function deleteAccount() {
  const m = modal({ title: t('settings.deleteTitle'), subtitle: t('settings.deleteText') });
  const input = h('input', { class: 'input', autocomplete: 'off', 'aria-label': t('settings.deleteType'), placeholder: 'DELETE' });
  const go = h('button', { class: 'btn btn-danger', disabled: true, onclick: async () => {
    go.disabled = true;
    try {
      await api('DeleteMyAccount', { confirm: input.value.trim() });
      setToken(null); // the sign-in ended with the account
      try { if ('caches' in window) await caches.delete('expo-data'); } catch { /* ignore */ }
      location.href = 'index.html?deleted=1';
    } catch (err) { showError(err); go.disabled = false; }
  } }, t('settings.deleteConfirm'));
  input.addEventListener('input', () => { go.disabled = input.value.trim() !== 'DELETE'; });
  m.body.append(h('ul', { style: 'margin:0 0 12px;padding-inline-start:18px;display:grid;gap:4px' },
    h('li', {}, t('settings.delete1')), h('li', {}, t('settings.delete2')), h('li', {}, t('settings.delete3'))),
  h('label', { class: 'small' }, t('settings.deleteType')), input);
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')), go);
  setTimeout(() => input.focus(), 50);
}

load();

})().catch(err => { console.error(err); showError(err); });
