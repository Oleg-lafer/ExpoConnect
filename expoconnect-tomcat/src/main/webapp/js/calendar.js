// Calendar page — layout and interactions modelled on Google Calendar:
// day / week / month / schedule views, mini month, filters, click-or-drag to create,
// drag a meeting to move it, and a quick-view popover. Data comes from the GetCalendar command.
(async () => {
'use strict';


await init('calendar');
if (isStaff()) location.replace('admin.html');

const HOUR = 48;      // px per hour, matches --hour in calendar.css
const SNAP = 15;      // minutes
const ev = state.event;
const tz = ev.timezone;
const eventDays = new Set(ev.days);
const dayStartMin = toMinutes(ev.dayStart);
const dayEndMin = toMinutes(ev.dayEnd);
const rtl = state.lang === 'he';

const FILTERS = [
  ['confirmed', 'calendar.filter.confirmed', '#1B6EC2'],
  ['awaitingMe', 'calendar.filter.awaitingMe', '#2F7DF6'],
  ['sent', 'calendar.filter.sent', '#8DB3E2'],
  ['open', 'calendar.filter.open', '#0F9D7A'],
  ['blocks', 'calendar.filter.blocks', '#94A3B8'],
  ['google', 'calendar.filter.google', '#64748B'],
  ['closed', 'calendar.filter.closed', '#CBD5E1'],
];
const SWATCH = { confirmed: '#1B6EC2', awaitingMe: '#2F7DF6', sent: '#8DB3E2', proposal: '#6C4AB6', closed: '#CBD5E1', block: '#94A3B8', open: '#0F9D7A', google: '#64748B' };

function readPref(key, fallback) { try { return JSON.parse(localStorage.getItem(key)) ?? fallback; } catch { return fallback; } }
function writePref(key, value) { try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* ignore */ } }

const url = new URLSearchParams(location.search);
const S = {
  view: url.get('view') || readPref('expo.cal.view', innerWidth < 720 ? 'day' : 'week'),
  anchor: url.get('date') || (eventDays.has(eventNow(tz).day) ? eventNow(tz).day : ev.startDate),
  mini: null,
  data: null,
  filters: { open: true, ...readPref('expo.cal.filters', { confirmed: true, awaitingMe: true, sent: true, blocks: true, google: true, closed: false }) },
};
S.mini = S.anchor.slice(0, 8) + '01';

const appEl = document.getElementById('app');
const viewEl = document.getElementById('view');
const titleEl = document.getElementById('title');
const viewSelect = document.getElementById('view-select');

// ---------------------------------------------------------------- toolbar & sidebar wiring
document.getElementById('create-ic').append(icon('plus', 18));
document.getElementById('toggle-side').append(icon('menu', 20));
document.getElementById('prev').append(icon(rtl ? 'right' : 'left', 20));
document.getElementById('next').append(icon(rtl ? 'left' : 'right', 20));
document.getElementById('toggle-side').addEventListener('click', () => {
  appEl.classList.toggle(innerWidth <= 860 ? 'open-side' : 'collapsed');
});
document.getElementById('today').addEventListener('click', () => go(eventNow(tz).day));
document.getElementById('prev').addEventListener('click', () => step(-1));
document.getElementById('next').addEventListener('click', () => step(1));
viewSelect.value = S.view;
viewSelect.addEventListener('change', () => setView(viewSelect.value));
document.getElementById('create').addEventListener('click', e => {
  const today = eventNow(tz);
  const day = eventDays.has(S.anchor) ? S.anchor : (eventDays.has(today.day) ? today.day : ev.startDate);
  let start = day === today.day ? Math.ceil((today.minutes + 1) / 30) * 30 : 10 * 60;
  start = Math.min(Math.max(start, dayStartMin), dayEndMin - 30);
  openCreate({ day, start, end: start + 30, anchorRect: e.currentTarget.getBoundingClientRect() });
});

document.getElementById('event-info').append(
  h('b', {}, ev.name),
  h('div', {}, `${ev.venue}, ${ev.city}`),
  h('div', {}, `${fmtDay(ev.startDate, { day: 'numeric', month: 'short' })} – ${fmtDay(ev.endDate, { day: 'numeric', month: 'short', year: 'numeric' })}`),
  h('div', {}, `${ev.dayStart}–${ev.dayEnd} · ${tz}`));

function renderFilters() {
  const box = clear(document.getElementById('filters'));
  const g = S.data?.google || {};
  for (const [key, label, color] of FILTERS) {
    if (key === 'google' && !g.connected) continue;
    const input = h('input', { type: 'checkbox', checked: !!S.filters[key] });
    input.addEventListener('change', () => { S.filters[key] = input.checked; writePref('expo.cal.filters', S.filters); renderView(); });
    box.append(h('label', { class: 'filter', style: `--c:${color}` }, input, h('span', { class: 'box' }, icon('check', 12)), t(label)));
  }
}

function renderGoogle() {
  const box = clear(document.getElementById('gcal'));
  const g = S.data?.google || {};
  box.append(h('h4', {}, t('profile.google')));
  if (!g.enabled) box.append(h('p', { class: 'muted small', style: 'padding-inline-start:6px' }, t('calendar.googleOff')));
  else if (g.connected) box.append(h('p', { class: 'small row', style: 'padding-inline-start:6px;color:var(--teal)' }, icon('check', 14), t('calendar.googleConnected')));
  // a browser navigation to the API with this sign-in; Google comes back to the profile page (which says how it went)
  else box.append(h('a', { class: 'btn btn-outline btn-sm', href: apiUrl('ConnectGoogleCalendar', { Token: token() || '', return: 'profile.html', Lang: state.lang }) },
    icon('calendar', 14), t('calendar.connectGoogle')));
}

// ---------------------------------------------------------------- navigation
function range() {
  if (S.view === 'day') return [S.anchor, S.anchor];
  if (S.view === 'week') { const s = addDays(S.anchor, -weekday(S.anchor)); return [s, addDays(s, 6)]; }
  if (S.view === 'month') { const first = S.anchor.slice(0, 8) + '01'; const s = addDays(first, -weekday(first)); return [s, addDays(s, 41)]; }
  return [S.anchor, addDays(S.anchor, 20)];
}
function daysBetween(a, b) { const out = []; for (let d = a; d <= b; d = addDays(d, 1)) out.push(d); return out; }
function step(dir) {
  if (S.view === 'day') go(addDays(S.anchor, dir));
  else if (S.view === 'week') go(addDays(S.anchor, 7 * dir));
  else if (S.view === 'month') { const d = parseDay(S.anchor.slice(0, 8) + '01'); d.setUTCMonth(d.getUTCMonth() + dir); go(d.toISOString().slice(0, 10)); }
  else go(addDays(S.anchor, 14 * dir));
}
function go(day) { S.anchor = day; S.mini = day.slice(0, 8) + '01'; refresh(); }
function setView(v) { S.view = v; viewSelect.value = v; writePref('expo.cal.view', v); refresh(); }

let calendarRequest;
async function refresh() {
  closePopover();
  const [from, to] = range();
  history.replaceState(null, '', `?view=${S.view}&date=${S.anchor}`);
  calendarRequest?.abort();
  const request = new AbortController();
  calendarRequest = request;
  try {
    const data = await readApi('GetCalendar', { from, to }, request.signal);
    if (request.signal.aborted) return;
    S.data = data;
    renderTitle();
    renderMini();
    renderFilters();
    renderGoogle();
    renderView();
  } catch (err) {
    if (!request.signal.aborted) showError(err);
  } finally {
    if (calendarRequest === request) calendarRequest = undefined;
  }
}

function renderTitle() {
  const [from, to] = range();
  const fmt = opts => new Intl.DateTimeFormat(locale(), { timeZone: 'UTC', ...opts });
  let text;
  if (S.view === 'day') text = fmt({ weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' }).format(parseDay(S.anchor));
  else if (S.view === 'month') text = fmt({ month: 'long', year: 'numeric' }).format(parseDay(S.anchor));
  else {
    const a = parseDay(from), b = parseDay(to);
    text = a.getUTCMonth() === b.getUTCMonth()
      ? fmt({ month: 'long', year: 'numeric' }).format(a)
      : `${fmt({ month: 'short' }).format(a)} – ${fmt({ month: 'short', year: 'numeric' }).format(b)}`;
  }
  titleEl.textContent = text;
  document.title = `${text} · ${t('nav.calendar')}`;
}

function renderMini() {
  const box = clear(document.getElementById('mini'));
  const first = S.mini;
  const start = addDays(first, -weekday(first));
  const [rFrom, rTo] = S.view === 'day' || S.view === 'week' ? range() : ['', ''];
  const today = eventNow(tz).day;
  const monthLabel = new Intl.DateTimeFormat(locale(), { timeZone: 'UTC', month: 'long', year: 'numeric' }).format(parseDay(first));
  const shiftMonth = dir => { const d = parseDay(first); d.setUTCMonth(d.getUTCMonth() + dir); S.mini = d.toISOString().slice(0, 10); renderMini(); };
  box.append(h('div', { class: 'mini-head' }, h('b', {}, monthLabel),
    h('div', { class: 'row', style: 'gap:0' },
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': 'Previous month', onclick: () => shiftMonth(-1) }, icon(rtl ? 'right' : 'left', 16)),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': 'Next month', onclick: () => shiftMonth(1) }, icon(rtl ? 'left' : 'right', 16)))));
  const grid = h('div', { class: 'mini-grid' });
  for (let i = 0; i < 7; i++) grid.append(h('span', { class: 'wd' }, fmtDay(addDays(start, i), { weekday: 'narrow' })));
  for (let i = 0; i < 42; i++) {
    const d = addDays(start, i);
    const cls = [d.slice(0, 7) !== first.slice(0, 7) ? 'out' : '', d === today ? 'today' : '', eventDays.has(d) ? 'event' : '',
      d >= rFrom && d <= rTo ? 'in-range' : ''].join(' ');
    grid.append(h('button', { class: cls, onclick: () => go(d), 'aria-label': fmtLongDay(d) }, String(parseDay(d).getUTCDate())));
  }
  box.append(grid);
}

// ---------------------------------------------------------------- items
function meetingKind(m) {
  if (['CANCELLED', 'DECLINED', 'EXPIRED'].includes(m.status)) return 'closed';
  if (m.status === 'RESCHEDULE_PROPOSED' && m.previouslyConfirmed) return 'confirmed';
  if (m.awaitingMe) return 'awaitingMe';
  if (m.status === 'PENDING' || m.status === 'RESCHEDULE_PROPOSED') return 'sent';
  return 'confirmed';
}
const FILTER_OF = { confirmed: 'confirmed', awaitingMe: 'awaitingMe', sent: 'sent', closed: 'closed', block: 'blocks', open: 'open', google: 'google' };

function buildItems() {
  const now = eventNow(tz);
  const out = [];
  for (const m of S.data.meetings) {
    const kind = meetingKind(m);
    const end = m.endMinutes > m.startMinutes ? m.endMinutes : 24 * 60;
    // an open proposal is checked at its new time, so the warning goes on the proposal block
    const clash = hasClash(m);
    const proposalOpen = !!m.proposal && kind !== 'closed';
    out.push({
      key: `m${m.id}`, type: 'meeting', kind, status: m.status, day: m.date, start: m.startMinutes, end, meeting: m,
      title: m.counterpart.fullName, sub: [m.counterpart.orgName, m.locationText].filter(Boolean).join(' · '),
      movable: m.actions.reschedule && kind !== 'closed',
      done: m.date < now.day || (m.date === now.day && end <= now.minutes),
      clash: clash && !proposalOpen,
    });
    if (proposalOpen) {
      out.push({
        key: `p${m.id}`, type: 'proposal', kind: 'proposal', parentKind: kind, day: m.proposal.date, start: m.proposal.startMinutes,
        end: m.proposal.endMinutes, meeting: m, title: `${t('meeting.newTime')}: ${m.counterpart.fullName}`,
        sub: m.proposal.byMe ? '' : m.proposal.byName, clash,
      });
    }
  }
  for (const b of S.data.blocks) {
    const open = b.kind === 'OPEN';
    out.push({ key: `b${b.id}`, type: 'block', kind: open ? 'open' : 'block', day: b.date, start: b.startMinutes, end: b.endMinutes || 24 * 60, block: b,
      title: b.reason || t(open ? 'calendar.openToMeet' : 'calendar.blocked'), sub: t(open ? 'calendar.openToMeet' : 'calendar.blocked') });
  }
  S.data.googleBusy.forEach((g, i) => out.push({ key: `g${i}`, type: 'google', kind: 'google', day: g.date, start: g.startMinutes, end: g.endMinutes, title: t('calendar.googleBusy'), sub: '' }));
  return out.filter(it => it.kind === 'proposal'
    ? (S.filters[FILTER_OF[it.parentKind]] || S.filters.awaitingMe)
    : S.filters[FILTER_OF[it.kind]]);
}

function layout(items) {
  items.sort((a, b) => a.start - b.start || b.end - a.end);
  let cluster = [];
  let clusterEnd = -1;
  const flush = () => {
    const ends = [];
    for (const it of cluster) {
      let c = ends.findIndex(e => e <= it.start);
      if (c < 0) { c = ends.length; ends.push(it.end); } else ends[c] = it.end;
      it.col = c;
    }
    cluster.forEach(it => { it.cols = ends.length; });
  };
  for (const it of items) {
    if (cluster.length && it.start >= clusterEnd) { flush(); cluster = []; clusterEnd = -1; }
    cluster.push(it);
    clusterEnd = Math.max(clusterEnd, it.end);
  }
  if (cluster.length) flush();
  return items;
}

// ---------------------------------------------------------------- views
function renderView() {
  closePopover();
  clear(viewEl);
  const [from, to] = range();
  if (S.view === 'month') viewEl.append(renderMonth(from));
  else if (S.view === 'schedule') viewEl.append(renderSchedule(from, to));
  else renderTimeGrid(daysBetween(from, to));
}

function renderTimeGrid(days) {
  const today = eventNow(tz);
  const items = buildItems();
  const tzLabel = new Intl.DateTimeFormat('en', { timeZone: tz, timeZoneName: 'short' }).formatToParts(new Date()).find(p => p.type === 'timeZoneName')?.value || '';

  const head = h('div', { class: 'tg-head' }, h('div', { class: 'tz' }, tzLabel),
    h('div', { class: 'tg-days', style: `--n:${days.length}` }, days.map(d => h('div', {
      class: `dh${d === today.day ? ' today' : ''}${eventDays.has(d) ? '' : ' off'}`,
      onclick: () => { S.anchor = d; setView('day'); },
      title: eventDays.has(d) ? ev.name : t('calendar.notEventDay'),
    },
    h('div', { class: 'wd' }, fmtDay(d, { weekday: 'short' })),
    h('div', { class: 'dn' }, String(parseDay(d).getUTCDate())),
    eventDays.has(d) ? h('div', { class: 'ev-tag' }, '●') : null))));

  const gutter = h('div', { class: 'tg-gutter' });
  for (let hr = 1; hr < 24; hr++) gutter.append(h('span', { style: `top:${hr * HOUR}px` }, hhmm(hr * 60)));

  const cols = h('div', { class: 'tg-cols', style: `--n:${days.length}` });
  for (const d of days) {
    const isEventDay = eventDays.has(d);
    const col = h('div', { class: `col ${isEventDay ? 'event-day' : 'not-event'}`, 'data-day': d });
    if (isEventDay) {
      col.append(h('div', { class: 'off', style: `top:0;height:${dayStartMin / 60 * HOUR}px`, title: t('calendar.outsideHours') }),
        h('div', { class: 'off', style: `top:${dayEndMin / 60 * HOUR}px;bottom:0` }));
    }
    layout(items.filter(it => it.day === d)).forEach(it => col.append(eventEl(it)));
    if (d === today.day) col.append(h('div', { class: 'now-line', style: `top:${today.minutes / 60 * HOUR}px` }));
    col.addEventListener('pointerdown', e => startCreateDrag(e, col, d));
    cols.append(col);
  }

  const scroll = h('div', { class: 'tg-scroll' }, h('div', { class: 'tg-body' }, gutter, cols));
  viewEl.append(h('div', { class: 'tg' }, head, scroll));
  const focusMin = days.includes(today.day) ? Math.max(today.minutes - 120, 0) : dayStartMin - 60;
  scroll.scrollTop = Math.max(0, focusMin / 60 * HOUR);
}

function eventEl(it) {
  const height = Math.max(18, (it.end - it.start) / 60 * HOUR - 2);
  const cls = ['ev', `k-${it.kind}`, it.status ? `st-${it.status}` : '', it.done ? 'done' : '', height < 34 ? 'short' : '', it.clash ? 'clash' : ''].join(' ');
  const el = h('div', {
    class: cls, tabindex: '0', role: 'button',
    style: `top:${it.start / 60 * HOUR}px;height:${height}px;inset-inline-start:calc(${(it.col / it.cols) * 100}% + 1px);width:calc(${100 / it.cols}% - 4px)`,
    'aria-label': `${it.clash ? `${t('conflict.marker')}: ` : ''}${it.title}, ${hhmm(it.start)}–${hhmm(it.end)}`,
    title: it.clash ? t('conflict.marker') : null,
  },
  h('b', {}, it.clash ? clashIcon(11) : null, it.title),
  h('span', {}, `${hhmm(it.start)} – ${hhmm(it.end)}${it.sub ? ` · ${it.sub}` : ''}`));
  el.addEventListener('pointerdown', e => startEventPointer(e, it, el));
  el.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openDetails(it, el.getBoundingClientRect()); } });
  return el;
}

function clashIcon(size) {
  const el = icon('warn', size);
  el.classList.add('clash-ic');
  return el;
}

function renderMonth(from) {
  const today = eventNow(tz).day;
  const month = S.anchor.slice(0, 7);
  const items = buildItems();
  const head = h('div', { class: 'mg-head' });
  for (let i = 0; i < 7; i++) head.append(h('span', {}, fmtDay(addDays(from, i), { weekday: 'short' })));
  const body = h('div', { class: 'mg-body' });
  for (let i = 0; i < 42; i++) {
    const d = addDays(from, i);
    const dayItems = items.filter(it => it.day === d).sort((a, b) => a.start - b.start);
    const cell = h('div', { class: `mc${d.slice(0, 7) !== month ? ' out' : ''}${d === today ? ' today' : ''}${eventDays.has(d) ? ' event' : ''}`,
      onclick: e => { if (!e.target.closest('.chipev')) { S.anchor = d; setView('day'); } } },
    h('div', { class: 'num' }, String(parseDay(d).getUTCDate())));
    dayItems.slice(0, 3).forEach(it => {
      const chip = h('div', { class: `chipev k-${it.kind}${it.kind === 'confirmed' ? ' solid' : ''}`, tabindex: '0', role: 'button',
        onclick: e => openDetails(it, e.currentTarget.getBoundingClientRect()) }, it.clash ? clashIcon(11) : h('i'), `${hhmm(it.start)} ${it.title}`);
      cell.append(chip);
    });
    if (dayItems.length > 3) cell.append(h('div', { class: 'more-link' }, t('calendar.more', { n: dayItems.length - 3 })));
    body.append(cell);
  }
  return h('div', { class: 'mg' }, head, body);
}

function renderSchedule(from, to) {
  const today = eventNow(tz).day;
  const items = buildItems().filter(it => it.day >= from && it.day <= to).sort((a, b) => (a.day < b.day ? -1 : a.day > b.day ? 1 : a.start - b.start));
  const box = h('div', { class: 'sched' });
  if (!items.length) { box.append(h('p', { class: 'empty' }, t('calendar.empty'))); return box; }
  let lastDay = null;
  for (const it of items) {
    const first = it.day !== lastDay;
    lastDay = it.day;
    box.append(h('div', { class: `srow${first ? ' newday' : ''}`, tabindex: '0', role: 'button', onclick: e => openDetails(it, e.currentTarget.getBoundingClientRect()) },
      first ? h('div', { class: `d${it.day === today ? ' today' : ''}` }, h('span', { class: 'n' }, String(parseDay(it.day).getUTCDate())),
        h('small', {}, fmtDay(it.day, { month: 'short', weekday: 'short' }))) : h('div'),
      h('div', { class: 'tm' }, h('i', { style: `background:${SWATCH[it.kind]}` }), `${hhmm(it.start)} – ${hhmm(it.end)}`),
      h('div', { class: 'ti' }, h('b', { style: it.kind === 'closed' ? 'text-decoration:line-through;color:var(--muted)' : '' }, it.clash ? clashIcon(13) : null, it.title),
        h('span', {}, [it.meeting ? meetingTitle(it.meeting) : null, it.sub].filter(Boolean).join(' · ')))));
  }
  return box;
}

// ---------------------------------------------------------------- popovers
let popEl = null;
let selBoxEl = null;
function closePopover() {
  popEl?.remove(); popEl = null;
  selBoxEl?.remove(); selBoxEl = null;
}
document.addEventListener('pointerdown', e => {
  if (popEl && !popEl.contains(e.target) && !e.target.closest('.overlay')) closePopover();
}, true);
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && popEl && !document.querySelector('.overlay')) { closePopover(); return; }
  if (e.target.closest('input, textarea, select') || e.ctrlKey || e.metaKey || e.altKey || document.querySelector('.overlay')) return;
  const map = { d: 'day', w: 'week', m: 'month', a: 'schedule' };
  if (map[e.key]) setView(map[e.key]);
  else if (e.key === 't') go(eventNow(tz).day);
  else if (e.key === 'j' || e.key === 'n') step(1);
  else if (e.key === 'k' || e.key === 'p') step(-1);
  else if (e.key === 'c') document.getElementById('create').click();
});

function place(pop, rect) {
  document.body.append(pop);
  const pw = pop.offsetWidth, ph = pop.offsetHeight, vw = innerWidth, vh = innerHeight;
  const after = rect.right + 10, before = rect.left - pw - 10;
  let left = rtl ? (before >= 12 ? before : after) : (after + pw <= vw - 12 ? after : before);
  if (left < 12 || left + pw > vw - 12) left = Math.max(12, (vw - pw) / 2);
  const wanted = Math.max(12, rect.top - 20);
  const clampTop = () => {
    const height = pop.offsetHeight;
    pop.style.top = `${Math.max(12, Math.min(wanted, innerHeight - height - 12))}px`;
  };
  pop.style.left = `${left}px`;
  clampTop();
  // keep the popover on screen when its content grows (suggestions, availability check)
  new ResizeObserver(clampTop).observe(pop);
  popEl = pop;
}

function line(iconName, ...content) { return h('div', { class: 'pop-line' }, icon(iconName, 18), h('div', { style: 'min-width:0' }, ...content)); }

function openDetails(it, rect) {
  closePopover();
  const pop = h('div', { class: 'pop', role: 'dialog', 'aria-label': it.title });
  const tools = h('div', { class: 'pop-tools' });
  const body = h('div', { class: 'pop-body' });
  pop.append(tools, body);
  const closeBtn = h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': t('common.close'), onclick: closePopover }, icon('x', 18));

  if (it.type === 'meeting' || it.type === 'proposal') {
    const m = it.meeting;
    const after = () => { closePopover(); refresh(); };
    tools.append(
      h('button', { type: 'button', class: 'btn btn-ghost btn-sm btn-icon', onclick: () => download('GetMeetingIcs', { id: m.id }), title: t('meeting.ics'), 'aria-label': t('meeting.ics') }, icon('download', 17)),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('meeting.brief'), 'aria-label': t('meeting.brief'), onclick: () => openBrief(m.counterpart.id, { title: t('meeting.brief') }) }, icon('linkedin', 17)),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('meeting.history'), 'aria-label': t('meeting.history'), onclick: () => { closePopover(); openMeetingDialog(m.id, refresh); } }, icon('more', 17)),
      closeBtn);
    body.append(...[
      h('div', { class: 'pop-title' }, h('span', { class: 'sw', style: `background:${SWATCH[it.kind] || SWATCH.confirmed}` }),
        h('div', {}, h('h3', {}, meetingTitle(m)), h('div', { class: 'muted small' }, t('meeting.youAndThem', { name: m.counterpart.fullName })))),
      line('clock', `${fmtLongDay(m.date)} · ${m.start} – ${m.end}`),
      m.conflicts?.length ? line('warn', conflictList(m.conflicts)) : null,
      line('check', h('div', { class: 'row wrap' }, statusEl(m.status),
        m.awaitingMe ? h('span', { class: 'small' }, t('meeting.awaitingYou')) : null,
        m.awaitingThem ? h('span', { class: 'small muted' }, t('meeting.awaitingThem', { name: m.counterpart.fullName })) : null)),
      m.proposal ? line('calendar', h('div', { class: 'alert info small' },
        m.proposal.byMe ? t('meeting.proposalByMe', { day: fmtDay(m.proposal.date), start: m.proposal.start })
          : t('meeting.proposalBy', { name: m.proposal.byName, day: fmtDay(m.proposal.date), start: m.proposal.start }))) : null,
      line(m.locationType === 'ONLINE' ? 'video' : m.locationType === 'TABLE' ? 'table' : 'pin', m.locationText || t('meeting.locationLater')),
      line('users', personEl(m.counterpart, personSub(m.counterpart), 'sm')),
      m.message ? line('mail', h('span', { class: 'small' }, m.message)) : null,
      m.cancelReason ? line('info', h('span', { class: 'small muted' }, t('meeting.reasonLabel', { reason: m.cancelReason }))) : null,
    ].filter(Boolean));
    const acts = meetingActions(m, after, { compact: true });
    if (acts.length) body.append(h('div', { class: 'pop-actions' }, acts));
  } else if (it.type === 'block') {
    tools.append(
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
        try { await api('DeleteBlock', { id: it.block.id }); toast(t('calendar.blockDeleted')); closePopover(); refresh(); } catch (err) { showError(err); }
      } }, icon('trash', 17)), closeBtn);
    const open = it.kind === 'open';
    body.append(
      h('div', { class: 'pop-title' }, h('span', { class: 'sw', style: `background:${SWATCH[it.kind]}` }), h('h3', {}, it.title)),
      line('clock', `${fmtLongDay(it.day)} · ${hhmm(it.start)} – ${hhmm(it.end)}`),
      line(open ? 'users' : 'ban', open ? t('calendar.openToMeetText') : t('calendar.blocked')));
  } else {
    tools.append(closeBtn);
    body.append(h('div', { class: 'pop-title' }, h('span', { class: 'sw', style: `background:${SWATCH.google}` }), h('h3', {}, it.title)),
      line('clock', `${fmtLongDay(it.day)} · ${hhmm(it.start)} – ${hhmm(it.end)}`));
  }
  place(pop, rect);
}

// ---------------------------------------------------------------- create (click / drag on empty grid)
function startCreateDrag(e, col, day) {
  if (e.button !== 0 || e.target.closest('.ev')) return;
  if (!eventDays.has(day)) { toast(t('calendar.notEventDay')); return; }
  e.preventDefault();
  closePopover();
  const rect = col.getBoundingClientRect();
  const minuteAt = y => ((y - rect.top) / HOUR) * 60;
  const anchorMin = Math.min(Math.floor(minuteAt(e.clientY) / SNAP) * SNAP, 24 * 60 - SNAP);
  let start = anchorMin;
  let end = Math.min(anchorMin + 30, 24 * 60);
  let moved = false;
  const box = h('div', { class: 'sel-box' });
  const paint = () => { box.style.top = `${start / 60 * HOUR}px`; box.style.height = `${Math.max(16, (end - start) / 60 * HOUR - 2)}px`; box.textContent = `${hhmm(start)} – ${hhmm(end)}`; };
  paint();
  col.append(box);
  selBoxEl = box;
  col.setPointerCapture(e.pointerId);
  const onMove = mv => {
    if (!moved && Math.abs(mv.clientY - e.clientY) < 6) return;
    moved = true;
    const m = minuteAt(mv.clientY);
    if (m >= anchorMin) { start = anchorMin; end = Math.min(24 * 60, Math.max(anchorMin + SNAP, Math.ceil(m / SNAP) * SNAP)); }
    else { start = Math.max(0, Math.floor(m / SNAP) * SNAP); end = anchorMin + SNAP; }
    paint();
  };
  const onUp = () => {
    col.removeEventListener('pointermove', onMove);
    col.removeEventListener('pointerup', onUp);
    col.removeEventListener('pointercancel', onUp);
    openCreate({ day, start, end, anchorRect: box.getBoundingClientRect(), keepBox: box });
  };
  col.addEventListener('pointermove', onMove);
  col.addEventListener('pointerup', onUp);
  col.addEventListener('pointercancel', onUp);
}

let participantsCache = null;
async function participants() {
  if (!participantsCache) participantsCache = await api('GetParticipants', { eventId: ev.id });
  return participantsCache;
}

function nearestDuration(minutes) {
  return ev.durations.reduce((best, d) => (Math.abs(d - minutes) < Math.abs(best - minutes) ? d : best), ev.durations[0]);
}

function openCreate({ day, start, end, anchorRect, keepBox, preselect = null }) {
  const box = keepBox;
  closePopover();
  if (box) { document.querySelector(`.col[data-day="${day}"]`)?.append(box); selBoxEl = box; }
  const pop = h('div', { class: 'pop', role: 'dialog', 'aria-label': t('calendar.create') });
  const body = h('div', { class: 'pop-body' });
  let mode = 'meeting';
  let person = null;
  let location = 'TABLE';
  const meetingDur = nearestDuration(end - start);
  const timeLabel = h('span');
  const setTimeLabel = () => {
    const e = mode === 'meeting' ? start + meetingDur : end;
    timeLabel.textContent = `${fmtLongDay(day)} · ${hhmm(start)} – ${hhmm(e)}`;
    if (box) { box.style.height = `${Math.max(16, (e - start) / 60 * HOUR - 2)}px`; box.textContent = `${hhmm(start)} – ${hhmm(e)}`; }
  };

  const tabs = h('div', { class: 'tabs', role: 'tablist' });
  const meetingPane = h('div', { class: 'stack' });
  const blockPane = h('div', { class: 'stack', hidden: true });
  const reason = h('input', { class: 'input', placeholder: t('calendar.reasonPh'), maxlength: 120, 'aria-label': t('calendar.reason') });
  const openHint = h('p', { class: 'small muted', hidden: true }, t('calendar.openHint'));
  const saveBlockBtn = h('button', { class: 'btn btn-primary btn-sm', onclick: async () => {
    try {
      await api('AddBlock', {}, { date: day, start: hhmm(start), end: hhmm(end), reason: reason.value, kind: mode === 'open' ? 'OPEN' : 'BUSY' });
      toast(t(mode === 'open' ? 'calendar.openSaved' : 'calendar.blockSaved'), 'ok');
      closePopover();
      refresh();
    } catch (err) { showError(err); }
  } }, t('calendar.saveBlock'));
  const switchMode = m => {
    mode = m;
    tabs.querySelectorAll('button').forEach(b => b.classList.toggle('active', b.dataset.mode === m));
    meetingPane.hidden = m !== 'meeting';
    blockPane.hidden = m === 'meeting';
    openHint.hidden = m !== 'open';
    saveBlockBtn.textContent = t(m === 'open' ? 'calendar.saveOpen' : 'calendar.saveBlock');
    reason.placeholder = t(m === 'open' ? 'calendar.openReasonPh' : 'calendar.reasonPh');
    setTimeLabel();
  };
  tabs.append(
    h('button', { class: 'active', 'data-mode': 'meeting', onclick: () => switchMode('meeting') }, t('calendar.newMeeting')),
    h('button', { 'data-mode': 'block', onclick: () => switchMode('block') }, t('calendar.blockTime')),
    h('button', { 'data-mode': 'open', onclick: () => switchMode('open') }, t('calendar.openToMeet')));

  // meeting pane
  const search = h('input', { class: 'input', placeholder: t('calendar.searchPerson'), autocomplete: 'off', 'aria-label': t('calendar.with') });
  const suggest = h('div', { class: 'suggest', hidden: true });
  const chosen = h('div', { hidden: true });
  const check = h('div', { class: 'check-line', hidden: true });
  const subject = h('input', { class: 'input', placeholder: t('request.subjectPh'), maxlength: 120, 'aria-label': t('request.subject') });
  const locSeg = h('div', { class: 'seg' }, ['TABLE', 'BOOTH', 'ONLINE'].map(l => h('button', {
    type: 'button', class: l === location ? 'active' : '',
    onclick: e => { location = l; locSeg.querySelectorAll('button').forEach(b => b.classList.toggle('active', b === e.currentTarget)); },
  }, t(`location.${l}`))));
  const sendBtn = h('button', { class: 'btn btn-primary btn-sm', disabled: true, onclick: send }, t('request.send'));
  const moreBtn = h('button', { class: 'btn btn-ghost btn-sm', disabled: true, onclick: () => {
    closePopover();
    openRequestDialog({ person, date: day, time: hhmm(start), duration: meetingDur, onDone: refresh });
  } }, t('calendar.continue'));

  // who is busy at this exact time (asked once per popover, for the people shown)
  const busyAt = new Map();
  async function markBusy(ids) {
    const missing = ids.filter(id => !busyAt.has(id));
    if (!missing.length) return;
    try {
      const r = await api('GetAvailabilityAt', { date: day, time: hhmm(start), duration: meetingDur, ids: missing.join(',') });
      r.forEach(x => busyAt.set(x.id, !x.free));
    } catch { /* the check after choosing still runs */ }
  }

  async function showSuggestions() {
    const term = search.value.trim().toLowerCase();
    const all = await participants();
    const hits = all.filter(r => !term || `${r.participant.fullName} ${r.participant.organization.name}`.toLowerCase().includes(term)).slice(0, 6);
    await markBusy(hits.map(r => r.participant.id));
    clear(suggest).hidden = !hits.length;
    hits.forEach(r => suggest.append(h('button', { type: 'button', class: busyAt.get(r.participant.id) ? 'busy' : '', onclick: () => choose(r.participant) },
      avatarEl(r.participant, 'sm'),
      h('span', { class: 'ellipsis' }, h('b', {}, r.participant.fullName), h('span', { class: 'muted small' }, ` · ${r.participant.organization.name}`)),
      busyAt.get(r.participant.id) ? h('span', { class: 'busy-tag', title: t('calendar.busyAtTime', { time: hhmm(start) }) }, icon('clock', 11), t('calendar.busy'))
        : h('span', { class: 'sc' }, `${r.score}%`))));
  }

  /** "They're busy" note with the nearest times you're both free that day; a click moves the new meeting there. */
  function busyNote(p, slots) {
    const here = start;
    const free = slots.filter(s => s.free).map(s => ({ ...s, m: toMinutes(s.time) }))
      .sort((x, y) => Math.abs(x.m - here) - Math.abs(y.m - here)).slice(0, 4).sort((x, y) => x.m - y.m);
    return h('div', { class: 'busy-note' },
      h('div', { class: 'row', style: 'gap:6px;align-items:flex-start' }, icon('warn', 15),
        h('span', {}, h('b', {}, t('calendar.inviteeBusy', { name: p.fullName, time: hhmm(start) })), ' ', t('calendar.inviteeBusyHint'))),
      free.length ? h('div', { class: 'row wrap', style: 'gap:6px' }, h('span', { class: 'small muted' }, t('calendar.bothFree')),
        free.map(s => h('button', { type: 'button', class: 'chip time-chip', onclick: () => {
          if (box) box.style.top = `${s.m / 60 * HOUR}px`;
          openCreate({ day, start: s.m, end: s.m + meetingDur, anchorRect, keepBox: box, preselect: p });
        } }, s.time))) : h('span', { class: 'small muted' }, t('calendar.noCommonTime')));
  }
  async function choose(p) {
    person = p;
    search.hidden = true;
    suggest.hidden = true;
    clear(chosen).hidden = false;
    chosen.append(h('div', { class: 'row' }, personEl(p, `${p.title} · ${p.organization.name}`, 'sm'), h('span', { class: 'spacer' }),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': t('common.edit'), onclick: () => {
        person = null; chosen.hidden = true; check.hidden = true; search.hidden = false; search.value = ''; sendBtn.disabled = moreBtn.disabled = true; search.focus();
      } }, icon('x', 14))));
    sendBtn.disabled = moreBtn.disabled = false;
    check.hidden = false;
    check.className = 'check-line';
    check.textContent = t('common.loading');
    try {
      const res = await api('GetAvailability', { with: p.id, date: day, duration: meetingDur });
      const slots = res.days[0]?.slots || [];
      const slot = slots.find(s => s.time === hhmm(start));
      if (!slot) { check.hidden = true; return; }
      if (!slot.free && slot.reason.startsWith('them:')) {
        // the invitee is busy: say so, offer the nearest common free times, and don't let a doomed request go out
        check.className = 'check-line warn';
        clear(check).append(busyNote(p, slots));
        sendBtn.disabled = true;
        return;
      }
      check.className = `check-line ${slot.free ? 'ok' : 'bad'}`;
      clear(check).append(icon(slot.free ? 'check' : 'ban', 14),
        slot.free ? t('request.legendFree') : (slot.reason === 'inPast' ? t('request.slot.inPast') : t('request.slot.me')));
      sendBtn.disabled = !slot.free;
    } catch { check.hidden = true; }
  }
  async function send() {
    if (!person) return;
    sendBtn.disabled = true;
    try {
      await api('RequestMeeting', { idempotencyKey: crypto.randomUUID ? crypto.randomUUID() : String(Math.random()) },
        { recipientId: person.id, date: day, time: hhmm(start), durationMinutes: meetingDur, subject: subject.value, locationPreference: location });
      toast(t('request.sent', { name: person.fullName }), 'ok');
      closePopover();
      refresh();
    } catch (err) {
      sendBtn.disabled = false;
      showError(err);
      if (err.body?.alternatives?.length) {
        check.hidden = false;
        check.className = 'check-line bad';
        clear(check).append(icon('ban', 14), err.message);
      }
    }
  }
  search.addEventListener('input', showSuggestions);
  search.addEventListener('focus', showSuggestions);
  meetingPane.append(h('div', {}, search, suggest), chosen, check, subject, locSeg,
    h('div', { class: 'pop-actions', style: 'justify-content:flex-end' }, moreBtn, sendBtn));

  // block pane: blocked time, or "open to meet" (times you'd like meetings; others see them highlighted)
  blockPane.append(openHint, reason, h('div', { class: 'pop-actions', style: 'justify-content:flex-end' }, saveBlockBtn));

  body.append(tabs, h('div', { class: 'pop-line' }, icon('clock', 18), timeLabel), meetingPane, blockPane);
  pop.append(h('div', { class: 'pop-tools' }, h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': t('common.close'), onclick: closePopover }, icon('x', 18))), body);
  setTimeLabel();
  place(pop, anchorRect);
  selBoxEl = box || null;
  if (preselect) choose(preselect);
  else setTimeout(() => search.focus(), 0);
}

// ---------------------------------------------------------------- drag a meeting to move it
function startEventPointer(e, it, el) {
  if (e.button !== 0) return;
  e.stopPropagation();
  const movable = it.type === 'meeting' && it.movable && S.view !== 'month';
  const startX = e.clientX, startY = e.clientY;
  const grab = ((startY - el.getBoundingClientRect().top) / HOUR) * 60;
  const duration = it.end - it.start;
  let dragging = false, ghost = null, target = null;
  el.setPointerCapture(e.pointerId);

  const onMove = mv => {
    if (!movable) return;
    if (!dragging && Math.hypot(mv.clientX - startX, mv.clientY - startY) < 6) return;
    if (!dragging) {
      dragging = true;
      closePopover();
      el.classList.add('drag-src');
      ghost = el.cloneNode(true);
      ghost.classList.remove('drag-src');
      ghost.classList.add('dragging');
    }
    const col = document.elementsFromPoint(mv.clientX, mv.clientY).find(x => x.classList?.contains('col'));
    if (!col) return;
    const rect = col.getBoundingClientRect();
    let s = Math.round((((mv.clientY - rect.top) / HOUR) * 60 - grab) / SNAP) * SNAP;
    s = Math.max(0, Math.min(24 * 60 - duration, s));
    target = { day: col.dataset.day, start: s, end: s + duration };
    if (ghost.parentElement !== col) col.append(ghost);
    ghost.style.top = `${(s / 60) * HOUR}px`;
    ghost.style.insetInlineStart = '1px';
    ghost.style.width = 'calc(100% - 4px)';
    ghost.querySelector('span').textContent = `${hhmm(s)} – ${hhmm(s + duration)}`;
  };
  const onUp = async () => {
    el.removeEventListener('pointermove', onMove);
    el.removeEventListener('pointerup', onUp);
    el.removeEventListener('pointercancel', onUp);
    if (!dragging) { openDetails(it, el.getBoundingClientRect()); return; }
    ghost?.remove();
    el.classList.remove('drag-src');
    if (!target || (target.day === it.day && target.start === it.start)) return;
    await confirmMove(it.meeting, target);
  };
  el.addEventListener('pointermove', onMove);
  el.addEventListener('pointerup', onUp);
  el.addEventListener('pointercancel', onUp);
}

async function confirmMove(m, target) {
  if (!eventDays.has(target.day)) { toast(t('calendar.notEventDay'), 'error'); return; }
  const direct = m.status === 'PENDING' && m.role === 'REQUESTER';
  const c = await confirmDialog({
    title: t('calendar.moveTitle'),
    text: `${t('calendar.moveBody', { day: fmtLongDay(target.day), start: hhmm(target.start), end: hhmm(target.end) })} ${direct ? t('calendar.moveDirect') : t('calendar.moveProposal', { name: m.counterpart.fullName })}`,
    confirmLabel: direct ? t('common.save') : t('request.sendProposal'),
  });
  if (!c.ok) return;
  try {
    await api('RescheduleMeeting', { id: m.id }, { date: target.day, time: hhmm(target.start), durationMinutes: target.end - target.start });
    toast(direct ? t('request.moved') : t('request.proposed', { name: m.counterpart.fullName }), 'ok');
  } catch (err) {
    showError(err);
  }
  refresh();
}

// ---------------------------------------------------------------- live "now" line
setInterval(() => {
  const now = eventNow(tz);
  document.querySelectorAll('.now-line').forEach(l => { l.style.top = `${now.minutes / 60 * HOUR}px`; });
}, 60_000);

refresh();

})().catch(err => { console.error(err); showError(err); });
