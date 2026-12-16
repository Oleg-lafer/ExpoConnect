(async () => {
'use strict';


await init('meetings');

const TABS = ['upcoming', 'pending', 'cancelled', 'past'];
const params = new URLSearchParams(location.search);
let tab = TABS.includes(params.get('tab')) ? params.get('tab') : 'upcoming';
const tabsEl = document.getElementById('tabs');
const listEl = document.getElementById('list');

function selectTab(key) {
  tab = key;
  history.replaceState(null, '', `?tab=${key}`);
  load();
}

document.getElementById('book-meeting').addEventListener('click', () =>
  openRequestDialog({ onDone: () => selectTab('pending') }));

function card(m) {
  const me = state.me;
  const chips = [locationEl(m), statusEl(m.status), guestsChip(m)];
  if (m.role === 'GUEST') chips.push(h('span', { class: `chip ${m.awaitingMe ? 'chip-warn' : 'chip-ok'}` }, icon('userPlus', 13), t(m.awaitingMe ? 'guests.invitedYou' : 'guests.youJoin')));
  if (m.viaCompany) chips.push(h('span', { class: 'chip', title: t('company.viaHelp') }, icon('briefcase', 13), t(m.role === 'RECIPIENT' ? 'company.picked' : 'company.via')));
  if (m.myRating) chips.push(starsEl(m.myRating));
  if ((m.status === 'PENDING' || m.status === 'RESCHEDULE_PROPOSED') && m.role !== 'GUEST') {
    chips.push(h('span', { class: 'chip' }, icon(m.role === 'RECIPIENT' ? 'download' : 'arrow', 13), t(m.role === 'RECIPIENT' ? 'meeting.received' : 'meeting.sent')));
    if (m.expiresAtLocal) chips.push(h('span', { class: 'chip' }, icon('info', 13), t('meeting.validUntil', { time: `${fmtDay(m.expiresAtLocal.slice(0, 10))} ${m.expiresAtLocal.slice(11)}` })));
    chips.push(h('span', { class: 'chip' }, icon('users', 13), m.awaitingMe ? t('meeting.awaitingYou') : t('meeting.awaitingThem', { name: m.counterpart.fullName })));
  }
  if (m.checkedInMe) chips.push(h('span', { class: 'chip' }, icon('check', 13), t('meeting.checkedIn', { time: m.checkedInMe.slice(11) })));
  if (m.checkedInThem) chips.push(h('span', { class: 'chip' }, icon('check', 13), t('meeting.theyCheckedIn', { name: m.counterpart.fullName.split(' ')[0] })));

  const proposal = m.proposal ? h('div', { class: 'row wrap small' },
    h('span', { class: 'chip', style: 'background:var(--purple-50);color:var(--purple);border-color:transparent' }, icon('clock', 13), t('meetings.rescheduled')),
    h('span', { class: 'muted', style: 'text-decoration:line-through' }, `${fmtDay(m.date)} ${m.start}`),
    icon(state.lang === 'he' ? 'left' : 'right', 13),
    h('b', {}, `${fmtDay(m.proposal.date)} ${m.proposal.start}`),
    h('span', { class: 'muted' }, m.proposal.byMe ? '' : `· ${m.proposal.byName}`)) : null;

  const started = new Date(m.startAt) <= new Date();
  const notesBtn = m.actions?.notes ? h('button', { class: `btn ${started && !m.hasNotes ? 'btn-outline' : 'btn-ghost'} btn-sm`, onclick: () => noteDialog(m, load) },
    icon(m.hasNotes ? 'note' : 'star', 15), t(m.hasNotes ? 'notes.edit' : started ? 'notes.rate' : 'notes.prepare')) : null;
  const people = m.role === 'GUEST' ? [m.requester, m.recipient] : [m.counterpart, { ...me, orgName: me.organization.name }];
  return h('article', { class: 'card mcard' },
    h('div', { class: 'when' }, h('b', {}, `${m.start} – ${m.end}`), h('span', { class: 'small' }, t('common.minutes', { n: m.durationMinutes }))),
    h('div', { class: 'body' },
      h('div', { class: 'people' }, people.map(p => personEl(p, personSub(p)))),
      h('div', { class: 'row wrap' }, h('b', {}, meetingTitle(m))),
      h('div', { class: 'row wrap' }, chips),
      proposal,
      conflictList(m.conflicts),
      m.cancelReason ? h('p', { class: 'muted small' }, t('meeting.reasonLabel', { reason: m.cancelReason })) : null),
    h('div', { class: 'acts' },
      h('div', { class: 'row wrap', style: 'justify-content:flex-end' }, meetingActions(m, load, { compact: true, only: ['accept', 'decline', 'checkIn'] }), notesBtn,
        h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openBrief(m.counterpart.id, { title: t('meeting.brief') }), title: t('meeting.brief') }, icon('linkedin', 15)),
        h('button', { type: 'button', class: 'btn btn-ghost btn-sm btn-icon', onclick: () => download('GetMeetingIcs', { id: m.id }), title: t('meeting.ics'), 'aria-label': t('meeting.ics') }, icon('download', 15)),
        h('button', { class: 'btn btn-ghost btn-sm btn-icon', onclick: () => openMeetingDialog(m.id, load), title: t('common.more'), 'aria-label': t('common.more') }, icon('more', 15)))));
}

async function load() {
  clear(listEl).append(loadingEl());
  try {
    const data = await api('GetMeetings', { tab });
    clear(tabsEl);
    for (const key of TABS) {
      tabsEl.append(h('button', {
        role: 'tab', class: key === tab ? 'active' : '', 'aria-selected': key === tab ? 'true' : 'false',
        onclick: () => selectTab(key),
      }, t(`meetings.tab.${key}`), h('span', { class: 'count' }, data.counts[key] ?? 0)));
    }
    clear(listEl);
    if (!data.meetings.length) { listEl.append(h('p', { class: 'empty card card-pad' }, t('meetings.empty'))); return; }
    let currentDay = null;
    let group;
    for (const m of data.meetings) {
      if (m.date !== currentDay) {
        currentDay = m.date;
        group = h('section', { class: 'day-group stack' }, h('h3', {}, fmtLongDay(m.date)));
        listEl.append(group);
      }
      group.append(card(m));
    }
  } catch (err) {
    clear(listEl);
    showError(err);
  }
}

load();

})().catch(err => { console.error(err); showError(err); });
