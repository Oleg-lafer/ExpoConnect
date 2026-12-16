// Messages (spec 10.3): one-to-one chat between participants of the event.
// Who may write to whom is decided by the server (organizer setting: people you meet / everyone / off).
// Every conversation can be blocked; any message can be reported to the event team.
(async () => {
'use strict';


await init('messages');

const listEl = document.getElementById('list');
const threadEl = document.getElementById('thread');
const chatEl = document.getElementById('chat');
const params = new URLSearchParams(location.search);
let current = params.get('with') ? Number(params.get('with')) : null;
let conversations = [];
let lastThreadKey = '';

function stamp(s) {
  if (!s) return '';
  const today = new Date().toISOString().slice(0, 10);
  return s.slice(0, 10) === today ? s.slice(11, 16) : fmtDay(s.slice(0, 10), { day: 'numeric', month: 'short' });
}

async function loadList() {
  try {
    const r = await api('GetConversations');
    conversations = r.conversations;
    drawList(r);
  } catch (err) { showError(err); }
}

function drawList(r) {
  clear(listEl).append(h('div', { class: 'head' }, h('b', {}, t('chat.conversations')),
    r.mode === 'OFF' ? h('span', { class: 'chip' }, t('chat.modeOff')) : null));
  if (!conversations.length) {
    listEl.append(h('div', { class: 'chat-empty', style: 'height:auto;padding:32px 16px' },
      h('div', {}, icon('chat', 32), h('p', { style: 'margin-top:8px' }, t('chat.noConversations')),
        h('a', { class: 'btn btn-outline btn-sm', href: 'discover.html', style: 'margin-top:8px' }, icon('search', 14), t('chat.findPeople')))));
  }
  conversations.forEach(c => listEl.append(h('button', {
    class: `conv${c.unread ? ' unread' : ''}${c.with.id === current ? ' active' : ''}`, 'aria-current': c.with.id === current ? 'true' : null,
    onclick: () => open(c.with.id),
  }, avatarEl(c.with, 'sm'),
  h('span', { style: 'min-width:0' }, h('span', { class: 'name ellipsis' }, c.with.fullName, c.staff ? h('small', { class: 'muted' }, ` · ${t('chat.eventTeam')}`) : null),
    h('span', { class: 'last ellipsis', dir: 'auto' }, c.blockedByMe ? t('chat.blocked') : `${c.lastFromMe ? `${t('chat.you')}: ` : ''}${c.last || ''}`)),
  h('time', {}, stamp(c.lastAt)))));
}

function open(id) {
  current = id;
  lastThreadKey = '';
  history.replaceState(null, '', `?with=${id}`);
  chatEl.classList.add('open');
  loadThread(true);
}

async function loadThread(first = false) {
  if (!current) { drawNoThread(); return; }
  if (first) clear(threadEl).append(loadingEl());
  try {
    const r = await api('GetConversation', { participantId: current });
    const key = JSON.stringify([r.messages.map(m => [m.id, m.hidden, m.reportedByMe]), r.canSend, r.blockedByMe]);
    if (!first && key === lastThreadKey) return;
    lastThreadKey = key;
    drawThread(r, first);
    // opening a thread marks it read: refresh the list (unread dot) and the header badge
    if (first) loadList();
    window.dispatchEvent(new Event('expo:chat-read'));
  } catch (err) {
    clear(threadEl).append(h('div', { class: 'chat-empty' }, h('p', {}, err.message)));
  }
}

function drawNoThread() {
  chatEl.classList.remove('open');
  clear(threadEl).append(h('div', { class: 'chat-empty' }, h('div', {}, icon('chat', 40), h('p', { style: 'margin-top:8px' }, t('chat.pick')))));
}

function drawThread(r, scrollDown) {
  const box = h('div', { class: 'msgs', role: 'log', 'aria-label': t('chat.with', { name: r.with.fullName }) });
  const nearBottom = !scrollDown && threadEl.querySelector('.msgs') && (() => {
    const m = threadEl.querySelector('.msgs');
    return m.scrollHeight - m.scrollTop - m.clientHeight < 80;
  })();
  let day = '';
  if (!r.messages.length) box.append(h('div', { class: 'day-sep' }, t('chat.startHint', { name: r.with.fullName })));
  r.messages.forEach(m => {
    const d = m.at.slice(0, 10);
    if (d !== day) { day = d; box.append(h('div', { class: 'day-sep' }, fmtDay(d))); }
    box.append(h('div', { class: `msg${m.mine ? ' mine' : ''}${m.hidden ? ' hidden-msg' : ''}`, dir: 'auto' },
      m.hidden ? t('chat.removed') : m.body,
      h('time', {}, m.at.slice(11, 16), m.reportedByMe ? ` · ${t('chat.reported')}` : ''),
      !m.mine && !m.hidden && !m.reportedByMe ? h('button', { class: 'btn btn-ghost btn-icon btn-sm report', title: t('chat.report'), 'aria-label': t('chat.report'), onclick: () => report(m) }, icon('flag', 14)) : null));
  });

  const head = h('div', { class: 'thread-head' },
    h('button', { class: 'btn btn-ghost btn-icon back-btn', 'aria-label': t('common.back'), onclick: () => { current = null; history.replaceState(null, '', 'messages.html'); drawNoThread(); loadList(); } }, icon('left', 18)),
    avatarEl(r.with, 'sm'),
    h('div', { class: 'who' }, h('b', { class: 'ellipsis', style: 'display:block' }, r.with.fullName), h('span', { class: 'small muted ellipsis', style: 'display:block' }, r.staff ? t('chat.eventTeam') : personSub(r.with))),
    !r.staff ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openBrief(r.with.id) }, icon('user', 14), h('span', { class: 'lbl' }, t('chat.profile'))) : null,
    !r.staff ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => block(r) }, icon('ban', 14), h('span', { class: 'lbl' }, t(r.blockedByMe ? 'chat.unblock' : 'chat.block'))) : null);

  let footer;
  if (r.canSend) {
    const ta = h('textarea', { class: 'input', rows: 1, maxlength: 2000, dir: 'auto', 'aria-label': t('chat.write'), placeholder: t('chat.write') });
    const send = h('button', { class: 'btn btn-primary', 'aria-label': t('chat.send'), type: 'submit' }, icon('send', 16), h('span', { class: 'lbl' }, t('chat.send')));
    ta.addEventListener('input', () => { ta.style.height = 'auto'; ta.style.height = `${Math.min(ta.scrollHeight, 140)}px`; });
    ta.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); footer.requestSubmit(); } });
    footer = h('form', { class: 'compose', onsubmit: async e => {
      e.preventDefault();
      const body = ta.value.trim();
      if (!body) return;
      send.disabled = true;
      try {
        await api('SendChatMessage', { participantId: current }, { body });
        ta.value = '';
        ta.style.height = 'auto';
        lastThreadKey = '';
        await loadThread();
        const m = threadEl.querySelector('.msgs');
        if (m) m.scrollTop = m.scrollHeight;
        loadList();
        threadEl.querySelector('textarea')?.focus();
      } catch (err) { showError(err); } finally { send.disabled = false; }
    } }, ta, send);
  } else {
    footer = h('div', { class: 'chat-note' }, icon(r.blockedByMe ? 'ban' : 'lock', 16), h('span', {}, r.reason || t('chat.cannotSend')));
  }
  const hadFocus = document.activeElement?.tagName === 'TEXTAREA' && threadEl.contains(document.activeElement);
  const draft = threadEl.querySelector('textarea')?.value || '';
  clear(threadEl).append(head, box, footer);
  if (draft && footer.querySelector('textarea')) footer.querySelector('textarea').value = draft;
  if (scrollDown || nearBottom) box.scrollTop = box.scrollHeight;
  if (hadFocus || scrollDown) footer.querySelector('textarea')?.focus({ preventScroll: true });
}

async function report(m) {
  const r = await confirmDialog({ title: t('chat.reportTitle'), text: t('chat.reportText'), confirmLabel: t('chat.report'), danger: true, withReason: true });
  if (!r.ok) return;
  try {
    await api('ReportChatMessage', { id: m.id }, { reason: r.reason });
    toast(t('chat.reportedToast'), 'ok');
    lastThreadKey = '';
    loadThread();
  } catch (err) { showError(err); }
}

async function block(r) {
  const blocking = !r.blockedByMe;
  if (blocking) {
    const c = await confirmDialog({ title: t('chat.blockTitle', { name: r.with.fullName }), text: t('chat.blockText'), confirmLabel: t('chat.block'), danger: true });
    if (!c.ok) return;
  }
  try {
    await api('BlockChat', { participantId: current }, { blocked: blocking });
    toast(t(blocking ? 'chat.blockedToast' : 'chat.unblockedToast'), 'ok');
    lastThreadKey = '';
    loadThread();
    loadList();
  } catch (err) { showError(err); }
}

await loadList();
if (current) { chatEl.classList.add('open'); loadThread(true); } else drawNoThread();
if (state.me) {
  // new messages: refresh the open thread often, the list less often (only while the tab is visible)
  setInterval(() => { if (!document.hidden && current) loadThread(); }, 8000);
  setInterval(() => { if (!document.hidden) loadList(); }, 30000);
}

})().catch(err => { console.error(err); showError(err); });
