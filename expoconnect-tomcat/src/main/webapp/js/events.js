// Super-admin: my events (with their sign-up links), create a new event, open one, and the email outbox.
(async () => {
'use strict';


await init('events');
if (!state.account?.superAdmin) location.replace('index.html');

const listEl = document.getElementById('list');
const newBtn = document.getElementById('new');
newBtn.append(icon('plus', 16), t('events.new'));
newBtn.addEventListener('click', createDialog);

async function load() {
  clear(listEl).append(loadingEl());
  try {
    const events = await api('GetMyEvents');
    clear(listEl);
    if (!events.length) listEl.append(h('p', { class: 'empty card card-pad', style: 'grid-column:1/-1' }, t('events.empty')));
    const cmp = comparison(events);
    if (cmp) listEl.append(cmp);
    events.forEach(e => listEl.append(eventCard(e)));
    markExpo('my-events-ready');
  } catch (err) { clear(listEl); showError(err); }
}

/** Several events side by side (spec 4.2 / 19.1): the same numbers for each, to compare editions. */
function comparison(events) {
  if (events.length < 2) return null;
  const cols = [['participants', t('events.people')], ['companies', t('reports.companies')], ['meetings', t('reports.requests')],
    ['agreed', t('reports.agreed')], ['acceptancePct', t('kpi.acceptance')], ['held', t('admin.held')], ['noShowPct', t('reports.noShowShort')],
    ['averageRating', t('reports.satisfaction')]];
  const pct = new Set(['acceptancePct', 'noShowPct']);
  return h('section', { class: 'card', style: 'grid-column:1/-1;margin-bottom:4px' },
    h('div', { class: 'card-head' }, h('h2', {}, t('events.compare'))),
    h('div', { class: 'card-body table-wrap' }, h('table', { class: 'data' },
      h('thead', {}, h('tr', {}, h('th', {}, t('events.event')), cols.map(([, l]) => h('th', { style: 'text-align:end' }, l)))),
      h('tbody', {}, events.map(e => h('tr', {}, h('td', {}, h('div', { class: 'row', style: 'gap:8px' },
        e.brandColor ? h('i', { style: `width:10px;height:10px;border-radius:50%;background:${e.brandColor};display:inline-block` }) : null,
        h('b', {}, e.name), h('span', { class: `status st-${e.status}` }, t(`eventStatus.${e.status}`)))),
      cols.map(([k]) => h('td', { style: 'text-align:end;font-variant-numeric:tabular-nums' }, e[k] == null ? '—' : pct.has(k) ? `${e[k]}%` : e[k]))))))));
}

function eventCard(e) {
  return h('article', { class: `card ev-card${e.current ? ' current' : ''}` },
    h('div', { class: 'row', style: 'justify-content:space-between;align-items:flex-start;gap:10px' },
      e.logoUrl ? h('img', { src: e.logoUrl, alt: '', style: 'width:40px;height:40px;border-radius:10px;flex-shrink:0' }) : null,
      h('div', { style: 'min-width:0;flex:1' }, h('h2', { class: 'ellipsis' }, e.name),
        h('div', { class: 'muted small' }, `${eventDatesLabel(e)}${e.venue || e.city ? ` · ${[e.venue, e.city].filter(Boolean).join(', ')}` : ''}`)),
      h('span', { class: `status st-${e.status}` }, t(`eventStatus.${e.status}`))),
    h('div', { class: 'ev-stats' },
      h('div', {}, h('b', {}, e.participants), h('span', {}, t('events.people'))),
      h('div', {}, h('b', {}, e.meetings), h('span', {}, t('events.meetings'))),
      h('div', {}, h('b', { style: e.pending ? 'color:var(--warning)' : '' }, e.pending), h('span', {}, t('events.pending')))),
    h('div', { class: 'stack', style: 'gap:6px' },
      h('span', { class: 'small muted' }, t('events.signupLink')),
      h('div', { class: 'linkbox' }, icon('link', 14), h('code', { title: e.signupLink }, e.signupLink),
        h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.copy'), 'aria-label': t('common.copy'), onclick: () => copyText(e.signupLink, t('events.linkCopied')) }, icon('copy', 15)))),
    h('div', { class: 'ev-actions' },
      h('button', { class: 'btn btn-primary btn-sm', onclick: () => enter(e.id, 'admin.html') }, icon('chart', 15), t('events.operations')),
      h('button', { class: 'btn btn-outline btn-sm', onclick: () => enter(e.id, 'event.html') }, icon('settings', 15), t('events.setup')),
      h('button', { class: 'btn btn-outline btn-sm', onclick: () => organizerDialog(e) }, t('events.assignOrganizer')),
      h('a', { class: 'btn btn-ghost btn-sm', href: e.signupLink, target: '_blank', rel: 'noopener' }, t('events.preview'))));
}

function organizerDialog(event) {
  const d = modal({ title: t('events.assignOrganizer'), subtitle: event.name });
  const email = h('input', { class: 'input', type: 'email', required: true, maxlength: 254 });
  const find = h('button', { class: 'btn btn-outline', type: 'submit' }, t('events.findAccount'));
  const matchBox = h('div', { class: 'stack', 'aria-live': 'polite' });
  const error = h('div', { class: 'alert error', hidden: true, role: 'alert' });
  let match = null;
  const assign = h('button', { class: 'btn btn-primary', disabled: true, onclick: async () => {
    if (!match) return;
    assign.disabled = find.disabled = email.disabled = true;
    error.hidden = true;
    try {
      await api('AssignEventOrganizer', { eventId: event.id, accountId: match.accountId });
      d.close();
      toast(t('events.organizerAssigned'), 'ok');
      load();
    } catch (err) {
      error.textContent = err.message;
      error.hidden = false;
      assign.disabled = find.disabled = email.disabled = false;
    }
  } }, t('events.assignOrganizer'));

  function clearMatch() {
    match = null;
    assign.disabled = true;
    error.hidden = true;
    clear(matchBox);
  }

  email.addEventListener('input', clearMatch);
  const lookup = h('form', { class: 'stack', onsubmit: async e => {
    e.preventDefault();
    clearMatch();
    const requestedEmail = email.value.trim();
    find.disabled = true;
    try {
      const account = await api('FindEventOrganizerAccount', { eventId: event.id, email: requestedEmail });
      if (email.value.trim() !== requestedEmail) return;
      match = account;
      matchBox.append(h('b', {}, account.name || account.email),
        account.name ? h('span', {}, account.email) : null,
        h('span', { class: 'muted small' }, t(account.emailVerified ? 'events.emailVerified' : 'events.emailUnverified')));
      assign.disabled = false;
    } catch (err) {
      if (email.value.trim() === requestedEmail) {
        error.textContent = err.message;
        error.hidden = false;
      }
    } finally {
      find.disabled = false;
    }
  } }, h('label', { class: 'field' }, h('span', {}, t('auth.email')), email), find);
  d.body.append(lookup, matchBox, error);
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), assign);
}

async function enter(id, page) {
  try {
    await api('EnterEvent', { id });
    location.href = page;
  } catch (err) { showError(err); }
}

function createDialog() {
  const d = modal({ title: t('events.new'), subtitle: t('events.newHelp') });
  const today = new Date().toISOString().slice(0, 10);
  const f = {
    name: h('input', { class: 'input', required: true, maxlength: 120 }),
    nameHe: h('input', { class: 'input', maxlength: 120, dir: 'rtl' }),
    startDate: h('input', { class: 'input', type: 'date', value: today, required: true }),
    endDate: h('input', { class: 'input', type: 'date', value: today }),
    venue: h('input', { class: 'input', maxlength: 120 }),
    city: h('input', { class: 'input', maxlength: 80 }),
    country: h('input', { class: 'input', maxlength: 80 }),
    timezone: h('select', { class: 'input' }, ['Asia/Jerusalem', 'Europe/London', 'Europe/Berlin', 'Europe/Paris', 'America/New_York', 'Asia/Dubai', 'Asia/Singapore']
      .map(z => h('option', { value: z }, z))),
  };
  const err = h('div', { class: 'alert error', hidden: true });
  const fld = (k, extra) => h('label', { class: 'field' }, h('span', {}, t(`events.f.${k}`)), f[k], extra || null);
  d.body.append(h('div', { class: 'form-grid' }, fld('name'), fld('nameHe'), fld('startDate'), fld('endDate'), fld('venue'), fld('city'), fld('country'), fld('timezone')),
    h('p', { class: 'small muted', style: 'margin-top:12px' }, t('events.newNote')), err);
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    try {
      const body = Object.fromEntries(Object.entries(f).map(([k, el]) => [k, el.value]));
      const r = await api('CreateEvent', {}, body);
      toast(t('events.created'), 'ok');
      location.href = r.next;
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, t('events.create'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
  setTimeout(() => f.name.focus(), 50);
}

// ---------------------------------------------------------------- email outbox
async function loadOutbox() {
  const box = document.getElementById('outbox');
  clear(box).append(loadingEl());
  try {
    const r = await api('GetOutbox', { limit: 60 });
    document.getElementById('smtp').textContent = r.smtp ? t('outbox.smtpOn') : t('outbox.smtpOff');
    clear(box);
    if (!r.items.length) box.append(h('p', { class: 'empty' }, t('outbox.empty')));
    r.items.forEach(m => box.append(h('details', { class: 'mail' },
      h('summary', {}, h('b', { class: 'small ellipsis', style: 'max-width:100%;unicode-bidi:plaintext' }, m.subject),
        h('span', { class: 'muted small' }, `→ ${m.to}`),
        h('span', { class: `chip small` }, t(`outbox.status.${m.status}`))),
      h('pre', {}, m.body))));
  } catch (err) { clear(box); showError(err); }
}

// ---------------------------------------------------------------- system: health, nightly backups, settings at a glance
async function loadSystem() {
  const box = document.getElementById('system');
  const tools = clear(document.getElementById('system-tools'));
  clear(box).append(loadingEl());
  try {
    const s = await api('GetSystemStatus');
    const mb = n => (n > 1024 * 1024 ? `${(n / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} KB`);
    const uptime = s.uptime.replace(/^PT/, '').replace(/(\d+)\.\d+S/, '$1S').toLowerCase();
    const tile = (v, label, warn = false) => h('div', { class: warn ? 'warn' : '' }, h('b', {}, v), h('span', {}, label));
    tools.append(
      // the API has no health command: a public read that answers {"status":"ok", …} while the API is up
      h('a', { class: 'btn btn-ghost btn-sm', href: apiUrl('GetHealth'), target: '_blank', rel: 'noopener' }, icon('check', 14), t('system.health')),
      h('a', { class: 'btn btn-ghost btn-sm', href: 'api.html' }, icon('code', 14), t('apiDocs.title')),
      s.backupsSupported ? h('button', { class: 'btn btn-outline btn-sm', onclick: async e => {
        const btn = e.currentTarget;
        btn.disabled = true;
        try { const r = await api('CreateBackup'); toast(t('system.backupDone', { name: r.name }), 'ok'); loadSystem(); } catch (err) { showError(err); btn.disabled = false; }
      } }, icon('download', 14), t('system.backupNow')) : '');
    clear(box).append(h('div', {},
      h('div', { class: 'sys' },
        tile(uptime, t('system.uptime')),
        tile(`${s.memoryUsedMb} / ${s.memoryMaxMb} MB`, t('system.memory')),
        tile(s.events, t('system.events')), tile(s.accounts, t('system.accounts')),
        tile(s.participants, t('system.participants')), tile(s.meetings, t('system.meetings')),
        tile(s.outbox.QUEUED ?? 0, t('system.mailQueued'), (s.outbox.FAILED ?? 0) > 0),
        tile(s.outbox.FAILED ?? 0, t('system.mailFailed'), (s.outbox.FAILED ?? 0) > 0),
        tile(s.webhookFailuresLastDay, t('system.hookFailures'), s.webhookFailuresLastDay > 0),
        tile(s.rateLimit ? t('settings.on') : t('settings.off'), t('system.rateLimit')),
        tile(s.require2faForAdmins ? t('settings.on') : t('settings.off'), t('system.require2fa')),
        tile(s.demoLogin ? t('settings.on') : t('settings.off'), t('system.demoLogin'), false),
        tile(s.encryptionKey === 'environment' ? t('system.keyEnv') : t('system.keyFile'), t('system.encryption'), s.encryptionKey !== 'environment')),
      s.backupsSupported
        ? [h('p', { class: 'small muted', style: 'margin-top:12px;overflow-wrap:anywhere' }, t('system.backupsText', { dir: s.backupDirectory })),
          s.backups.length ? h('ul', { class: 'backups' }, s.backups.map(b => h('li', {}, h('code', {}, b.name),
            h('span', { class: 'muted' }, `${b.at ? new Date(b.at).toLocaleString(state.lang === 'he' ? 'he-IL' : 'en-GB', { dateStyle: 'medium', timeStyle: 'short' }) : ''} · ${mb(b.bytes)}`),
            h('button', { class: 'btn btn-ghost btn-sm', onclick: e => testRestore(b.name, e.currentTarget) }, icon('check', 14), t('system.testRestore')))))
          : h('p', { class: 'small muted' }, t('system.noBackups'))]
        : h('p', { class: 'small muted', style: 'margin-top:12px' }, t('system.backupsExternal'))));
  } catch (err) { clear(box); showError(err); }
}

/** Restore drill (spec 23.2): the server opens the backup in a temporary folder and compares it with the live data. */
async function testRestore(name, btn) {
  btn.disabled = true;
  try {
    const r = await api('VerifyBackup', { name });
    const d = modal({ title: t('system.restoreTitle'), subtitle: name });
    d.body.append(
      h('div', { class: `alert ${r.ok ? 'ok' : 'error'}` }, r.ok ? t('system.restoreOk', { ms: r.ms }) : t('system.restoreFailed', { error: r.error || '' })),
      ...(r.ok ? [h('div', { class: 'table-wrap', style: 'margin-top:12px' }, h('table', { class: 'data' },
        h('thead', {}, h('tr', {}, h('th', {}, t('system.table')), h('th', { style: 'text-align:end' }, t('system.inBackup')), h('th', { style: 'text-align:end' }, t('system.now')))),
        h('tbody', {}, r.tables.map(x => h('tr', {}, h('td', {}, h('code', {}, x.table)),
          h('td', { style: 'text-align:end;font-variant-numeric:tabular-nums' }, x.backup ?? '—'),
          h('td', { style: 'text-align:end;font-variant-numeric:tabular-nums' }, x.now ?? '—'))))))] : []),
      h('p', { class: 'small muted', style: 'margin-top:12px' }, t('system.restoreHow')));
    d.setFooter(h('button', { class: 'btn btn-primary', onclick: () => d.close() }, t('common.close')));
  } catch (err) { showError(err); } finally { btn.disabled = false; }
}

load();
loadSystem();
loadOutbox();

})().catch(err => { console.error(err); showError(err); });
