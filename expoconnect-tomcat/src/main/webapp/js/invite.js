// Invite link from an organizer (invite.html?code=…): the profile already exists, the person only picks
// how to sign in — Google, or a password for the invited email. No form to fill in.
(async () => {
'use strict';


await init('home', { auth: false });
document.title = `${t('invite.title')} · ${t('app.name')}`;
const langBtn = document.getElementById('lang');
langBtn.append(icon('globe', 16), ' ', t('header.otherLanguage'));
langBtn.addEventListener('click', switchLang);

const code = new URLSearchParams(location.search).get('code') || '';
const card = document.getElementById('card');
card.append(loadingEl());

let inv;
try {
  inv = await api('GetInvite', { code });
} catch {
  clear(card).append(h('h1', {}, t('invite.invalidTitle')), h('p', { class: 'muted' }, t('invite.invalid')),
    h('a', { class: 'btn btn-primary', href: 'index.html' }, t('auth.signInTitle')));
  await new Promise(() => {});
}

const options = await api('GetAuthOptions', { event: inv.event.slug });
const err = h('div', { class: 'alert error', role: 'alert', hidden: true });
const show = text => { err.textContent = text; err.hidden = false; };

async function accept(fields) {
  try {
    const r = await api('AcceptInvite', { code, ...fields });
    setToken(r.token);
    location.href = r.next;
  } catch (ex) { show(ex.message); }
}

/** "Continue with Google": claims the invite with the Google account; Google comes back to the sign-in page. */
function googleHref() {
  const u = new URL(options.googleUrl, API_URL);
  u.searchParams.set('invite', code);
  u.searchParams.set('return', 'index.html');
  u.searchParams.set('Lang', state.lang);
  return u.href;
}

clear(card).append(
  h('div', { class: 'row', style: 'gap:8px;color:var(--teal);font-weight:600;font-size:13px' }, icon('mail', 16), t('invite.title')),
  h('h1', {}, t('invite.heading', { name: inv.fullName.split(' ')[0], event: inv.event.name })),
  h('p', { class: 'muted' }, t('invite.text', { company: inv.company, dates: eventDatesLabel(inv.event) })),
  err);

if (inv.signedInAs) {
  card.append(h('p', { class: 'small' }, t('invite.signedInAs', { email: inv.signedInAs })),
    h('button', { class: 'btn btn-primary', onclick: () => accept({}) }, icon('check', 16), t('invite.acceptHere')));
} else {
  // Google sends the browser back to a web address: not offered when the page was opened from disk
  if (options.google && location.protocol !== 'file:') {
    card.append(h('a', { class: 'btn btn-google', href: googleHref(),
      html: '<svg width="18" height="18" viewBox="0 0 48 48" aria-hidden="true"><path fill="#FFC107" d="M43.6 20.1H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 8 3l5.7-5.7C34 6.1 29.3 4 24 4 13 4 4 13 4 24s9 20 20 20 20-9 20-20c0-1.3-.1-2.6-.4-3.9z"/><path fill="#FF3D00" d="m6.3 14.7 6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 8 3l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z"/><path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z"/><path fill="#1976D2" d="M43.6 20.1H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.6-.4-3.9z"/></svg>' },
    t('auth.google')), h('div', { class: 'divider' }, t('invite.orPassword')));
  }
  const pass = h('input', { class: 'input', type: 'password', autocomplete: 'new-password', minlength: 8, maxlength: 200, required: true });
  card.append(h('form', { onsubmit: e => { e.preventDefault(); if (pass.value.length < 8) { show(t('auth.passwordHint')); return; } accept({ password: pass.value }); } },
    h('label', { class: 'field' }, h('span', {}, t('auth.email')), h('input', { class: 'input', value: inv.email || '', disabled: true })),
    h('label', { class: 'field' }, h('span', {}, t('invite.choosePassword')), pass, h('span', { class: 'hint small muted' }, t('auth.passwordHint'))),
    h('button', { class: 'btn btn-primary', type: 'submit' }, t('invite.accept'))));
  card.append(h('p', { class: 'small muted' }, t('invite.haveAccount'), ' ', h('a', { href: `index.html?event=${encodeURIComponent(inv.event.slug)}` }, t('auth.signInTitle'))));
}

})().catch(err => { console.error(err); showError(err); });
