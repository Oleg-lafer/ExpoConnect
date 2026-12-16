// "My company" (spec 5.4, 19.2): the team in this event, all of the company's meetings (company admins) and statistics.
(async () => {
'use strict';


await init('company');
if (isStaff()) location.replace('admin.html');

let data = await api('GetCompany');
const admin = data.isAdmin;
const TABS = admin ? ['team', 'meetings', 'stats', 'integrations'] : ['team', 'stats'];
let tab = TABS.includes(location.hash.slice(1)) ? location.hash.slice(1) : 'team';
const panel = document.getElementById('panel');
const tabsEl = document.getElementById('tabs');

function drawHead() {
  const o = data.company;
  clear(document.getElementById('head')).append(orgLogoEl(o, 'sq lg'),
    h('div', { class: 'grow' }, h('h2', {}, o.name),
      h('div', { class: 'muted small' }, [t(`orgType.${o.type}`), [o.city, o.country].filter(Boolean).join(', '), o.booth ? t('discover.booth', { code: o.booth }) : null].filter(Boolean).join(' · ')),
      h('div', { class: 'small', style: 'margin-top:4px' }, t('company.people', { n: data.members.length }),
        admin ? h('span', { class: 'chip small', style: 'margin-inline-start:8px' }, icon('shield', 12), t('company.youAreAdmin')) : null)),
    h('a', { class: 'btn btn-outline btn-sm', href: 'profile.html' }, icon('edit', 14), t('company.edit')));
  const tools = clear(document.getElementById('tools'));
  if (admin) tools.append(h('button', { class: 'btn btn-primary', onclick: inviteDialog }, icon('userPlus', 16), t('company.addColleague')));
}

function drawTabs() {
  clear(tabsEl).append(...TABS.map(k => h('button', { role: 'tab', class: k === tab ? 'active' : '', 'aria-selected': String(k === tab),
    onclick: () => { tab = k; history.replaceState(null, '', `#${k}`); drawTabs(); show(); } }, t(`company.tab.${k}`))));
}

function show() {
  clear(panel).append(loadingEl());
  ({ team: drawTeam, meetings: drawMeetings, stats: drawStats, integrations: () => integrationsPanel(panel, 'company') })[tab]()
    .catch(err => { clear(panel); showError(err); });
}

// ---------------------------------------------------------------- team
async function drawTeam() {
  data = await api('GetCompany');
  drawHead();
  const list = h('div', { class: 'members' }, data.members.map(m => {
    const p = m.person;
    const adminToggle = admin && !m.me ? h('label', { class: 'switch' }, h('input', { type: 'checkbox', checked: m.companyAdmin, onchange: async e => {
      try { await api('SetCompanyAdmin', { id: p.id }, { companyAdmin: e.target.checked }); toast(t('profile.saved'), 'ok'); drawTeam(); }
      catch (err) { e.target.checked = !e.target.checked; showError(err); }
    } }), t('company.admin')) : null;
    return h('article', { class: 'card member' },
      personEl(p, [p.title, t(`type.${p.type}`)].filter(Boolean).join(' · ')),
      h('div', { class: 'meta' },
        m.me ? h('span', { class: 'chip' }, t('company.you')) : null,
        m.companyAdmin ? h('span', { class: 'chip chip-ok' }, icon('shield', 12), t('company.admin')) : null,
        !m.claimed ? h('span', { class: 'chip chip-warn' }, t('company.notJoined')) : null,
        h('span', { class: 'small muted' }, t('company.memberCounts', { upcoming: m.upcoming, pending: m.pending, held: m.held }))),
      h('div', { class: 'acts' },
        adminToggle,
        admin && m.inviteLink ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => copyText(m.inviteLink, t('setup.inviteCopied')) }, icon('link', 14), t('setup.copyInvite')) : null,
        admin && !m.me && m.upcoming + m.pending + m.held === 0 ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
          const c = await confirmDialog({ title: t('company.removeTitle', { name: p.fullName }), text: t('company.removeText'), confirmLabel: t('common.delete'), danger: true });
          if (!c.ok) return;
          try { await api('RemoveColleague', { id: p.id }); toast(t('setup.removed')); drawTeam(); } catch (err) { showError(err); }
        } }, icon('trash', 15)) : null));
  }));
  clear(panel).append(h('p', { class: 'small muted', style: 'margin-bottom:10px' }, t(admin ? 'company.teamHelpAdmin' : 'company.teamHelp')), list);
}

function inviteDialog() {
  const d = modal({ title: t('company.addColleague'), subtitle: t('company.addHelp', { company: data.company.name }) });
  const f = {
    fullName: h('input', { class: 'input', maxlength: 120, autocomplete: 'off' }),
    email: h('input', { class: 'input', type: 'email', maxlength: 254, autocomplete: 'off' }),
    title: h('input', { class: 'input', maxlength: 120 }),
  };
  const send = h('input', { type: 'checkbox', checked: true });
  const err = h('div', { class: 'alert error', hidden: true });
  const fld = (k, label) => h('label', { class: 'field' }, h('span', {}, label), f[k]);
  d.body.append(h('div', { class: 'stack', style: 'gap:12px' }, fld('fullName', t('register.fullName')), fld('email', t('auth.email')),
    fld('title', `${t('register.jobTitle')} (${t('common.optional')})`),
    h('label', { class: 'row', style: 'gap:8px;cursor:pointer' }, send, t('company.sendInvite')), err));
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    try {
      const r = await api('InviteColleague', {}, { fullName: f.fullName.value, email: f.email.value, title: f.title.value, sendInvite: send.checked });
      d.close();
      toast(t(send.checked ? 'company.invited' : 'company.added', { name: r.person.fullName }), 'ok');
      if (!send.checked && r.inviteLink) copyText(r.inviteLink, t('setup.inviteCopied'));
      tab = 'team'; drawTabs(); drawTeam();
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, icon('userPlus', 16), t('company.add'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
  setTimeout(() => f.fullName.focus(), 50);
}

// ---------------------------------------------------------------- company meetings (admins)
let cmDay = '';
let cmMember = '';
async function drawMeetings() {
  const rows = await api('GetCompanyMeetings', { day: cmDay, member: cmMember });
  const daySel = h('select', { class: 'input', onchange: e => { cmDay = e.target.value; drawMeetings(); } },
    h('option', { value: '' }, `${t('request.day')}: ${t('common.all')}`), state.event.days.map(d => h('option', { value: d, selected: d === cmDay }, fmtDay(d))));
  const memberSel = h('select', { class: 'input', onchange: e => { cmMember = e.target.value; drawMeetings(); } },
    h('option', { value: '' }, `${t('company.colleague')}: ${t('common.all')}`), data.members.map(m => h('option', { value: m.person.id, selected: String(m.person.id) === cmMember }, m.person.fullName)));
  const list = h('div', { class: 'card' }, rows.length ? rows.map(r => {
    const m = r.meeting;
    const ours = new Set(r.colleagues.map(c => c.id));
    const other = ours.has(m.requester.id) ? m.recipient : m.requester;
    return h('div', { class: 'cm-row', onclick: () => openMeetingDialog(m.id, drawMeetings) },
      h('div', { class: 't' }, h('b', {}, `${m.start}–${m.end}`), h('span', { class: 'small muted' }, fmtDay(m.date))),
      h('div', { class: 'small' }, r.colleagues.map(c => c.fullName).join(', ')),
      h('div', { style: 'min-width:0' }, personEl(other, personSub(other), 'sm'), h('div', { class: 'small muted ellipsis' }, meetingTitle(m))),
      h('div', { class: 'row wrap', style: 'justify-content:flex-end' }, statusEl(m.status), guestsChip(m), locationEl(m)));
  }) : h('p', { class: 'empty' }, t('meetings.empty')));
  clear(panel).append(h('div', { class: 'cm-filters' }, daySel, memberSel,
    h('button', { type: 'button', class: 'btn btn-ghost', onclick: () => download('ExportCompanyMeetings') }, icon('download', 15), t('company.exportMeetings'))), list);
}

// ---------------------------------------------------------------- statistics (spec 19.2)
let statsScope = 'me';
function bars(items, colorFallback = 'var(--blue)') {
  if (!items.length) return h('p', { class: 'small muted' }, t('stats.none'));
  const max = Math.max(1, ...items.map(x => x.count));
  return h('div', { class: 'hbars' }, items.flatMap(x => [h('span', { class: 'ellipsis' }, x.name),
    h('div', { class: 'track' }, h('i', { style: `width:${(100 * x.count) / max}%;background:${x.color || colorFallback}` })), h('b', {}, x.count)]));
}

function tile(value, label, sub, cls = '') {
  return h('div', { class: `card stat ${cls}` }, h('b', {}, value), h('span', {}, label), sub ? h('small', {}, sub) : null);
}

async function drawStats() {
  const s = await api(statsScope === 'company' ? 'GetCompanyStats' : 'GetMyStats');
  const seg = admin ? h('div', { class: 'seg scope-seg' }, [['me', t('stats.scope.me')], ['company', t('stats.scope.company', { company: data.company.name })]].map(([k, l]) =>
    h('button', { type: 'button', class: k === statsScope ? 'active' : '', onclick: () => { statsScope = k; drawStats(); } }, l))) : null;
  const money = v => new Intl.NumberFormat(state.lang === 'he' ? 'he-IL' : 'en-GB', { maximumFractionDigits: 0 }).format(v);
  const leadItems = Object.entries(s.leadsByStatus).filter(([, n]) => n > 0).map(([k, n]) => ({ name: t(`lead.status.${k}`), count: n }));
  const views = s.viewsByDay.filter(d => d.count > 0 || state.event.days.includes(d.day)).map(d => ({ name: fmtDay(d.day), count: d.count }));
  clear(panel).append(...[seg].filter(Boolean),
    h('div', { class: 'kpi-grid' },
      tile(s.profileViews, t('stats.profileViews'), t('stats.uniqueViewers', { n: s.uniqueViewers }), 'hl'),
      tile(s.viewsLast24h, t('stats.views24')),
      tile(s.requestsReceived, t('stats.requestsReceived'), t('stats.acceptance', { n: s.acceptanceRatePct })),
      tile(s.requestsSent, t('stats.requestsSent')),
      tile(s.accepted, t('stats.agreed'), t('stats.upcomingN', { n: s.upcoming })),
      tile(s.held, t('stats.held'), s.noShows ? t('stats.noShowsN', { n: s.noShows }) : null),
      tile(s.leads, t('stats.leads'), s.averageRating ? t('stats.avgRating', { n: s.averageRating }) : null),
      tile(s.followUpsDue, t('stats.followUpsDue'), s.pipelineValue ? t('stats.pipeline', { v: money(s.pipelineValue) }) : null, s.followUpsDue ? 'warn' : '')),
    h('div', { class: 'grid cols-2', style: 'margin-bottom:16px' },
      h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, t('stats.viewsByDay'))), h('div', { class: 'card-body' }, bars(views, 'var(--teal)'))),
      h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, t('stats.leadsByStatus')),
        h('a', { class: 'btn btn-ghost btn-sm', href: statsScope === 'company' ? 'leads.html?scope=company' : 'leads.html' }, t('stats.openLeads'))),
      h('div', { class: 'card-body' }, bars(leadItems, 'var(--purple)')))),
    h('div', { class: 'grid cols-2', style: 'margin-bottom:16px' },
      h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, t('stats.byCountry'))), h('div', { class: 'card-body' }, bars(s.byCountry))),
      h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, t('stats.bySector'))), h('div', { class: 'card-body' }, bars(s.bySector)))),
    h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, t('stats.viewersByType'))),
      h('div', { class: 'card-body' }, bars(s.viewersByType.map(x => ({ ...x, name: t(`type.${x.name}`) })), 'var(--accent)'))),
    h('div', { class: 'row wrap', style: 'margin-top:14px;gap:8px' },
      downloadButton(t('leads.export'), 'ExportLeads', { scope: statsScope === 'company' ? 'company' : 'mine' }),
      admin ? downloadButton(t('company.exportMeetings'), 'ExportCompanyMeetings') : null));
}

drawHead();
drawTabs();
show();

})().catch(err => { console.error(err); showError(err); });
