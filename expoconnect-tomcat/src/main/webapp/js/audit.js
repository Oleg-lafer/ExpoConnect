// Audit log (spec 17.1): who did what in the event, when and from where — settings, people, meetings booked or
// cancelled by the team, exports, chat moderation, security. Organizers only; CSV export for compliance.
(async () => {
'use strict';


await init('audit');
if (!isOrganizer()) location.replace('admin.html');

// sign-ins and personal security changes belong to the account, not the event: they're on each person's Settings page
const GROUPS = ['', 'event', 'registration', 'person', 'company', 'meeting', 'sector', 'table', 'package', 'export', 'chat', 'webhook'];
const GROUP_ICONS = {
  registration: 'check',
  event: 'settings', person: 'user', company: 'briefcase', meeting: 'calendar', table: 'table', package: 'star', export: 'download',
  chat: 'chat', webhook: 'code', auth: 'lock', security: 'shield', privacy: 'eyeOff', sector: 'grid', system: 'history',
};
const SIZE = 50;
let page = 0;
let group = '';
let q = '';

const tableEl = document.getElementById('table');
const pagerEl = document.getElementById('pager');

document.getElementById('tools').append(
  h('button', { type: 'button', class: 'btn btn-outline', onclick: () => download('ExportAuditLog') }, icon('download', 16), t('audit.export')));

const search = h('input', { class: 'input', type: 'search', placeholder: t('audit.search'), 'aria-label': t('audit.search') });
let timer;
search.addEventListener('input', () => { clearTimeout(timer); timer = setTimeout(() => { q = search.value.trim(); page = 0; load(); }, 300); });
const select = h('select', { class: 'input', 'aria-label': t('audit.filter'), onchange: () => { group = select.value; page = 0; load(); } },
  GROUPS.map(g => h('option', { value: g }, g ? t(`audit.group.${g}`) : t('audit.allActions'))));
document.getElementById('filters').append(select, search);

/** "person.invite.email" → the translated label; unknown actions fall back to the code itself. */
function actionLabel(a) {
  const key = `audit.action.${a}`;
  const text = t(key);
  return text === key ? a : text;
}

async function load() {
  clear(tableEl).append(h('tbody', {}, h('tr', {}, h('td', {}, loadingEl()))));
  try {
    const r = await api('GetAuditLog', { page, size: SIZE, action: group, q });
    draw(r);
  } catch (err) { clear(tableEl); showError(err); }
}

function draw(r) {
  clear(tableEl).append(
    h('thead', {}, h('tr', {}, ['when', 'who', 'what', 'details', 'ip'].map(k => h('th', {}, t(`audit.col.${k}`))))),
    h('tbody', {}, r.items.length ? r.items.map(a => h('tr', {},
      h('td', { class: 'when' }, `${fmtDay(a.at.slice(0, 10), { day: 'numeric', month: 'short' })} ${a.at.slice(11, 16)}`),
      h('td', { class: 'who', dir: 'auto' }, a.actor || '—'),
      h('td', { class: 'what' }, h('span', { class: 'act' }, icon(GROUP_ICONS[a.action.split('.')[0]] || 'info', 14), actionLabel(a.action)),
        a.target ? h('div', { class: 'small', dir: 'auto' }, a.target) : null),
      h('td', { class: 'details', dir: 'auto' }, a.details || ''),
      h('td', { class: 'ip' }, a.ip || '')))
      : h('tr', {}, h('td', { colspan: 5, class: 'muted', style: 'padding:24px;text-align:center' }, t('audit.empty')))));
  const pages = Math.max(1, Math.ceil(r.total / SIZE));
  clear(pagerEl).append(
    h('span', { class: 'small muted' }, t('audit.count', { n: r.total })),
    h('div', { class: 'row', style: 'gap:6px' },
      h('button', { class: 'btn btn-ghost btn-sm', disabled: page === 0, onclick: () => { page--; load(); } }, t('common.previous')),
      h('span', { class: 'small' }, t('audit.pageOf', { n: page + 1, total: pages })),
      h('button', { class: 'btn btn-ghost btn-sm', disabled: page + 1 >= pages, onclick: () => { page++; load(); } }, t('common.next'))));
}

load();

})().catch(err => { console.error(err); showError(err); });
