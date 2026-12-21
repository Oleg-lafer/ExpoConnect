(async () => {
'use strict';


await init('home');
if (isStaff()) location.replace('admin.html');
if (new URLSearchParams(location.search).get('verified')) {
  toast(t('auth.verified'), 'ok');
  history.replaceState(null, '', 'home.html');
}

const firstName = state.me.fullName.split(' ')[0];
document.getElementById('greeting').textContent = t('home.greeting', { name: firstName });
document.getElementById('sub').textContent = t('home.sub', { event: state.event.name, dates: eventDatesLabel(state.event), venue: state.event.venue });

const statsEl = document.getElementById('stats');
const awaitingEl = document.getElementById('awaiting');
const nextEl = document.getElementById('next');
const matchesEl = document.getElementById('matches');

function meetingRow(m, withActions) {
  const actions = withActions ? meetingActions(m, refresh, { compact: true, only: ['accept', 'decline'] }) : [];
  return h('div', { class: 'mrow', onclick: e => { if (!e.target.closest('button,a')) openMeetingDialog(m.id, refresh); } },
    h('div', { class: 't' }, h('b', {}, m.start), h('span', {}, fmtDay(m.date))),
    h('div', { class: 'stack', style: 'gap:8px;min-width:0' },
      personEl(m.counterpart, personSub(m.counterpart)),
      h('div', { class: 'row wrap' }, statusEl(m.status),
        m.role === 'GUEST' ? h('span', { class: `chip ${m.awaitingMe ? 'chip-warn' : 'chip-ok'}` }, icon('userPlus', 13), t(m.awaitingMe ? 'guests.invitedYou' : 'guests.youJoin')) : null,
        m.viaCompany && m.role === 'RECIPIENT' ? h('span', { class: 'chip' }, icon('briefcase', 13), t('company.picked')) : null,
        guestsChip(m),
        m.subject ? h('span', { class: 'chip ellipsis', style: 'max-width:100%' }, meetingTitle(m)) : null, locationEl(m)),
      m.proposal ? h('div', { class: 'small', style: 'color:var(--purple)' }, m.proposal.byMe
        ? t('meeting.proposalByMe', { day: fmtDay(m.proposal.date), start: m.proposal.start })
        : t('meeting.proposalBy', { name: m.proposal.byName, day: fmtDay(m.proposal.date), start: m.proposal.start })) : null,
      conflictList(m.conflicts),
      actions.length ? h('div', { class: 'row wrap' }, actions) : null));
}

const activityEl = document.getElementById('activity');
let refreshId = 0;

function skeletonTiles(count, className) {
  return Array.from({ length: count }, () => h('div', { class: className, 'aria-hidden': 'true' },
    h('div', { class: 'skeleton-line' }), h('div', { class: 'skeleton-line' })));
}

function refresh() {
  const current = ++refreshId;
  if (current === 1) {
    statsEl.append(...skeletonTiles(4, 'card stat skeleton-stat'));
    awaitingEl.append(...skeletonTiles(1, 'skeleton-row'));
    nextEl.append(...skeletonTiles(2, 'skeleton-row'));
    matchesEl.append(...skeletonTiles(2, 'skeleton-row'));
    activityEl.append(h('div', { class: 'act' }, skeletonTiles(3, 'skeleton-stat')));
  }
  for (const section of [statsEl, awaitingEl, nextEl, matchesEl, activityEl]) section.setAttribute('aria-busy', 'true');
  const render = (request, update, ...sections) => request.then(result => {
    if (current === refreshId) update(result);
  }).catch(error => {
    if (current === refreshId) {
      for (const section of sections) clear(section).append(h('p', { class: 'alert error', role: 'alert' }, error.message));
    }
  }).finally(() => {
    if (current === refreshId) {
      for (const section of sections) section.removeAttribute('aria-busy');
    }
  });
  return Promise.all([
    render(api('GetDashboard'), renderDashboard, statsEl, awaitingEl, nextEl),
    render(api('GetMatches', { eventId: state.event.id, limit: 5 }), renderMatches, matchesEl),
    render(api('GetMyStats'), renderActivity, activityEl),
  ]);
}

function renderActivity(mine) {
  const link = (href, value, label, cls = '') => h('a', { href, class: cls }, h('b', {}, value), h('span', {}, label));
  clear(activityEl).append(h('div', { class: 'act' },
    link('company.html#stats', mine.profileViews, t('stats.profileViews')),
    link('leads.html', mine.leads, t('stats.leads')),
    link('leads.html?due=1', mine.followUpsDue, t('stats.followUpsDue'), mine.followUpsDue ? 'warn' : '')));
  if (mine.uniqueViewers) activityEl.append(h('p', { class: 'small muted', style: 'margin-top:8px' }, t('home.viewedBy', { n: mine.uniqueViewers, d: mine.viewsLast24h })));
}

function renderDashboard(dash) {
  const s = dash.stats;
  clear(statsEl).append(
    h('div', { class: 'card stat hl' }, h('b', {}, s.upcoming), h('span', {}, t('stats.upcoming'))),
    h('div', { class: 'card stat' }, h('b', {}, s.today), h('span', {}, t('stats.today'))),
    h('div', { class: 'card stat' }, h('b', {}, s.awaitingMe), h('span', {}, t('stats.awaitingMe'))),
    h('div', { class: 'card stat' }, h('b', {}, s.sentPending), h('span', {}, t('stats.sentPending'))));

  clear(awaitingEl);
  if (!dash.awaitingMe.length) awaitingEl.append(h('p', { class: 'empty' }, t('home.noRequests')));
  dash.awaitingMe.forEach(m => awaitingEl.append(meetingRow(m, true)));

  clear(nextEl);
  if (!dash.next.length) nextEl.append(h('p', { class: 'empty' }, t('home.noMeetings')));
  dash.next.forEach(m => nextEl.append(meetingRow(m, false)));
  markExpo('home-ready');
}

function renderMatches(matches) {
  clear(matchesEl);
  for (const r of matches) {
    const p = r.participant;
    matchesEl.append(h('div', { class: 'match' },
      ring(r.score),
      h('div', { style: 'min-width:0' },
        personEl(p, `${p.title} · ${p.organization.name}`, 'sm'),
        h('div', { class: 'reason' }, icon('spark', 13), r.reason),
        h('div', { class: 'row wrap' },
          h('button', { class: 'btn btn-primary btn-sm', onclick: () => openRequestDialog({ person: p, onDone: refresh, companyMembers: r.companyMembers }) }, t('discover.request')),
          h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openBrief(p.id) }, icon('linkedin', 14), t('discover.brief'))))));
  }
}

refresh().catch(showError);

})().catch(err => { console.error(err); showError(err); });
