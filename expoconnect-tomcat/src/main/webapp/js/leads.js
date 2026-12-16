// Leads (spec 12): what came out of each meeting — rating, interest, notes, follow-up and status.
// "Mine" = leads I own or that were assigned to me; "Company" = every colleague's (company admins).
(async () => {
'use strict';


await init('leads');
if (isStaff()) location.replace('admin.html');

const STATUSES = ['NEW', 'IN_PROGRESS', 'OPPORTUNITY', 'CLOSED', 'NOT_RELEVANT'];
const params = new URLSearchParams(location.search);
let scope = params.get('scope') === 'company' && state.me.companyAdmin ? 'company' : 'mine';
let status = '';
let dueOnly = params.get('due') === '1';
let team = [];

const tabsEl = document.getElementById('tabs');
const filtersEl = document.getElementById('filters');
const listEl = document.getElementById('list');
const toolsEl = document.getElementById('tools');

function money(v, cur) {
  if (v == null) return null;
  try { return new Intl.NumberFormat(state.lang === 'he' ? 'he-IL' : 'en-GB', { style: 'currency', currency: cur || 'EUR', maximumFractionDigits: 0 }).format(v); }
  catch { return `${v} ${cur || ''}`; }
}

function drawTools() {
  // CSV, or ready for a CRM import (HubSpot / Salesforce column names)
  const menu = h('div', { class: 'menu-list', hidden: true, role: 'menu', style: 'inset-inline-end:0;min-width:220px' },
    h('button', { type: 'button', role: 'menuitem', onclick: () => download('ExportLeads', { scope }) }, icon('download', 15), t('leads.exportCsv')),
    h('button', { type: 'button', role: 'menuitem', onclick: () => download('ExportLeads', { scope, format: 'hubspot' }) }, icon('download', 15), t('leads.exportHubspot')),
    h('button', { type: 'button', role: 'menuitem', onclick: () => download('ExportLeads', { scope, format: 'salesforce' }) }, icon('download', 15), t('leads.exportSalesforce')));
  const exportBtn = h('div', { class: 'menu' },
    h('button', { class: 'btn btn-outline', 'aria-haspopup': 'true', onclick: e => { e.stopPropagation(); menu.hidden = !menu.hidden; } }, icon('download', 16), t('leads.export')),
    menu);
  document.addEventListener('click', () => { menu.hidden = true; });
  clear(toolsEl).append(
    exportBtn,
    h('a', { class: 'btn btn-primary', href: 'meetings.html?tab=past' }, icon('star', 16), t('leads.rateMeetings')));
}

function drawTabs() {
  if (!state.me.companyAdmin) return;
  tabsEl.hidden = false;
  clear(tabsEl).append(...['mine', 'company'].map(k => h('button', { role: 'tab', class: k === scope ? 'active' : '', 'aria-selected': String(k === scope),
    onclick: () => { scope = k; history.replaceState(null, '', `?scope=${k}`); drawTabs(); drawTools(); load(); } }, t(`leads.tab.${k}`))));
}

function drawFilters(r) {
  clear(filtersEl).append(
    h('button', { class: !status && !dueOnly ? 'active' : '', onclick: () => { status = ''; dueOnly = false; load(); } }, t('common.all'), h('span', { class: 'n' }, r.total)),
    ...STATUSES.map(s => h('button', { class: status === s ? 'active' : '', onclick: () => { status = s; dueOnly = false; load(); } },
      t(`lead.status.${s}`), h('span', { class: 'n' }, r.counts[s] || 0))),
    h('button', { class: dueOnly ? 'active' : '', onclick: () => { dueOnly = !dueOnly; status = ''; load(); } }, icon('clock', 13), ' ', t('leads.due'), h('span', { class: 'n' }, r.due)));
}

function leadCard(l) {
  const statusSel = h('select', { class: 'input', 'aria-label': t('lead.status'), onchange: () => update(l, { leadStatus: statusSel.value }) },
    STATUSES.map(s => h('option', { value: s, selected: s === l.leadStatus }, t(`lead.status.${s}`))));
  const assignSel = l.canAssign && team.length > 1 ? h('select', { class: 'input', 'aria-label': t('leads.assignee'), onchange: () => update(l, { assigneeId: Number(assignSel.value) }) },
    team.map(p => h('option', { value: p.id, selected: p.id === l.assignee.id }, p.fullName))) : null;
  const date = h('input', { class: 'input', type: 'date', value: l.followUpDate || '', 'aria-label': t('notes.followUpDate'),
    onchange: () => update(l, { followUpDate: date.value }) });
  const value = money(l.estimatedValue, l.currency);
  return h('article', { class: 'card lead' },
    h('div', {},
      h('div', { class: 'row', style: 'gap:10px' }, orgLogoEl({ name: l.with.orgName, orgLogoUrl: l.with.orgLogoUrl, color: l.with.orgColor }, 'sq'),
        h('div', { style: 'min-width:0' }, h('b', { class: 'ellipsis', style: 'display:block' }, l.with.fullName), h('span', { class: 'small muted' }, personSub(l.with)))),
      h('div', { class: 'meta' },
        h('span', { class: 'chip' }, icon('calendar', 12), `${fmtDay(l.date)} ${l.start}`),
        starsEl(l.rating, 13),
        l.interest ? h('span', { class: 'chip' }, t('notes.interestShort', { level: t(`notes.interest.${l.interest}`) })) : null),
      l.subject ? h('div', { class: 'small muted', style: 'margin-top:6px' }, l.subject) : null),
    h('div', {},
      l.notes ? h('div', { class: 'txt', dir: 'auto' }, l.notes) : h('div', { class: 'txt muted' }, t('leads.noNotes')),
      l.discoveredInterests ? h('div', { class: 'small', style: 'margin-top:6px' }, h('b', {}, `${t('notes.discovered')}: `), h('span', { dir: 'auto' }, l.discoveredInterests)) : null,
      l.followUp ? h('div', { class: `next${l.followUpDue ? ' due' : ''}` }, icon(l.followUpDue ? 'warn' : 'arrow', 13), ' ', h('span', { dir: 'auto' }, l.followUp)) : null,
      scope === 'company' || !l.mine ? h('div', { class: 'small muted', style: 'margin-top:6px' }, t('leads.by', { name: l.owner.fullName })) : null),
    h('div', { class: 'side' },
      h('span', { class: `chip lead-${l.leadStatus}`, style: 'justify-self:start' }, t(`lead.status.${l.leadStatus}`)),
      statusSel,
      h('label', { class: 'small' }, t('notes.followUpDate')), date,
      assignSel ? h('label', { class: 'small' }, t('leads.assignee')) : null, assignSel,
      !assignSel && l.assignee.id !== l.owner.id ? h('span', { class: 'small' }, t('leads.assignedTo', { name: l.assignee.fullName })) : null,
      value ? h('span', { class: 'value' }, value) : null,
      l.mine ? h('button', { class: 'btn btn-outline btn-sm', onclick: () => openNotes(l) }, icon('edit', 14), t('notes.edit')) : null));
}

async function openNotes(l) {
  try {
    const { meeting } = await api('GetMeeting', { id: l.meetingId });
    noteDialog(meeting, load);
  } catch (err) { showError(err); }
}

async function update(l, body) {
  try {
    await api('UpdateLead', { id: l.id }, body);
    toast(t('profile.saved'), 'ok');
    load();
  } catch (err) { showError(err); load(); }
}

async function load() {
  clear(listEl).append(loadingEl());
  try {
    const r = await api('GetLeads', { scope, status, due: dueOnly });
    drawFilters(r);
    clear(listEl);
    if (!r.items.length) {
      listEl.append(h('div', { class: 'card card-pad empty' }, h('p', {}, t(r.total ? 'leads.noneFiltered' : 'leads.empty')),
        r.total ? null : h('a', { class: 'btn btn-primary', href: 'meetings.html?tab=past', style: 'margin-top:10px' }, icon('star', 15), t('leads.rateMeetings'))));
      return;
    }
    r.items.forEach(l => listEl.append(leadCard(l)));
  } catch (err) { clear(listEl); showError(err); }
}

try { team = (await api('GetCompany')).members.map(m => m.person); } catch { team = []; }
drawTabs();
drawTools();
load();

})().catch(err => { console.error(err); showError(err); });
