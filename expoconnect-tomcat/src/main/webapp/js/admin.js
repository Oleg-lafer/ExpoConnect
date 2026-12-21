(async () => {
'use strict';


await init('admin');
if (!isStaff()) location.replace('home.html');

// Super-admins can pick their event while the Operations data loads.
async function loadEventPicker() {
  if (!state.account?.superAdmin) return;
  try {
    const evs = await api('GetMyEvents');
    if (evs.length > 1) {
      const pick = h('select', { class: 'input event-pick', id: 'event-pick', 'aria-label': t('admin.eventPick') },
        evs.map(e => h('option', { value: e.id, selected: e.id === state.event?.id },
          `${e.name} · ${eventDatesLabel(e)} · ${t(`eventStatus.${e.status}`)}`)));
      pick.addEventListener('change', async () => {
        pick.disabled = true;
        try {
          await api('EnterEvent', { id: pick.value });
          location.reload();
        } catch (err) { showError(err); pick.disabled = false; }
      });
      document.querySelector('.page-head > div').append(h('label', { class: 'event-pick-wrap' }, h('span', {}, t('admin.eventPick')), pick));
    }
  } catch { /* the page works without the picker */ }
}

// ---------------------------------------------------------------- tools: book on behalf, export, print
const toolsEl = document.getElementById('tools');
const exportMenu = h('div', { class: 'menu-list', hidden: true, style: 'min-width:240px' },
  h('button', { type: 'button', onclick: () => download('ExportMeetings', { day }) }, icon('download', 15), t('admin.exportDay')),
  h('button', { type: 'button', onclick: () => download('ExportMeetings') }, icon('download', 15), t('admin.exportAll')),
  h('button', { type: 'button', onclick: () => download('ExportParticipants') }, icon('download', 15), t('admin.exportPeople')),
  h('button', { type: 'button', onclick: () => download('ExportSummary') }, icon('download', 15), t('admin.exportSummary')),
  h('button', { onclick: () => { exportMenu.hidden = true; window.print(); } }, icon('print', 15), t('admin.print')));
toolsEl.append(
  h('button', { class: 'btn btn-primary', type: 'button', 'aria-label': t('request.book'), onclick: () => openRequestDialog({ onDone: () => load() }) },
    icon('plus', 16), h('span', { class: 'lbl' }, t('request.book'))),
  h('button', { class: 'btn btn-outline', type: 'button', onclick: bookDialog }, icon('users', 16), t('admin.bookForAttendees')),
  h('div', { class: 'menu' },
    h('button', { class: 'btn btn-outline', 'aria-haspopup': 'true', onclick: e => { e.stopPropagation(); exportMenu.hidden = !exportMenu.hidden; } },
      icon('download', 16), h('span', { class: 'lbl' }, t('admin.export'))), exportMenu));

const ev = state.event;
const today = eventNow(ev.timezone).day;
let day = ev.days.includes(today) ? today : ev.startDate;
let timer;

const daysEl = document.getElementById('days');
const kpisEl = document.getElementById('kpis');
const chartEl = document.getElementById('chart');
const sectorsEl = document.getElementById('sectors');
const tablesEl = document.getElementById('tables');
const occEl = document.getElementById('occ');
const meetingsEl = document.getElementById('meetings');
const q = document.getElementById('q');
const statusSel = document.getElementById('status');

statusSel.append(h('option', { value: '' }, `${t('admin.status')}: ${t('common.all')}`),
  ['CONFIRMED', 'CHECKED_IN', 'COMPLETED', 'PENDING', 'RESCHEDULE_PROPOSED', 'NO_SHOW', 'DECLINED', 'CANCELLED', 'EXPIRED']
    .map(s => h('option', { value: s }, t(`status.${s}`))));
q.addEventListener('input', () => { clearTimeout(timer); timer = setTimeout(() => loadMeetings(), 250); });
statusSel.addEventListener('change', () => loadMeetings());

function renderDays() {
  clear(daysEl);
  ev.days.forEach(d => daysEl.append(h('button', { class: d === day ? 'active' : '', role: 'tab', 'aria-selected': d === day ? 'true' : 'false',
    onclick: () => { day = d; renderDays(); load(); } }, fmtDay(d))));
}

function kpi(value, label, cls = '') { return h('div', { class: `card kpi ${cls}` }, h('b', {}, value), h('span', {}, label)); }

function barChart(buckets) {
  const W = 640, H = 220, padL = 28, padB = 24, padT = 10;
  const max = Math.ceil(Math.max(4, ...buckets.map(b => b.planned)) / 4) * 4; // even integer ticks
  const bw = (W - padL) / buckets.length;
  const y = v => H - padB - (v / max) * (H - padB - padT);
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', t('admin.perHour'));
  const add = (tag, attrs, text) => { const el = document.createElementNS(ns, tag); Object.entries(attrs).forEach(([k, v]) => el.setAttribute(k, v)); if (text != null) el.textContent = text; svg.append(el); return el; };
  for (let i = 0; i <= 4; i++) {
    const v = Math.round((max / 4) * i);
    add('line', { x1: padL, x2: W, y1: y(v), y2: y(v), stroke: '#E2E8F0', 'stroke-width': 1 });
    add('text', { x: padL - 6, y: y(v) + 3, 'text-anchor': 'end', 'font-size': 10, fill: '#64748B' }, v);
  }
  buckets.forEach((b, i) => {
    const x = padL + i * bw;
    const w = Math.max(6, bw * 0.34);
    const r1 = add('rect', { x: x + bw / 2 - w - 1, y: y(b.planned), width: w, height: Math.max(0, H - padB - y(b.planned)), rx: 3, fill: '#1B6EC2' });
    r1.append(Object.assign(document.createElementNS(ns, 'title'), { textContent: `${b.hour} · ${t('admin.planned')}: ${b.planned}` }));
    const r2 = add('rect', { x: x + bw / 2 + 1, y: y(b.held), width: w, height: Math.max(0, H - padB - y(b.held)), rx: 3, fill: '#0F9D7A' });
    r2.append(Object.assign(document.createElementNS(ns, 'title'), { textContent: `${b.hour} · ${t('admin.held')}: ${b.held}` }));
    add('text', { x: x + bw / 2, y: H - 8, 'text-anchor': 'middle', 'font-size': 10, fill: '#64748B' }, b.hour);
  });
  return svg;
}

function load(refresh = false) {
  return Promise.all([loadDashboard(refresh), loadMeetings(refresh === true ? 'refresh' : 'reset')]);
}

let dashboardRequest = 0;
async function loadDashboard(refresh) {
  const current = ++dashboardRequest;
  if (refresh !== true) clear(kpisEl).append(loadingEl());
  try {
    const r = await api('GetAdminDashboard', { day });
    if (current !== dashboardRequest) return;
    const k = r.kpis;
    clear(kpisEl).append(
      kpi(k.planned, t('kpi.planned'), 'hl'),
      kpi(k.activeNow, t('kpi.activeNow'), k.activeNow > 0 ? 'live' : ''),
      kpi(`${k.tableOccupancyPct}%`, t('kpi.tableOccupancy')),
      kpi(k.pendingRequests, t('kpi.pending')),
      kpi(`${k.acceptanceRatePct}%`, t('kpi.acceptance')),
      kpi(k.completed, t('kpi.completed')),
      kpi(k.noShows, t('kpi.noShows')),
      k.waitlisted ? kpi(k.waitlisted, t('kpi.waitlisted'), 'warn') : kpi(k.needsReview, t('kpi.needsReview')));

    clear(chartEl).append(barChart(r.perHour));

    clear(sectorsEl);
    const maxSector = Math.max(1, ...r.byCategory.map(c => c.count));
    r.byCategory.forEach(c => sectorsEl.append(h('span', {}, c.name),
      h('div', { class: 'track' }, h('i', { style: `width:${(100 * c.count) / maxSector}%;background:${c.color}` })),
      h('b', {}, c.count)));

    occEl.textContent = `${t('kpi.tableOccupancy')}: ${k.tableOccupancyPct}%`;
    const grid = h('div', { class: 'tgrid', style: `grid-template-columns:max-content repeat(${r.slotTimes.length}, minmax(14px,1fr))` });
    grid.append(h('span'));
    r.slotTimes.forEach((s, i) => grid.append(h('span', { class: 'hd' }, i % 2 === 0 ? s : '')));
    r.tables.forEach(row => {
      grid.append(h('span', { class: 'lbl', title: row.zone }, row.code));
      row.cells.forEach((c, i) => grid.append(h('span', {
        class: `cell${c.meetingId ? ` on st-${c.status}` : ''}`,
        title: c.meetingId ? `${r.slotTimes[i]} · ${c.label}` : `${r.slotTimes[i]} · ${t('admin.free')}`,
        onclick: c.meetingId ? () => openMeetingDialog(c.meetingId, load) : null,
      })));
    });
    clear(tablesEl).append(grid);
    markExpo('operations-dashboard-ready');
  } catch (err) {
    if (current !== dashboardRequest) return;
    clear(kpisEl);
    showError(err);
  }
}

// a busy day can have hundreds of meetings: 100 at a time, "Show more" for the rest
const MEETINGS_PAGE = 100;
const MEETINGS_REFRESH_SIZE = 2 * MEETINGS_PAGE;
let meetingsList = [];
let meetingsPages = 0;
let meetingsFilter = '';
let meetingsRequest;

function meetingFilters() {
  return { day, q: q.value.trim(), status: statusSel.value };
}

async function loadMeetings(mode = 'reset') {
  const filters = meetingFilters();
  const filterKey = JSON.stringify(filters);
  const sameFilter = filterKey === meetingsFilter;
  if (mode === 'more' && (!sameFilter || !meetingsPages || meetingsRequest)) return;
  if (mode === 'refresh' && meetingsRequest) return;

  meetingsRequest?.abort();
  const request = new AbortController();
  meetingsRequest = request;
  const more = mode === 'more';
  const pageCount = mode === 'refresh' && sameFilter ? Math.max(1, meetingsPages) : 1;
  const getPage = (page, size) => readApi('GetEventMeetings', { ...filters, page, size }, request.signal);
  try {
    let pages;
    if (more) {
      pages = [await getPage(meetingsPages, MEETINGS_PAGE)];
    } else {
      // Refresh adjacent pages in pairs using the API's 200-item page size.
      const requests = Array.from({ length: Math.floor(pageCount / 2) },
        (_, page) => getPage(page, MEETINGS_REFRESH_SIZE));
      if (pageCount % 2) requests.push(getPage(pageCount - 1, MEETINGS_PAGE));
      pages = await Promise.all(requests);
    }
    if (request.signal.aborted || filterKey !== JSON.stringify(meetingFilters())) return;
    const lastPage = pages.at(-1);
    const items = pages.flatMap(page => page.items);
    const list = more ? [...new Map([...meetingsList, ...items].map(m => [m.id, m])).values()] : items;
    meetingsFilter = filterKey;
    meetingsList = list;
    meetingsPages = more ? meetingsPages + 1 : pageCount;
    // A shrinking result set may make some of the refreshed pages empty.
    meetingsPages = Math.min(meetingsPages, Math.max(1, Math.ceil(lastPage.total / MEETINGS_PAGE)));
    const moreBtn = lastPage.hasMore ? h('div', { style: 'display:flex;justify-content:center;padding:12px' },
      h('button', { class: 'btn btn-outline', onclick: async event => {
        const button = event.currentTarget;
        button.disabled = true;
        try { await loadMeetings('more'); } finally { button.disabled = false; }
      } }, t('admin.showMoreMeetings', { n: lastPage.total - meetingsPages * MEETINGS_PAGE }))) : null;
    const table = h('table', { class: 'data' },
      h('thead', {}, h('tr', {}, [t('admin.time'), t('admin.who'), t('admin.status'), t('admin.location'), ''].map(x => h('th', {}, x)))),
      h('tbody', {}, list.map(m => h('tr', {},
        h('td', { style: 'white-space:nowrap' }, h('b', {}, `${m.start}–${m.end}`)),
        h('td', {}, h('div', { class: 'row', style: 'gap:10px;flex-wrap:nowrap' },
          personEl(m.requester, m.requester.orgName, 'sm'), icon('arrow', 14), personEl(m.recipient, m.recipient.orgName, 'sm'))),
        h('td', {}, statusEl(m.status)),
        h('td', { style: 'white-space:nowrap', title: m.locationText || '' },
          m.locationType === 'TABLE' ? h('span', { class: 'chip' }, icon('table', 12), m.locationCode)
            : m.locationType === 'BOOTH' ? h('span', { class: 'chip' }, icon('pin', 12), t('discover.booth', { code: m.locationCode }))
              : m.locationType === 'ONLINE' ? h('span', { class: 'chip' }, icon('video', 12), t('location.ONLINE'))
                : m.locationType === 'WAITLIST' ? h('span', { class: 'chip chip-warn' }, icon('clock', 12), t('waitlist.short'))
                  : h('span', { class: 'muted' }, '—'),
          m.guests?.length ? h('span', { class: 'chip', style: 'margin-inline-start:4px', title: m.guests.map(g => g.person.fullName).join(', ') }, icon('users', 12), `+${m.guests.length}`) : null),
        h('td', {}, h('div', { class: 'row', style: 'justify-content:flex-end' }, adminActions(m)))))));
    // phones: the same meetings as cards
    const cards = h('div', { class: 'm-cards' }, list.map(m => h('div', { class: 'm-card' },
      h('div', { class: 'top' }, h('b', {}, `${m.start}–${m.end}`), statusEl(m.status)),
      h('div', { class: 'pp' }, personEl(m.requester, m.requester.orgName, 'sm'), personEl(m.recipient, m.recipient.orgName, 'sm')),
      h('div', { class: 'top' }, h('span', { class: 'muted small' }, m.locationText || '—'), h('div', { class: 'acts' }, adminActions(m))))));
    clear(meetingsEl).append(...(list.length ? [table, cards, moreBtn] : [h('p', { class: 'empty' }, t('meetings.empty'))]).filter(Boolean));
    markExpo('operations-meetings-ready');
  } catch (err) {
    if (!request.signal.aborted && filterKey === JSON.stringify(meetingFilters())) showError(err);
    request.abort();
  } finally {
    if (meetingsRequest === request) meetingsRequest = undefined;
  }
}

// ---------------------------------------------------------------- book a meeting on someone's behalf
let peopleCache = null;
async function bookable() {
  if (!peopleCache) {
    const all = await api('GetPeople');
    peopleCache = all.filter(r => r.approval === 'APPROVED' && !['ORGANIZER', 'COORDINATOR'].includes(r.person.type)).map(r => r.person);
  }
  return peopleCache;
}

function personPicker(placeholder, onChange) {
  let chosen = null;
  const input = h('input', { class: 'input', placeholder, autocomplete: 'off' });
  const suggest = h('div', { class: 'suggest', hidden: true });
  const picked = h('div', { class: 'picked', hidden: true });
  const wrap = h('div', { class: 'picker' }, input, suggest, picked);
  const show = async () => {
    const term = input.value.trim().toLowerCase();
    const list = (await bookable()).filter(p => !term || `${p.fullName} ${p.organization.name}`.toLowerCase().includes(term)).slice(0, 8);
    clear(suggest).hidden = !list.length;
    list.forEach(p => suggest.append(h('button', { type: 'button', onclick: () => choose(p) }, avatarEl(p, 'sm'),
      h('span', { class: 'ellipsis' }, h('b', {}, p.fullName), h('span', { class: 'muted small' }, ` · ${p.organization.name}`)))));
  };
  const choose = p => {
    chosen = p;
    input.hidden = true; suggest.hidden = true;
    clear(picked).hidden = false;
    picked.append(personEl(p, `${t(`type.${p.type}`)} · ${p.organization.name}`, 'sm'),
      h('button', { type: 'button', class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': t('common.edit'), onclick: () => {
        chosen = null; picked.hidden = true; input.hidden = false; input.value = ''; input.focus(); onChange(null);
      } }, icon('x', 14)));
    onChange(p);
  };
  input.addEventListener('input', show);
  input.addEventListener('focus', show);
  input.addEventListener('blur', () => setTimeout(() => { suggest.hidden = true; }, 150));
  wrap.value = () => chosen;
  return wrap;
}

function bookDialog() {
  const d = modal({ title: t('admin.bookForAttendees'), subtitle: t('admin.bookHelp'), wide: true });
  let a = null, b = null, slot = null, bookDay = day, duration = ev.defaultDurationMinutes, location = 'TABLE', confirm = true;
  const slotsEl = h('div', { class: 'slots-grid' });
  const slotHint = h('p', { class: 'small muted' }, t('admin.pickBoth'));
  const pa = personPicker(t('admin.personA'), p => { a = p; loadSlots(); });
  const pb = personPicker(t('admin.personB'), p => { b = p; loadSlots(); });
  const daySeg = h('div', { class: 'seg day-seg' });
  const drawDays = () => { clear(daySeg); ev.days.forEach(x => daySeg.append(h('button', { type: 'button', class: x === bookDay ? 'active' : '', onclick: () => { bookDay = x; drawDays(); loadSlots(); } }, fmtDay(x)))); };
  drawDays();
  const durSel = h('select', { class: 'input', style: 'width:auto', onchange: e => { duration = Number(e.target.value); loadSlots(); } },
    ev.durations.map(x => h('option', { value: x, selected: x === duration }, t('common.minutes', { n: x }))));
  const subject = h('input', { class: 'input', placeholder: t('request.subjectPh'), maxlength: 120 });
  const locSeg = h('div', { class: 'seg' }, ['TABLE', 'BOOTH', 'ONLINE'].map(l => h('button', { type: 'button', class: l === location ? 'active' : '',
    onclick: e => { location = l; locSeg.querySelectorAll('button').forEach(x => x.classList.toggle('active', x === e.currentTarget)); drawSlots(); } }, t(`location.${l}`))));
  const modeSeg = h('div', { class: 'seg wrap-seg' }, [[true, t('admin.confirmNow')], [false, t('admin.sendAsRequest')]].map(([v, l]) => h('button', { type: 'button', class: v === confirm ? 'active' : '',
    onclick: e => { confirm = v; modeSeg.querySelectorAll('button').forEach(x => x.classList.toggle('active', x === e.currentTarget)); } }, l)));
  const err = h('div', { class: 'alert error', hidden: true });

  let slots = [];
  async function loadSlots(pick) {
    slot = null;
    if (!a || !b) { clear(slotsEl); slotHint.textContent = t('admin.pickBoth'); return; }
    if (a.id === b.id) { clear(slotsEl); slotHint.textContent = t('admin.samePerson'); return; }
    clear(slotsEl).append(loadingEl());
    try {
      const r = await api('GetPairAvailability', { a: a.id, b: b.id, date: bookDay, duration });
      slots = r.days[0]?.slots || [];
      const free = slots.filter(s => s.free).length;
      slotHint.textContent = free ? t('admin.freeSlots', { n: free }) : t('admin.noFreeSlots');
      if (pick && slots.some(s => s.free && s.time === pick)) slot = pick;
      drawSlots();
    } catch (ex) { clear(slotsEl); showError(ex); }
  }
  // free times when every table is taken are striped (only matters for a meeting at a table)
  function drawSlots() {
    const tableMatters = location === 'TABLE';
    clear(slotsEl).append(...slots.map(s => {
      const full = s.free && s.noTable && tableMatters;
      return h('button', { type: 'button', disabled: !s.free, class: `${s.time === slot ? 'on' : ''}${full ? ' no-table' : ''}`,
        title: s.free ? (full ? t('request.noTableSlot') : '') : t(`request.slot.${s.reason.startsWith('me:') ? 'me' : s.reason === 'inPast' ? 'inPast' : 'them'}`, { name: '' }),
        onclick: e => { slot = s.time; slotsEl.querySelectorAll('button').forEach(x => x.classList.toggle('on', x === e.currentTarget)); } }, s.time);
    }));
    if (tableMatters && slots.some(s => s.free && s.noTable)) {
      slotsEl.append(h('p', { class: 'small muted', style: 'grid-column:1/-1;display:flex;gap:6px;align-items:center' }, h('i', { class: 'no-table-dot' }), t('request.noTableLegend')));
    }
  }

  d.body.append(h('div', { class: 'stack', style: 'gap:14px' },
    h('div', { class: 'form-grid' }, h('div', { class: 'field' }, h('span', {}, t('admin.personA')), pa), h('div', { class: 'field' }, h('span', {}, t('admin.personB')), pb)),
    h('div', { class: 'row wrap', style: 'gap:10px' }, daySeg, durSel),
    h('div', { class: 'stack', style: 'gap:6px' }, slotHint, slotsEl),
    h('div', { class: 'form-grid' }, h('label', { class: 'field' }, h('span', {}, t('request.subject')), subject),
      h('div', { class: 'field' }, h('span', {}, t('request.location')), locSeg)),
    h('div', { class: 'field' }, h('span', {}, t('admin.how')), modeSeg),
    err));
  const book = async allowWaitlist => {
    await api('BookMeeting', {}, { requesterId: a.id, recipientId: b.id, date: bookDay, time: slot, durationMinutes: duration, subject: subject.value, locationPreference: location, confirm, allowWaitlist });
    d.close();
    toast(t(allowWaitlist ? 'waitlist.booked' : confirm ? 'admin.booked' : 'admin.requestSent'), 'ok');
    load();
  };
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    if (!a || !b || !slot) { err.textContent = t('admin.pickSlot'); err.hidden = false; return; }
    save.disabled = true;
    try {
      await book(false);
    } catch (ex) {
      clear(err).append(ex.message);
      // no table free: a time when a table is free (one click picks it), another place, or book anyway and wait
      if (ex.body?.error === 'noTable') {
        const alts = ex.body.alternatives || [];
        if (alts.length) err.append(h('div', { class: 'small', style: 'margin-top:8px' }, t('waitlist.otherTimesBoth')),
          h('div', { class: 'row wrap', style: 'margin-top:6px' }, alts.map(x => h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => {
            err.hidden = true;
            if (x.date !== bookDay) { bookDay = x.date; drawDays(); }
            loadSlots(x.time);
          } }, icon('clock', 14), `${fmtDay(x.date)} · ${x.time}`))));
        err.append(h('div', { class: 'small', style: 'margin-top:8px' }, t(ex.body.booth ? 'waitlist.orBoothOnline' : 'waitlist.orOnline', { booth: ex.body.booth || '' })),
          h('div', { style: 'margin-top:8px' }, h('button', { class: 'btn btn-outline btn-sm', onclick: async () => {
            try { await book(true); } catch (e2) { showError(e2); }
          } }, icon('table', 14), t('waitlist.bookAnyway'))));
      }
      err.hidden = false; save.disabled = false;
    }
  } }, icon('check', 16), t('admin.bookIt'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

function adminActions(m) {
  const out = [];
  const iconBtn = (name, label, onclick) => h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': label, title: label, onclick }, icon(name, 15));
  const agreed = ['CONFIRMED', 'CHECKED_IN'].includes(m.status) || (m.status === 'RESCHEDULE_PROPOSED' && m.previouslyConfirmed);
  if (agreed) out.push(iconBtn('table', t('admin.reassign'), () => reassign(m)));
  if (m.status === 'CONFIRMED') out.push(iconBtn('users', t('admin.checkIn'), () => act('CheckInMeeting', { id: m.id })));
  if (['CONFIRMED', 'CHECKED_IN'].includes(m.status) && new Date(m.startAt) <= new Date()) {
    out.push(iconBtn('check', t('admin.markCompleted'), () => act('SetMeetingOutcome', { id: m.id }, { status: 'COMPLETED' })));
    if (m.status === 'CONFIRMED') out.push(iconBtn('ban', t('admin.markNoShow'), () => act('SetMeetingOutcome', { id: m.id }, { status: 'NO_SHOW' })));
  }
  out.push(iconBtn('more', t('common.more'), () => openMeetingDialog(m.id, load)));
  return out;
}

async function act(command, fields, data) {
  try { await api(command, fields, data); toast(t('admin.updated'), 'ok'); load(); } catch (err) { showError(err); }
}

async function reassign(m) {
  const dlg = modal({ title: t('admin.reassignTitle'), subtitle: `${m.requester.orgName} × ${m.recipient.orgName} · ${m.start}–${m.end}` });
  dlg.body.append(loadingEl());
  try {
    const tables = await api('GetFreeTables', { id: m.id });
    const sel = h('select', { class: 'input' }, tables.map(x => h('option', { value: x.id }, `${x.code} · ${x.zone}`)));
    const reason = h('input', { class: 'input', placeholder: t('admin.reasonRequired') });
    clear(dlg.body).append(tables.length ? h('div', { class: 'stack' }, sel, reason) : h('p', { class: 'muted' }, t('admin.noFreeTables')));
    dlg.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => dlg.close() }, t('common.cancel')),
      h('button', { class: 'btn btn-primary', disabled: !tables.length, onclick: async () => {
        try {
          await api('ReassignTable', { id: m.id }, { resourceId: Number(sel.value), reason: reason.value });
          dlg.close(); toast(t('admin.updated'), 'ok'); load();
        } catch (err) { showError(err); }
      } }, t('common.save')));
  } catch (err) { clear(dlg.body).append(h('div', { class: 'alert error' }, err.message)); }
}

// ---------------------------------------------------------------- registrations waiting for approval
const regsEl = document.getElementById('regs');
const regList = document.getElementById('regList');
const regCount = document.getElementById('regCount');

async function loadRegistrations() {
  if (!isOrganizer()) return; // coordinators run meetings, organizers decide who gets in
  try {
    const r = await api('GetRegistrations', { status: 'PENDING' });
    regsEl.hidden = r.items.length === 0;
    regCount.textContent = r.pending;
    clear(regList).append(...r.items.map(regRow));
  } catch (err) { showError(err); }
}

function regRow(reg) {
  const p = reg.person;
  const decide = async (action, body) => {
    try {
      await api(action === 'approve' ? 'ApproveRegistration' : 'RejectRegistration', { id: p.id }, body);
      toast(t(action === 'approve' ? 'admin.approvedMsg' : 'admin.rejectedMsg'), action === 'approve' ? 'ok' : '');
      loadRegistrations();
      load();
    } catch (err) { showError(err); }
  };
  return h('div', { class: 'reg-row' },
    h('div', { class: 'stack', style: 'gap:6px;min-width:0' },
      personEl(p, [p.title, p.organization.name].filter(Boolean).join(' · ')),
      h('div', { class: 'row wrap small muted', style: 'gap:6px' },
        h('span', { class: 'chip' }, t(`type.${p.type}`)),
        h('span', { class: 'chip' }, icon('mail', 12), reg.email),
        h('span', {}, t('admin.registeredAt', { time: reg.registeredAt ? `${fmtDay(reg.registeredAt.slice(0, 10))} ${reg.registeredAt.slice(11)}` : '' })))),
    h('div', { class: 'stack', style: 'gap:6px;min-width:0' },
      h('div', { class: 'row wrap', style: 'gap:4px' }, p.interests.map(catChip)),
      p.businessNeed ? h('div', { class: 'need' }, p.businessNeed) : null,
      h('div', { class: 'small muted' }, [p.organization.country, p.organization.website].filter(Boolean).join(' · '))),
    h('div', { class: 'acts' },
      h('button', { class: 'btn btn-primary btn-sm', onclick: () => decide('approve') }, icon('check', 15), t('admin.approve')),
      h('button', { class: 'btn btn-danger btn-sm', onclick: async () => {
        const c = await confirmDialog({ title: t('admin.rejectTitle'), text: p.fullName, withReason: true, confirmLabel: t('admin.reject'), danger: true });
        if (c.ok) decide('reject', { reason: c.reason });
      } }, t('admin.reject'))));
}

// ---------------------------------------------------------------- reported chat messages (spec 10.3 moderation)
const reportsEl = document.getElementById('chat-reports');
const reportList = document.getElementById('reportList');
const reportCount = document.getElementById('reportCount');

async function loadReports() {
  try {
    const items = (await api('GetChatReports')).filter(r => !r.reviewed);
    reportsEl.hidden = items.length === 0;
    reportCount.textContent = items.length;
    clear(reportList).append(...items.map(r => h('div', { class: 'reg-row report-row' },
      h('div', { class: 'stack', style: 'gap:6px;min-width:0' },
        personEl(r.from, r.from.orgName, 'sm'),
        h('div', { class: 'small muted' }, t('admin.reportedBy', { name: r.reportedBy.fullName, time: `${fmtDay(r.reportedAt.slice(0, 10))} ${r.reportedAt.slice(11, 16)}` }))),
      h('div', { class: 'stack', style: 'gap:6px;min-width:0' },
        h('div', { class: 'need', dir: 'auto' }, r.body),
        r.reason ? h('div', { class: 'small', dir: 'auto' }, h('b', {}, `${t('admin.reportReason')}: `), r.reason) : null),
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-danger btn-sm', onclick: () => review(r, 'hide') }, icon('eyeOff', 15), t('admin.hideMessage')),
        h('button', { class: 'btn btn-ghost btn-sm', onclick: () => review(r, 'dismiss') }, t('admin.dismissReport'))))));
  } catch { reportsEl.hidden = true; }
}

async function review(r, action) {
  try {
    await api('ReviewChatReport', { id: r.id }, { action });
    toast(t(action === 'hide' ? 'admin.messageHidden' : 'admin.reportDismissed'), 'ok');
    loadReports();
  } catch (err) { showError(err); }
}

document.addEventListener('click', e => { if (!e.target.closest('.menu')) exportMenu.hidden = true; });
renderDays();
load();
loadEventPicker();
loadRegistrations().then(() => { if (location.hash === '#registrations') regsEl.scrollIntoView({ behavior: 'smooth' }); });
loadReports().then(() => { if (location.hash === '#chat-reports' && !reportsEl.hidden) reportsEl.scrollIntoView({ behavior: 'smooth' }); });
setInterval(() => { if (!document.querySelector('.overlay')) { load(true); loadRegistrations(); loadReports(); } }, 60_000);

})().catch(err => { console.error(err); showError(err); });
