// ------------------------------------------------------------------ meeting actions (shared)

function meetingTitle(m) {
  return m.subject || t('meeting.noSubject');
}

function locationEl(m) {
  if (!m.locationText) return h('span', { class: 'chip' }, icon('pin', 14), t('meeting.locationLater'));
  if (m.locationType === 'WAITLIST') return h('span', { class: 'chip chip-warn', title: t('waitlist.help') }, icon('clock', 14), m.locationText);
  const ic = m.locationType === 'ONLINE' ? 'video' : m.locationType === 'TABLE' ? 'table' : 'pin';
  if (m.pin) {
    return h('button', { type: 'button', class: 'chip chip-link', title: t('map.show'), onclick: e => { e.stopPropagation(); mapDialog(m.pin, m.locationText); } },
      icon(ic, 14), m.locationText, icon('map', 13));
  }
  return h('span', { class: 'chip' }, icon(ic, 14), m.locationText);
}

/** Small chip for a group meeting: "+2 people". */
function guestsChip(m) {
  const n = (m.guests || []).length;
  if (!n) return null;
  return h('span', { class: 'chip', title: m.guests.map(g => g.person.fullName).join(', ') }, icon('users', 13), t('guests.count', { n }));
}

// ------------------------------------------------------------------ scheduling conflicts

/** True when the meeting clashes with the viewer's schedule (not just a heads-up). */
function hasClash(m) { return (m.conflicts || []).some(c => c.level !== 'INFO'); }

/** List of clashes on a meeting: red = cannot accept, amber = needs confirmation, grey = heads-up. */
function conflictList(conflicts) {
  if (!conflicts?.length) return null;
  return h('ul', { class: 'conflicts', 'aria-label': t('conflict.marker') }, conflicts.map(c =>
    h('li', { class: `conflict cf-${c.level}` }, icon(c.level === 'INFO' ? 'info' : 'warn', 14), h('span', {}, c.text))));
}

/** Asks before accepting a meeting that clashes. Resolves 'accept', 'reschedule' or null. */
function conflictDialog(m, conflicts) {
  return new Promise(resolve => {
    let result = null;
    const slot = m.proposal ? `${fmtDay(m.proposal.date)} · ${m.proposal.start}–${m.proposal.end}` : `${fmtDay(m.date)} · ${m.start}–${m.end}`;
    const d = modal({ title: t('conflict.title'), subtitle: `${m.counterpart.fullName} · ${slot}`, onClose: () => resolve(result) });
    d.body.append(h('p', { class: 'muted', style: 'margin-bottom:10px' }, t('conflict.intro')), conflictList(conflicts),
      h('p', { style: 'margin-top:14px' }, t('conflict.question')));
    const pick = value => { result = value; d.close(); };
    d.setFooter([
      h('button', { class: 'btn btn-ghost', onclick: () => pick(null) }, t('common.cancel')),
      h('span', { class: 'spacer' }),
      m.actions?.reschedule ? h('button', { class: 'btn btn-outline', onclick: () => pick('reschedule') }, icon('clock', 16), t('conflict.propose')) : null,
      h('button', { class: 'btn btn-warn', onclick: () => pick('accept') }, icon('warn', 16), t('conflict.acceptAnyway')),
    ].filter(Boolean));
  });
}

/**
 * No table is free at that time. Choices: propose one of the times when a table is free (one click), meet at the
 * booth (if either company has one) or online instead, pick another time yourself, or accept now and wait for
 * the first table that frees up. Resolves to {time}, 'BOOTH', 'ONLINE', 'reschedule', 'waitlist' or null.
 */
function waitlistDialog(m, alternatives, booth) {
  return new Promise(resolve => {
    let result = null;
    const d = modal({ title: t('waitlist.title'), subtitle: `${m.counterpart.fullName} · ${fmtDay(m.proposal?.date || m.date)} ${m.proposal?.start || m.start}`, onClose: () => resolve(result) });
    const pick = v => { result = v; d.close(); };
    const canMove = !!m.actions?.reschedule;
    d.body.append(h('p', { class: 'muted', style: 'margin-bottom:14px' }, t('waitlist.intro')));
    if (canMove) {
      d.body.append(h('div', { class: 'stack', style: 'gap:6px;margin-bottom:14px' },
        h('b', { class: 'small' }, t(alternatives?.length ? 'waitlist.otherTimes' : 'waitlist.noOtherTimes')),
        alternatives?.length ? h('div', { class: 'row wrap' }, alternatives.map(a => h('button', {
          type: 'button', class: 'btn btn-outline btn-sm', title: t('waitlist.proposeTime', { name: m.counterpart.fullName }),
          onclick: () => pick({ time: a }),
        }, icon('clock', 14), `${fmtDay(a.date)} · ${a.time}`))) : null));
    }
    d.body.append(h('div', { class: 'stack', style: 'gap:6px' },
      h('b', { class: 'small' }, t('waitlist.elsewhere')),
      h('div', { class: 'row wrap' },
        booth ? h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => pick('BOOTH') }, icon('pin', 14), t('waitlist.atBooth', { booth })) : null,
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => pick('ONLINE') }, icon('video', 14), t('waitlist.online')))));
    d.setFooter([
      h('button', { class: 'btn btn-ghost', onclick: () => pick(null) }, t('common.cancel')),
      h('span', { class: 'spacer' }),
      canMove ? h('button', { class: 'btn btn-outline', onclick: () => pick('reschedule') }, icon('clock', 16), t('waitlist.otherTime')) : null,
      h('button', { class: 'btn btn-primary', onclick: () => pick('waitlist') }, icon('table', 16), t('waitlist.accept')),
    ].filter(Boolean));
  });
}

async function acceptMeeting(m, onDone, opts = {}) {
  const clashes = (m.conflicts || []).filter(c => c.level === 'CONFIRM');
  if (clashes.length && !opts.confirmed) {
    const choice = await conflictDialog(m, clashes);
    if (choice === 'reschedule') return runAction('reschedule', m, onDone);
    if (choice !== 'accept') return;
  }
  try {
    const r = await api('AcceptMeetingRequest', { id: m.id },
      { allowConflict: clashes.length > 0, allowWaitlist: !!opts.waitlist, locationPreference: opts.location || null });
    toast(m.role === 'GUEST' ? t('guests.joined') : opts.waitlist ? t('waitlist.accepted')
      : opts.location ? t('waitlist.acceptedElsewhere', { place: r.locationText || t(`location.${opts.location}`) })
      : t(clashes.length ? 'conflict.acceptedMsg' : 'meeting.accepted'), 'ok');
    onDone?.(r);
  } catch (err) {
    // the schedule changed after this page loaded: show the clash now and ask
    if (err.status === 409 && err.body?.error === 'conflictConfirm' && !clashes.length) {
      return acceptMeeting({ ...m, conflicts: err.body.conflicts || [] }, onDone, opts);
    }
    if (err.status === 409 && err.body?.error === 'noTable') {
      const choice = await waitlistDialog(m, err.body.alternatives, err.body.booth);
      if (choice === 'reschedule') return runAction('reschedule', m, onDone);
      if (choice === 'waitlist') return acceptMeeting(m, onDone, { ...opts, confirmed: true, waitlist: true });
      if (choice === 'BOOTH' || choice === 'ONLINE') return acceptMeeting(m, onDone, { ...opts, confirmed: true, location: choice });
      if (choice?.time) {
        // one click: propose that time (a table is free then); the other side answers it
        const r = await api('RescheduleMeeting', { id: m.id }, { date: choice.time.date, time: choice.time.time });
        toast(t('request.proposed', { name: m.counterpart.fullName }), 'ok');
        return onDone?.(r);
      }
      return;
    }
    throw err;
  }
}

/** Buttons for what the current user can do with this meeting. */
function meetingActions(m, onDone, { compact = false, only = null } = {}) {
  const all = m.actions || {};
  const a = only ? Object.fromEntries(Object.entries(all).filter(([k]) => only.includes(k))) : all;
  const btns = [];
  const sm = compact ? ' btn-sm' : '';
  const proposal = m.status === 'RESCHEDULE_PROPOSED';
  const guest = m.role === 'GUEST';
  const blocked = (m.conflicts || []).some(c => c.level === 'BLOCK');
  const clash = hasClash(m);
  if (a.accept) btns.push(h('button', {
    class: `btn btn-primary${sm}`, disabled: blocked, title: blocked ? t('conflict.cannotAccept') : clash ? t('conflict.marker') : null,
    onclick: () => runAction('accept', m, onDone),
  }, icon(clash ? 'warn' : 'check', 16), t(guest ? 'guests.join' : proposal ? 'meeting.acceptNewTime' : 'meeting.accept')));
  if (a.decline) btns.push(h('button', { class: `btn btn-outline${sm}`, onclick: () => runAction('decline', m, onDone) },
    t(guest ? 'guests.notThisTime' : proposal && m.previouslyConfirmed ? 'meeting.keepOriginal' : 'meeting.decline')));
  if (a.checkIn) btns.push(h('button', { class: `btn btn-cta${sm}`, onclick: () => runAction('checkIn', m, onDone) }, icon('check', 16), t('meeting.checkIn')));
  if (a.reschedule) btns.push(h('button', { class: `btn btn-ghost${sm}`, onclick: () => runAction('reschedule', m, onDone) }, icon('clock', 16), t('meeting.reschedule')));
  if (a.cancel && !(guest && a.decline)) {
    const withdraw = m.status === 'PENDING' && m.role === 'REQUESTER';
    btns.push(h('button', { class: `btn btn-danger${sm}`, onclick: () => runAction('cancel', m, onDone) },
      t(guest ? 'guests.leave' : withdraw ? 'meeting.withdraw' : 'meeting.cancel')));
  }
  return btns;
}

async function runAction(action, m, onDone) {
  try {
    if (action === 'accept') {
      await acceptMeeting(m, onDone);
    } else if (action === 'decline') {
      const guest = m.role === 'GUEST';
      const c = await confirmDialog({ title: t(guest ? 'guests.declineTitle' : 'meeting.declineTitle'), withReason: true,
        confirmLabel: t(guest ? 'guests.notThisTime' : 'meeting.decline'), danger: true });
      if (!c.ok) return;
      const r = await api('DeclineMeetingRequest', { id: m.id }, { reason: c.reason });
      toast(t(guest ? 'guests.declinedMsg' : 'meeting.declinedMsg'));
      onDone?.(r);
    } else if (action === 'cancel') {
      const guest = m.role === 'GUEST';
      const c = await confirmDialog({ title: t(guest ? 'guests.leaveTitle' : 'meeting.cancelTitle'), withReason: true,
        confirmLabel: t(guest ? 'guests.leave' : 'meeting.cancel'), danger: true });
      if (!c.ok) return;
      const r = await api('CancelMeeting', { id: m.id }, { reason: c.reason });
      toast(t(guest ? 'guests.leftMsg' : 'meeting.cancelledMsg'));
      onDone?.(r);
    } else if (action === 'checkIn') {
      const r = await api('CheckInMeeting', { id: m.id });
      toast(t('meeting.checkedInMsg'), 'ok');
      onDone?.(r);
    } else if (action === 'reschedule') {
      openRequestDialog({ person: m.counterpart, meeting: m, onDone });
    }
  } catch (err) {
    if (err.status === 409 && err.body?.alternatives?.length && action === 'accept') {
      toast(err.message, 'error');
    } else {
      showError(err);
    }
  }
}

// ------------------------------------------------------------------ request / reschedule dialog

/**
 * Book a meeting with {person} (or propose a new time for {meeting}).
 * Shows the free slots both people share, per event day.
 */
function meetingInviteePicker(onChange) {
  const input = h('input', { class: 'input', type: 'search', autocomplete: 'off',
    'aria-label': t('request.invitee'), placeholder: t('calendar.searchPerson') });
  const selected = h('div', { class: 'row wrap', hidden: true });
  const results = h('div', { class: 'row wrap', role: 'group', 'aria-label': t('request.invitee') });
  const status = h('div', { class: 'small muted', role: 'status' });
  const more = h('button', { type: 'button', class: 'btn btn-outline btn-sm', hidden: true,
    onclick: () => search(nextPage) }, t('common.more'));
  let request;
  let timer;
  let nextPage;

  function cancel() {
    clearTimeout(timer);
    request?.abort();
  }

  async function search(page) {
    cancel();
    const q = input.value.trim();
    if (!q) return;
    const current = request = new AbortController();
    more.hidden = true;
    status.textContent = t('common.loading');
    try {
      const result = await readApi('GetParticipants', { eventId: state.event.id, q, page, size: 12 }, current.signal);
      if (current.signal.aborted) return;
      for (const { participant } of result.items) {
        results.append(h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => choose(participant) },
          avatarEl(participant, 'sm'), h('span', {}, participant.fullName, ' · ', participant.organization.name)));
      }
      nextPage = page + 1;
      more.hidden = !result.hasMore;
      status.textContent = results.childElementCount || result.hasMore ? '' : t('discover.noResults');
    } catch (error) {
      if (current.signal.aborted) return;
      clear(status).append(error.message, ' ',
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => search(page) }, t('common.retry')));
    }
  }

  function choose(person) {
    cancel();
    clear(results);
    clear(status);
    more.hidden = true;
    input.hidden = true;
    clear(selected).hidden = false;
    selected.append(personEl(person, person.organization.name, 'sm'),
      h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: () => {
        selected.hidden = true;
        input.hidden = false;
        input.value = '';
        input.focus();
        onChange(null);
      } }, t('request.changeInvitee')));
    selected.querySelector('button').focus();
    onChange(person);
  }

  input.addEventListener('input', () => {
    cancel();
    clear(results);
    clear(status);
    more.hidden = true;
    if (input.value.trim()) timer = setTimeout(() => search(0), 200);
  });
  return { element: h('div', { class: 'field' }, h('span', {}, t('request.invitee')), input, selected, status, results, more), input, cancel };
}

function openRequestDialog({ person = null, meeting = null, date = null, time = null, duration = null, onDone, companyMembers = 1 }) {
  if (state.approval && state.approval !== 'APPROVED') {
    toast(t(state.approval === 'REJECTED' ? 'approval.rejectedTitle' : 'approval.cantBook'), 'error');
    return;
  }
  const ev = state.event;
  const reschedule = !!meeting;
  const chooseInvitee = !person;
  const company = person?.organization || (person?.orgId ? { id: person.orgId, name: person.orgName } : null);
  // "meet the company": anyone free from that company, picked by the system (spec 5.4)
  let toCompany = false;
  let name = person?.fullName;
  let availability;
  let picker;
  const m = modal({
    title: t(reschedule ? 'request.rescheduleTitle' : chooseInvitee ? 'request.book' : 'request.title'),
    subtitle: reschedule ? meetingTitle(meeting) : null,
    wide: true,
    onClose: () => { picker?.cancel(); availability?.abort(); },
  });
  const requestKeys = new Map();
  let selDay = date || (meeting ? meeting.date : null);
  let selTime = time;
  let dur = duration || (meeting ? meeting.durationMinutes : ev.defaultDurationMinutes);
  let days = [];
  let location = 'TABLE';
  let submitting = false;

  const errorBox = h('div', { hidden: true });
  const dayTabs = h('div', { class: 'day-tabs', role: 'tablist' });
  const slotsBox = h('div', { class: 'slots' });
  const durSel = h('select', { class: 'input', style: 'width:auto' },
    ev.durations.map(d => h('option', { value: d, selected: d === dur }, t('common.minutes', { n: d }))));
  durSel.addEventListener('change', () => { dur = Number(durSel.value); selTime = null; load(); });

  const subject = h('input', { class: 'input', placeholder: t('request.subjectPh'), maxlength: 120 });
  const message = h('textarea', { class: 'input', rows: 3, placeholder: t('request.messagePh'), maxlength: 1500 });
  const locSeg = h('div', { class: 'seg' }, ['TABLE', 'BOOTH', 'ONLINE'].map(l =>
    h('button', { type: 'button', class: l === location ? 'active' : '', onclick: e => {
      location = l; locSeg.querySelectorAll('button').forEach(b => b.classList.toggle('active', b === e.currentTarget));
      renderSlots();
    } }, t(`location.${l}`))));
  // the picked time has no free table: say what happens, and that the booth or online avoids it
  const tableHint = h('p', { class: 'small table-hint', hidden: true });

  const sendBtn = h('button', { class: 'btn btn-primary', disabled: true, onclick: submit },
    t(reschedule ? 'request.sendProposal' : chooseInvitee ? 'request.sendInvitation' : 'request.send'));

  const whoSeg = !reschedule && company && companyMembers > 1 ? h('div', { class: 'seg wrap-seg', role: 'radiogroup', 'aria-label': t('request.who') },
    [[false, person.fullName.split(' ')[0]], [true, t('request.anyoneFrom', { company: company.name })]].map(([v, label]) => h('button', {
      type: 'button', role: 'radio', class: v === toCompany ? 'active' : '', 'aria-checked': String(v === toCompany),
      onclick: e => {
        toCompany = v;
        name = v ? company.name : person.fullName;
        whoSeg.querySelectorAll('button').forEach(b => { b.classList.toggle('active', b === e.currentTarget); b.setAttribute('aria-checked', String(b === e.currentTarget)); });
        companyHint.hidden = !v;
        selTime = null;
        load();
      },
    }, label))) : null;
  const companyHint = h('p', { class: 'small muted', hidden: true }, t('request.companyHint', { company: company?.name || '', n: companyMembers }));

  if (chooseInvitee) {
    picker = meetingInviteePicker(p => {
      person = p;
      name = p?.fullName;
      selDay = null;
      selTime = null;
      errorBox.hidden = true;
      load();
    });
    setTimeout(() => picker.input.focus(), 0);
  }
  const fields = h('fieldset', { class: 'stack', style: 'border:0;margin:0;padding:0;min-width:0' },
    picker?.element || personEl(person, personSub(person)),
    whoSeg ? h('div', { class: 'field' }, h('span', {}, t('request.who')), whoSeg, companyHint) : null,
    errorBox,
    h('div', { class: 'row wrap', style: 'justify-content:space-between' },
      h('label', { class: 'field' }, h('span', {}, t('request.day'))),
      h('label', { class: 'row' }, h('span', { class: 'muted small' }, t('request.duration')), durSel)),
    dayTabs,
    h('div', { class: 'field' }, h('span', {}, t('request.time')), slotsBox),
    reschedule ? null : h('label', { class: 'field' }, h('span', {}, t('request.subject')), subject),
    reschedule ? null : h('label', { class: 'field' }, h('span', {}, `${t('request.message')} (${t('common.optional')})`), message),
    reschedule ? null : h('div', { class: 'field' }, h('span', {}, t('request.location')), locSeg),
    tableHint);
  m.body.append(fields);
  m.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => m.close() }, t('common.cancel')), sendBtn);

  async function load() {
    availability?.abort();
    days = [];
    clear(dayTabs);
    clear(slotsBox);
    tableHint.hidden = true;
    sendBtn.disabled = true;
    if (!person) {
      slotsBox.append(h('p', { class: 'small muted' }, t('request.pickInvitee')));
      return;
    }
    const current = availability = new AbortController();
    slotsBox.append(loadingEl());
    try {
      const q = toCompany ? { company: company.id, duration: dur } : { with: person.id, duration: dur, exclude: meeting?.id };
      const result = await readApi('GetAvailability', q, current.signal);
      if (current.signal.aborted) return;
      days = result.days;
      if (!selDay || !days.some(d => d.date === selDay)) {
        selDay = (days.find(d => d.slots.some(s => s.free)) || days[0])?.date;
      }
      if (!days.length) {
        selTime = null;
        clear(slotsBox).append(h('p', { class: 'small muted' }, t('request.noSlots')));
        return;
      }
      renderDays();
      renderSlots();
    } catch (err) {
      if (current.signal.aborted) return;
      clear(slotsBox).append(h('div', { class: 'alert error', role: 'alert' }, err.message, ' ',
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: load }, t('common.retry'))));
    }
  }

  function renderDays() {
    clear(dayTabs);
    for (const d of days) {
      const free = d.slots.filter(s => s.free).length;
      dayTabs.append(h('button', {
        type: 'button', class: `day-tab${d.date === selDay ? ' active' : ''}`, role: 'tab', 'aria-selected': d.date === selDay ? 'true' : 'false',
        onclick: () => { selDay = d.date; selTime = null; renderDays(); renderSlots(); },
      }, fmtDay(d.date), h('small', {}, `${free} ✓`)));
    }
  }

  function slotReason(r) {
    if (!r) return '';
    if (r === 'inPast') return t('request.slot.inPast');
    if (r.startsWith('me:')) return t('request.slot.me');
    if (r === 'them:companyBusy') return t('request.slot.companyBusy', { company: company?.name || '' });
    return t('request.slot.them', { name });
  }

  function renderSlots() {
    const d = days.find(x => x.date === selDay);
    if (!d) return;
    clear(slotsBox);
    const picked = d.slots.find(s => s.free && s.time === selTime);
    if (!picked) selTime = null;
    // a meeting at a table can't get one when every table is taken (booth and online meetings don't need one)
    const tableMatters = location === 'TABLE';
    for (const s of d.slots) {
      // times inside their "open to meet" window are highlighted: they asked for meetings then
      const open = s.free && s.open;
      const full = s.free && s.noTable && tableMatters;
      slotsBox.append(h('button', {
        type: 'button', class: `slot${s.time === selTime ? ' selected' : ''}${open ? ' open' : ''}${full ? ' no-table' : ''}`, disabled: !s.free,
        title: s.free ? `${s.time}–${s.end}${open ? ` · ${t('request.openToMeet', { name })}` : ''}${full ? ` · ${t('request.noTableSlot')}` : ''}` : slotReason(s.reason),
        onclick: () => { selTime = s.time; errorBox.hidden = true; renderSlots(); },
      }, s.time));
    }
    if (d.slots.some(s => s.free && s.open)) {
      slotsBox.append(h('p', { class: 'small', style: 'grid-column:1/-1;color:var(--teal);display:flex;gap:6px;align-items:center' },
        h('i', { class: 'open-dot' }), t('request.openLegend', { name })));
    }
    if (tableMatters && d.slots.some(s => s.free && s.noTable)) {
      slotsBox.append(h('p', { class: 'small muted', style: 'grid-column:1/-1;display:flex;gap:6px;align-items:center' },
        h('i', { class: 'no-table-dot' }), t('request.noTableLegend')));
    }
    if (!d.slots.some(s => s.free)) slotsBox.append(h('p', { class: 'muted small', style: 'grid-column:1/-1' }, t('request.noSlots')));
    tableHint.hidden = !(picked?.noTable && tableMatters);
    tableHint.textContent = tableHint.hidden ? '' : t(reschedule ? 'request.noTablePickedMove' : 'request.noTablePicked', { time: selTime });
    sendBtn.disabled = submitting || !picked;
  }

  function showConflict(err) {
    clear(errorBox).hidden = false;
    const alts = err.body?.alternatives || [];
    errorBox.append(h('div', { class: 'alert error' }, err.message,
      alts.length ? h('div', { style: 'margin-top:8px' }, h('div', { class: 'small' }, err.body.hint),
        h('div', { class: 'row wrap', style: 'margin-top:6px' }, alts.map(a => h('button', {
          class: 'btn btn-outline btn-sm', type: 'button',
          onclick: () => { selDay = a.date; selTime = a.time; errorBox.hidden = true; load(); },
        }, `${fmtDay(a.date)} · ${a.time}`)))) : null));
  }

  async function submit() {
    if (submitting || !person || !selDay || !selTime) return;
    submitting = true;
    sendBtn.disabled = true;
    fields.disabled = true;
    errorBox.hidden = true;
    try {
      let r;
      if (reschedule) {
        r = await api('RescheduleMeeting', { id: meeting.id }, { date: selDay, time: selTime, durationMinutes: dur });
        toast(r.status === 'PENDING' ? t('request.moved') : t('request.proposed', { name }), 'ok');
      } else {
        const data = {
          recipientId: toCompany ? null : person.id, organizationId: toCompany ? company.id : null, date: selDay, time: selTime,
          durationMinutes: dur, subject: subject.value, message: message.value, locationPreference: location,
        };
        const payload = JSON.stringify(data);
        if (!requestKeys.has(payload)) {
          requestKeys.set(payload, crypto.randomUUID ? crypto.randomUUID() : String(Date.now() + Math.random()));
        }
        r = await api('RequestMeeting', { idempotencyKey: requestKeys.get(payload) }, data);
        toast(toCompany ? t('request.sentCompany', { name: r.recipient.fullName, company: company.name }) : t('request.sent', { name }), 'ok');
      }
      if (m.el.isConnected) m.close();
      onDone?.(r);
    } catch (err) {
      if (err.status === 409 && m.el.isConnected) {
        selTime = null;
        showConflict(err);
        load();
      } else {
        showError(err);
      }
    } finally {
      submitting = false;
      fields.disabled = false;
      sendBtn.disabled = !selTime;
    }
  }

  load();
  return m;
}

// ------------------------------------------------------------------ SalesBrief drawer

async function openBrief(participantId, { title } = {}) {
  const m = modal({ title: title || t('brief.title'), drawer: true });
  m.body.append(loadingEl(t('brief.loading')));
  try {
    const data = await api('GetSalesBrief', { participantId });
    clear(m.body).append(briefContent(data));
  } catch (err) {
    clear(m.body).append(h('div', { class: 'alert error' }, err.message));
  }
  return m;
}

function briefContent(data) {
  const info = data.info || {};
  const p = info.person || {};
  const c = info.company || null;
  const b = info.brief || null;
  const src = info.source;
  const wrap = h('div', { class: 'stack' });

  const tag = src === 'salesbrief'
    ? h('span', { class: 'source-tag live' }, icon('check', 14), t('brief.source.salesbrief'))
    : h('span', { class: 'source-tag sample' }, icon('info', 14), src === 'sample' ? t('brief.source.sample') : t(`brief.source.${src}`));
  wrap.append(h('div', {}, tag));
  if (src === 'notFound' || src === 'error') return wrap;

  const photo = p.imageUrl
    ? h('img', { class: 'photo', src: p.imageUrl, alt: '', referrerpolicy: 'no-referrer', loading: 'lazy' })
    : h('span', { class: 'avatar lg', style: '--c:#1B6EC2' }, (p.name || '?').split(/\s+/).map(x => x[0]).slice(0, 2).join(''));
  wrap.append(h('div', { class: 'brief-hero' }, photo,
    h('div', { style: 'min-width:0' },
      h('h2', {}, p.name || ''),
      h('div', { class: 'muted' }, [p.role, c?.name].filter(Boolean).join(' · ')),
      p.location ? h('div', { class: 'muted small' }, icon('pin', 13), ' ', p.location) : null,
      info.linkedinUrl ? h('a', { href: info.linkedinUrl, target: '_blank', rel: 'noopener', class: 'small' }, icon('linkedin', 14), ' ', t('brief.openLinkedin')) : null)));

  if (p.email) wrap.append(h('div', { class: 'row small' }, icon('mail', 15), h('a', { href: `mailto:${p.email}` }, p.email)));
  else if (!data.emailVisible) wrap.append(h('div', { class: 'muted small row' }, icon('mail', 15), t('brief.emailHidden')));

  if (p.summary) wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.summary')), h('p', {}, p.summary)));

  if (b && (b.painPoints?.length || b.iceBreaker || b.talkingPoints || b.commonGrounds)) {
    wrap.append(h('div', { class: 'prep' },
      h('h3', { class: 'row' }, icon('spark', 16), t('brief.prep')),
      b.painPoints?.length ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.pains')), h('ul', {}, b.painPoints.map(x => h('li', {}, x)))) : null,
      b.iceBreaker ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.iceBreaker')), h('p', {}, b.iceBreaker)) : null,
      b.talkingPoints ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.talk')), h('p', {}, b.talkingPoints)) : null,
      b.commonGrounds ? h('div', { style: 'margin-top:8px' }, h('b', { class: 'small' }, t('brief.commonGrounds')), h('p', {}, b.commonGrounds)) : null));
  }

  const personRows = [['brief.role', p.role], ['brief.tenure', p.tenure], ['brief.seniority', p.seniority], ['brief.location', p.location], ['brief.education', p.education]]
    .filter(([, v]) => v);
  if (personRows.length || p.pastExperience) {
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.person')),
      h('dl', { class: 'kv' }, personRows.map(([k, v]) => [h('dt', {}, t(k)), h('dd', {}, v)])),
      p.pastExperience ? h('div', { style: 'margin-top:10px' }, h('b', { class: 'small' }, t('brief.experience')),
        h('ul', { style: 'margin:4px 0 0;padding-inline-start:18px' }, p.pastExperience.replace(/\.$/, '').split(/;\s*/).map(x => h('li', {}, x)))) : null));
  }

  if (c) {
    const rows = [['brief.industry', c.industry], ['brief.size', c.size], ['brief.location', c.location], ['brief.founded', c.founded],
      ['brief.audience', c.audience], ['brief.businessModel', c.businessModel], ['brief.maturity', c.maturity], ['brief.funding', c.funding],
      ['brief.clients', c.leadingClients], ['brief.techStack', c.techStack]].filter(([, v]) => v);
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.company')),
      h('div', { class: 'row', style: 'margin-bottom:8px' },
        c.logoUrl ? h('img', { class: 'company-logo', src: c.logoUrl, alt: '', referrerpolicy: 'no-referrer', loading: 'lazy' }) : null,
        h('div', {}, h('b', {}, c.name), c.linkedinUrl ? h('div', {}, h('a', { href: c.linkedinUrl, target: '_blank', rel: 'noopener', class: 'small' }, t('brief.openLinkedin'))) : null)),
      c.description ? h('p', { class: 'muted', style: 'margin-bottom:8px' }, c.description) : null,
      rows.length ? h('dl', { class: 'kv' }, rows.map(([k, v]) => [h('dt', {}, t(k)), h('dd', {}, v)])) : null));
  }

  if (b && (b.personalPostSummary || b.personalPosts?.length || b.companyPostSummary || b.companyPosts?.length)) {
    wrap.append(h('div', {}, h('div', { class: 'section-title' }, t('brief.posts')),
      b.personalPostSummary ? h('p', { class: 'small' }, b.personalPostSummary) : null,
      (b.personalPosts || []).slice(0, 3).map(x => h('div', { class: 'post small' }, x)),
      b.companyPostSummary || b.companyPosts?.length ? h('b', { class: 'small', style: 'display:block;margin-top:10px' }, t('brief.companyPosts')) : null,
      b.companyPostSummary ? h('p', { class: 'small' }, b.companyPostSummary) : null,
      (b.companyPosts || []).slice(0, 3).map(x => h('div', { class: 'post small' }, x))));
  }
  return wrap;
}

// ------------------------------------------------------------------ meeting details dialog (home / meetings)

async function openMeetingDialog(id, onChange, { notes = false } = {}) {
  // changes made inside (guests, notes) refresh the page once the dialog closes
  let changed = false;
  const m = modal({ title: t('meeting.noSubject'), wide: true, onClose: () => { if (changed) onChange?.(); } });
  m.body.append(loadingEl());
  const reload = async () => {
    const data = await api('GetMeeting', { id });
    const mt = data.meeting;
    m.head.querySelector('h2').textContent = meetingTitle(mt);
    const refresh = () => { changed = true; reload().catch(showError); };
    clear(m.body).append(meetingDetails(mt, data.history, refresh));
    const done = r => { changed = false; m.close(); onChange?.(r); };
    m.setFooter(
      downloadButton(t('meeting.ics'), 'GetMeetingIcs', { id: mt.id }, 'btn btn-ghost'),
      h('span', { class: 'spacer' }),
      meetingActions(mt, done));
    return mt;
  };
  try {
    const mt = await reload();
    if (notes && mt.actions?.notes) noteDialog(mt, () => { changed = true; reload().catch(showError); });
  } catch (err) {
    clear(m.body).append(h('div', { class: 'alert error' }, err.message));
  }
}

function meetingDetails(mt, history = [], onChange) {
  const box = h('div', { class: 'stack' });
  box.append(h('div', { class: 'row wrap' }, statusEl(mt.status),
    mt.role === 'GUEST' ? h('span', { class: 'chip' }, icon('userPlus', 13), t(mt.awaitingMe ? 'guests.invitedYou' : 'guests.youJoin')) : null,
    mt.awaitingMe && mt.role !== 'GUEST' ? h('span', { class: 'chip' }, t('meeting.awaitingYou')) : null,
    mt.awaitingThem ? h('span', { class: 'chip' }, t('meeting.awaitingThem', { name: mt.counterpart.fullName })) : null,
    mt.viaCompany ? h('span', { class: 'chip', title: t('company.viaHelp') }, icon('briefcase', 13), t(mt.role === 'RECIPIENT' ? 'company.picked' : 'company.via')) : null,
    mt.bookedByName ? h('span', { class: 'chip' }, icon('calendar', 13), t('meeting.bookedBy', { name: mt.bookedByName })) : null));
  box.append(h('div', { class: 'row' }, icon('clock', 16), `${fmtLongDay(mt.date)} · ${mt.start}–${mt.end}`));
  const clashes = conflictList(mt.conflicts);
  if (clashes) box.append(clashes);
  if (mt.proposal) {
    box.append(h('div', { class: 'alert info' }, mt.proposal.byMe
      ? t('meeting.proposalByMe', { day: fmtDay(mt.proposal.date), start: mt.proposal.start })
      : t('meeting.proposalBy', { name: mt.proposal.byName, day: fmtDay(mt.proposal.date), start: mt.proposal.start })));
  }
  box.append(h('div', { class: 'row wrap' }, locationEl(mt)));
  if (mt.locationType === 'WAITLIST') box.append(h('p', { class: 'small muted' }, t('waitlist.help')));
  const people = mt.role === 'ORGANIZER' || mt.role === 'COMPANY' || mt.role === 'GUEST' ? [mt.requester, mt.recipient] : [mt.counterpart];
  box.append(h('div', { class: 'row wrap', style: 'gap:18px' }, people.map(p => h('div', { class: 'row wrap' }, personEl(p, personSub(p)),
    h('button', { class: 'btn btn-outline btn-sm', onclick: () => openBrief(p.id, { title: t('meeting.brief') }) }, icon('linkedin', 14), t('discover.brief')),
    state.me && p.id !== state.me.id ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openChat(p.id) }, icon('chat', 14), t('chat.message')) : null))));
  // group meeting: the other people in it
  if (mt.guests?.length || mt.actions?.addGuest) {
    const list = h('div', { class: 'guests' }, (mt.guests || []).map(g => h('div', { class: 'guest-row' },
      personEl(g.person, personSub(g.person), 'sm'),
      h('span', { class: `chip small ${g.accepted ? 'chip-ok' : ''}` }, icon(g.accepted ? 'check' : 'clock', 12), t(g.accepted ? (g.checkedIn ? 'guests.checkedIn' : 'guests.accepted') : 'guests.invited')),
      mt.actions?.addGuest || mt.role === 'ORGANIZER' ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('guests.remove'), 'aria-label': t('guests.remove'), onclick: async () => {
        const c = await confirmDialog({ title: t('guests.removeTitle', { name: g.person.fullName }), confirmLabel: t('guests.remove'), danger: true });
        if (!c.ok) return;
        try { await api('RemoveMeetingGuest', { id: mt.id, participantId: g.person.id }); toast(t('guests.removed')); onChange?.(); } catch (err) { showError(err); }
      } }, icon('x', 14)) : null)));
    box.append(h('div', {}, h('div', { class: 'section-title row', style: 'justify-content:space-between' }, h('span', {}, t('guests.title')),
      mt.actions?.addGuest ? h('button', { class: 'btn btn-outline btn-sm', onclick: () => guestDialog(mt, onChange) }, icon('userPlus', 14), t('guests.add')) : null),
    mt.guests?.length ? list : h('p', { class: 'small muted' }, t('guests.none'))));
  }
  if (mt.message) box.append(h('div', {}, h('div', { class: 'section-title' }, t('meeting.message')), h('p', {}, mt.message)));
  // my private notes, rating and lead (spec 12)
  if (mt.actions?.notes) {
    const notesBox = h('div', { class: 'notes-box' }, loadingEl());
    box.append(h('div', {}, h('div', { class: 'section-title row', style: 'gap:6px' }, icon('note', 14), t('notes.title'),
      h('span', { class: 'small muted', style: 'font-weight:400;text-transform:none;letter-spacing:0' }, `· ${t('notes.private')}`)), notesBox));
    api('GetMeetingNote', { id: mt.id }).then(r => {
      const n = r.note;
      clear(notesBox).append(n
        ? h('div', { class: 'stack', style: 'gap:6px' },
          h('div', { class: 'row wrap' }, starsEl(n.rating, 15), n.interest ? h('span', { class: 'chip' }, t(`notes.interest.${n.interest}`)) : null,
            h('span', { class: `chip lead-${n.leadStatus}` }, t(`lead.status.${n.leadStatus}`)),
            n.followUpDate ? h('span', { class: `chip ${n.followUpDue ? 'chip-warn' : ''}` }, icon('clock', 12), `${t('notes.followUpOn')} ${fmtDay(n.followUpDate)}`) : null),
          n.notes ? h('p', { class: 'small', style: 'white-space:pre-wrap', dir: 'auto' }, n.notes) : null,
          n.followUp ? h('p', { class: 'small' }, h('b', {}, `${t('notes.next')}: `), h('span', { dir: 'auto' }, n.followUp)) : null,
          h('div', {}, h('button', { class: 'btn btn-outline btn-sm', onclick: () => noteDialog(mt, onChange) }, icon('edit', 14), t('notes.edit'))))
        : h('div', { class: 'row wrap', style: 'justify-content:space-between' }, h('span', { class: 'small muted' }, t('notes.empty')),
          h('button', { class: 'btn btn-primary btn-sm', onclick: () => noteDialog(mt, onChange) }, icon('star', 14),
            t(new Date(mt.startAt) <= new Date() ? 'notes.rate' : 'notes.prepare'))));
    }).catch(() => clear(notesBox));
  }
  if (mt.cancelReason) box.append(h('p', { class: 'muted' }, t('meeting.reasonLabel', { reason: mt.cancelReason })));
  if (history.length) {
    box.append(h('div', {}, h('div', { class: 'section-title' }, t('meeting.history')),
      h('ul', { class: 'small', style: 'margin:0;padding-inline-start:18px' }, history.map(x => h('li', {},
        `${x.at.slice(5)} · ${t(`history.${x.action}`)} · ${x.actorName || t('history.system')}`,
        x.newStart && x.oldStart ? ` (${x.oldStart.slice(11)} → ${x.newStart.slice(11)})` : '',
        x.note ? ` — ${x.note}` : '')))));
  }
  return box;
}

// ------------------------------------------------------------------ meeting notes, rating and lead (spec 12)

const LEAD_STATUSES = ['NEW', 'IN_PROGRESS', 'OPPORTUNITY', 'CLOSED', 'NOT_RELEVANT'];

/** Write or edit my private note on a meeting: rating (once it started), interest, notes, follow-up and lead status. */
async function noteDialog(mt, onSaved) {
  const d = modal({ title: t('notes.title'), subtitle: `${mt.role === 'GUEST' || mt.role === 'COMPANY' ? `${mt.requester.fullName} & ${mt.recipient.fullName}` : mt.counterpart.fullName} · ${fmtDay(mt.date)} ${mt.start}`, wide: true });
  d.body.append(loadingEl());
  let n = null;
  try { n = (await api('GetMeetingNote', { id: mt.id })).note; } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); return; }
  const started = new Date(mt.startAt) <= new Date();
  let rating = n?.rating || 0;
  let interest = n?.interest || '';
  const starBox = h('div', { class: 'star-input', role: 'radiogroup', 'aria-label': t('notes.rating') });
  const drawStars = () => {
    clear(starBox).append(...[1, 2, 3, 4, 5].map(i => h('button', { type: 'button', role: 'radio', 'aria-checked': String(i === rating), class: i <= rating ? 'on' : '',
      title: t('notes.ratingN', { n: i }), 'aria-label': t('notes.ratingN', { n: i }), disabled: !started,
      onclick: () => { rating = rating === i ? 0 : i; drawStars(); } }, icon(i <= rating ? 'starFill' : 'star', 24))));
  };
  drawStars();
  const intSeg = h('div', { class: 'seg' }, ['LOW', 'MEDIUM', 'HIGH'].map(k => h('button', { type: 'button', class: k === interest ? 'active' : '',
    onclick: e => { interest = interest === k ? '' : k; intSeg.querySelectorAll('button').forEach(b => b.classList.toggle('active', b === e.currentTarget && interest === k)); } },
    t(`notes.interest.${k}`))));
  const notes = h('textarea', { class: 'input', rows: 4, maxlength: 4000, placeholder: t('notes.notesPh') }, n?.notes || '');
  const discovered = h('input', { class: 'input', maxlength: 1000, value: n?.discoveredInterests || '', placeholder: t('notes.discoveredPh') });
  const followUp = h('input', { class: 'input', maxlength: 1000, value: n?.followUp || '', placeholder: t('notes.followUpPh') });
  const followUpDate = h('input', { class: 'input', type: 'date', value: n?.followUpDate || '' });
  const status = h('select', { class: 'input' }, LEAD_STATUSES.map(s => h('option', { value: s, selected: s === (n?.leadStatus || 'NEW') }, t(`lead.status.${s}`))));
  const value = h('input', { class: 'input', type: 'number', min: 0, step: 1000, value: n?.estimatedValue ?? '', placeholder: '0' });
  const currency = h('select', { class: 'input', style: 'width:auto' }, ['EUR', 'USD', 'ILS', 'GBP'].map(c => h('option', { value: c, selected: c === (n?.currency || 'EUR') }, c)));
  const fld = (label, control, hint) => h('label', { class: 'field' }, h('span', {}, label), control, hint ? h('span', { class: 'hint small muted' }, hint) : null);
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.replaceChildren(h('div', { class: 'stack', style: 'gap:14px' },
    h('p', { class: 'small muted row', style: 'gap:6px' }, icon('shield', 14), t('notes.privacy')),
    h('div', { class: 'form-grid' },
      h('div', { class: 'field' }, h('span', {}, t('notes.rating')), starBox, started ? null : h('span', { class: 'hint small muted' }, t('notes.rateLater'))),
      h('div', { class: 'field' }, h('span', {}, t('notes.interest')), intSeg),
      h('div', { class: 'full' }, fld(t('notes.notes'), notes)),
      h('div', { class: 'full' }, fld(t('notes.discovered'), discovered)),
      fld(t('notes.followUp'), followUp), fld(t('notes.followUpDate'), followUpDate),
      fld(t('lead.status'), status), h('div', { class: 'field' }, h('span', {}, t('lead.value')), h('div', { class: 'row', style: 'gap:6px;flex-wrap:nowrap' }, value, currency))),
    err));
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    try {
      await api('SaveMeetingNote', { id: mt.id }, {
        rating: started ? rating : undefined, interest, notes: notes.value, discoveredInterests: discovered.value, followUp: followUp.value,
        followUpDate: followUpDate.value, leadStatus: status.value, estimatedValue: value.value === '' ? 0 : Number(value.value), currency: currency.value,
      });
      d.close();
      toast(t('notes.saved'), 'ok');
      onSaved?.();
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, icon('check', 16), t('common.save'));
  d.setFooter(h('a', { class: 'btn btn-ghost', href: 'leads.html' }, icon('note', 15), t('notes.allLeads')), h('span', { class: 'spacer' }),
    h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

// ------------------------------------------------------------------ group meetings: add a person

/** Invite someone else to join a meeting: colleagues first, people who are busy at that time are marked. */
async function guestDialog(mt, onDone) {
  const d = modal({ title: t('guests.addTitle'), subtitle: `${meetingTitle(mt)} · ${fmtDay(mt.date)} ${mt.start}–${mt.end}`, wide: true });
  d.body.append(loadingEl());
  let people;
  try {
    const [team, all] = await Promise.all([api('GetCompany'), api('GetParticipants', { eventId: state.event.id })]);
    const inMeeting = new Set([mt.requester.id, mt.recipient.id, ...(mt.guests || []).map(g => g.person.id)]);
    const colleagues = team.members.map(x => x.person).filter(p => !inMeeting.has(p.id) && p.type !== 'ORGANIZER' && p.type !== 'COORDINATOR');
    const counterpartCompany = all.map(r => r.participant).filter(p => p.organization.id === mt.counterpart.orgId && !inMeeting.has(p.id));
    const others = all.map(r => r.participant).filter(p => !inMeeting.has(p.id) && p.organization.id !== mt.counterpart.orgId);
    people = [...colleagues.map(p => ({ p, group: 'mine' })), ...counterpartCompany.map(p => ({ p, group: 'theirs' })), ...others.map(p => ({ p, group: 'other' }))];
  } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); return; }
  let free = {};
  try {
    const ids = people.slice(0, 60).map(x => x.p.id);
    if (ids.length) (await api('GetAvailabilityAt', { date: mt.date, time: mt.start, duration: mt.durationMinutes, ids: ids.join(',') })).forEach(x => { free[x.id] = x.free; });
  } catch { free = {}; }
  const q = h('input', { class: 'input', type: 'search', placeholder: t('guests.searchPh'), 'aria-label': t('guests.searchPh') });
  const list = h('div', { class: 'guest-pick' });
  const draw = () => {
    const term = q.value.trim().toLowerCase();
    clear(list);
    let lastGroup = null;
    people.filter(x => !term || `${x.p.fullName} ${x.p.organization.name}`.toLowerCase().includes(term)).slice(0, 40).forEach(x => {
      if (x.group !== lastGroup) { lastGroup = x.group; list.append(h('div', { class: 'menu-section' }, t(`guests.group.${x.group}`, { company: mt.counterpart.orgName }))); }
      const busy = free[x.p.id] === false;
      list.append(h('button', { type: 'button', class: `pick-row${busy ? ' busy' : ''}`, disabled: busy, title: busy ? t('guests.busy') : null, onclick: async () => {
        try {
          await api('AddMeetingGuest', { id: mt.id }, { participantId: x.p.id });
          d.close();
          toast(t('guests.invitedMsg', { name: x.p.fullName }), 'ok');
          onDone?.();
        } catch (err) { showError(err); }
      } }, personEl(x.p, `${x.p.title || ''}${x.p.title ? ' · ' : ''}${x.p.organization.name}`, 'sm'),
      h('span', { class: `chip small ${busy ? 'chip-warn' : 'chip-ok'}` }, t(busy ? 'guests.busy' : 'guests.free'))));
    });
    if (!list.children.length) list.append(h('p', { class: 'empty' }, t('discover.noResults')));
  };
  q.addEventListener('input', draw);
  d.body.replaceChildren(h('div', { class: 'stack', style: 'gap:10px' }, h('p', { class: 'small muted' }, t('guests.help')), q, list));
  draw();
  setTimeout(() => q.focus(), 50);
}

// ------------------------------------------------------------------ venue map

/** The venue map (spec 9.3). With a pin: that place is highlighted, e.g. the table of a meeting. */
async function mapDialog(pin = null, label = '') {
  const d = modal({ title: t('map.venue'), subtitle: label || null, wide: true });
  d.el.classList.add('map-dialog');
  d.body.append(loadingEl());
  try {
    const v = await api('GetVenue');
    if (!v.mapUrl) { clear(d.body).append(h('p', { class: 'empty' }, t('map.none'))); return; }
    const marks = [
      ...v.tables.filter(x => x.x != null).map(x => ({ x: x.x, y: x.y, label: x.code, kind: 'table', title: `${x.code} · ${x.zone}` })),
      ...v.booths.filter(x => x.x != null).map(x => ({ x: x.x, y: x.y, label: x.booth, kind: 'booth', title: `${x.booth} · ${x.name}` })),
    ];
    const stage = h('div', { class: 'map-stage' }, h('img', { src: v.mapUrl, alt: t('map.venue') }),
      marks.map(k => h('span', { class: `map-dot ${k.kind}${pin && Math.abs(pin.x - k.x) < 0.01 && Math.abs(pin.y - k.y) < 0.01 ? ' hit' : ''}`,
        style: `left:${k.x}%;top:${k.y}%`, title: k.title })),
      pin ? h('span', { class: 'map-pin', style: `left:${pin.x}%;top:${pin.y}%` }, icon('pin', 30), h('b', {}, pin.label)) : null);
    clear(d.body).append(h('div', { class: 'stack', style: 'gap:10px' },
      pin ? h('div', { class: 'alert info row', style: 'gap:8px' }, icon('pin', 16), h('span', {}, t('map.directions', { place: label || pin.label }))) : null,
      h('div', { class: 'map-scroll' }, stage),
      h('div', { class: 'legend small muted row wrap' }, h('span', { class: 'row', style: 'gap:6px' }, h('i', { class: 'map-dot table static' }), t('map.legend.table')),
        h('span', { class: 'row', style: 'gap:6px' }, h('i', { class: 'map-dot booth static' }), t('map.legend.booth')))));
  } catch (err) { clear(d.body).append(h('div', { class: 'alert error' }, err.message)); }
}
