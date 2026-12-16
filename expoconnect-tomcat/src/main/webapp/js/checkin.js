// Scanning the QR code on a meeting table opens this page (spec 11.1): it checks you in to your meeting at
// that table. Not signed in → sign in first and come back here.
(async () => {
'use strict';


await init('checkin');
const box = document.getElementById('box');
const code = new URLSearchParams(location.search).get('t') || '';

function meetingBox(m) {
  return h('div', { class: 'mbox' },
    h('div', { class: 'row', style: 'justify-content:space-between' }, h('b', {}, `${m.start}–${m.end}`), h('span', { class: 'small muted' }, fmtDay(m.date))),
    personEl(m.counterpart, personSub(m.counterpart)),
    h('div', { class: 'small' }, meetingTitle(m)),
    h('div', { class: 'row wrap' }, locationEl(m)));
}

async function run() {
  clear(box).append(loadingEl(t('checkin.checking')));
  try {
    const r = await api('CheckInAtTable', { code });
    const table = `${t('checkin.table', { code: r.table.code })} · ${r.table.zone}`;
    const head = (cls, ic, title, text) => [h('span', { class: `big ${cls}` }, icon(ic, 40)), h('h1', {}, title), h('div', { class: 'table-code' }, table),
      text ? h('p', { class: 'muted' }, text) : null];
    clear(box);
    let parts;
    if (r.result === 'CHECKED_IN' || r.result === 'ALREADY') {
      parts = [...head('ok', 'check', t(r.result === 'ALREADY' ? 'checkin.already' : 'checkin.done'), t('checkin.doneText', { name: r.meeting.counterpart.fullName })),
        meetingBox(r.meeting)];
    } else if (r.result === 'WRONG_TABLE') {
      parts = [...head('warn', 'warn', t('checkin.wrongTable'), t('checkin.wrongTableText')), meetingBox(r.meeting),
        r.meeting.pin ? h('button', { class: 'btn btn-primary', onclick: () => mapDialog(r.meeting.pin, r.meeting.locationText) }, icon('map', 16), t('map.show')) : null];
    } else {
      parts = [...head('info', 'info', t('checkin.noMeeting'), r.next ? t('checkin.nextIs') : t('checkin.noNext')),
        r.next ? meetingBox(r.next) : null,
        r.next?.pin ? h('button', { class: 'btn btn-outline', onclick: () => mapDialog(r.next.pin, r.next.locationText) }, icon('map', 16), t('map.show')) : null];
    }
    box.append(...parts.filter(Boolean), h('a', { class: 'btn btn-ghost', href: 'meetings.html' }, t('checkin.myMeetings')));
  } catch (err) {
    clear(box).append(h('span', { class: 'big warn' }, icon('warn', 40)), h('h1', {}, t('checkin.failed')), h('p', { class: 'muted' }, err.message),
      h('a', { class: 'btn btn-primary', href: 'meetings.html' }, t('checkin.myMeetings')));
  }
}

run();

})().catch(err => { console.error(err); showError(err); });
