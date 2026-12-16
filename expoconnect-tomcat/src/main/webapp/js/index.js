// Sign-in page: Google, email + password, "create an account" (the step-by-step sign-up), and the demo picker.
// An event's sign-up link is index.html?event=<slug>: the page then shows that event and signs people up for it.
(async () => {
'use strict';


await init('home', { auth: false });
document.title = `${t('app.name')} · LeadSpotting`;

const langBtn = document.getElementById('lang');
langBtn.append(icon('globe', 16), ' ', t('header.otherLanguage'));
langBtn.addEventListener('click', switchLang);

const params = new URLSearchParams(location.search);
const slug = params.get('event') || params.get('Event');
// where to go after signing in (a page of this site only, e.g. "checkin.html?t=…" from a table's QR code)
const nextRaw = params.get('next') || '';
const sitePage = p => (/^[a-z]+\.html(\?[A-Za-z0-9_=&%.~-]*)?$/.test(p || '') && !p.startsWith('index.html') ? p : null);
const next = sitePage(nextRaw);

// back from Google (google-callback.jsp): the outcome comes after the "#" — #token=…&next=…, #token=…&twoFactor=1
// (a pending sign-in: the authenticator code is still needed) or #error=<code>&message=<text>
const back = new URLSearchParams(location.hash.slice(1));
let googleError = '';
let googleTwoFactor = false;
if (back.has('token') || back.has('error')) {
  history.replaceState(null, '', location.pathname + location.search);
  if (back.get('token')) {
    setToken(back.get('token'));
    if (back.get('twoFactor') === '1') googleTwoFactor = true;
    else if (!slug) { location.replace(next || sitePage(back.get('next')) || 'home.html'); await new Promise(() => {}); }
    // an event's sign-up link: the "already signed in" step below joins or opens that event
  } else {
    googleError = errorText(back.get('error'), back.get('message'));
  }
}

const options = await loadAuthOptions();
const ev = options.event;

async function loadAuthOptions() {
  const box = document.getElementById('auth');
  for (;;) {
    clear(box).append(h('p', { role: 'status' }, t('common.loading')));
    markExpo('auth-options-start');
    try {
      return await readApi('GetAuthOptions', { event: slug });
    } catch (error) {
      await new Promise(retry => {
        const message = error.status === 0 ? error.message : t('login.authOptionsFailed');
        clear(box).append(h('p', { class: 'alert error', role: 'alert' }, message),
          h('button', { type: 'button', class: 'btn btn-outline', onclick: retry }, t('common.retry')));
      });
    }
  }
}
const eventQuery = ev?.slug ? `?event=${encodeURIComponent(ev.slug)}` : '';

// the link in the "confirm your email" message: index.html?verify=<token>
let verified = null;
if (params.get('verify')) {
  try {
    await api('VerifyEmail', { token: params.get('verify') });
    verified = { ok: true };
  } catch (ex) {
    verified = { ok: false, text: errorText(ex.body?.error, ex.message) };
  }
}

// the event's own branding on its sign-up page
if (ev?.brandColor) applyBrand(ev.brandColor);
if (ev?.logoUrl) document.getElementById('title').before(h('img', { class: 'event-hero-logo', src: ev.logoUrl, alt: ev.name || '' }));

// already signed in: go to the right page (or join the event this link is for)
if (options.signedIn) {
  if (next) { location.replace(next); await new Promise(() => {}); }
  try {
    const me = await api('GetMe');
    const member = (me.events || []).find(x => ev && x.eventId === ev.id);
    let next;
    if (slug && ev && !member && !me.account.superAdmin) next = `register.html${eventQuery}`;
    else if (member && !member.current) {
      const r = await api('SwitchEvent', { participantId: member.participantId });
      next = r.next;
    } else if (me.registration === 'REQUIRED') next = me.account.superAdmin ? 'events.html' : `register.html${eventQuery}`;
    else next = ['ORGANIZER', 'COORDINATOR'].includes(me.participant.type) && me.approval === 'APPROVED' ? 'admin.html' : 'home.html';
    location.replace(verified?.ok && next === 'home.html' ? 'home.html?verified=1' : next);
    await new Promise(() => {});
  } catch { /* session gone: show the page */ }
}

document.getElementById('title').append(...t('login.title', { event: '\u0000' }).split('\u0000').flatMap((part, i) =>
  i === 0 ? [part] : [h('em', {}, ev?.name || t('app.name')), part]));
if (ev?.description) document.getElementById('subtitle').textContent = ev.description;
if (ev) {
  document.getElementById('meta').append(...[
    h('span', { class: 'chip' }, icon('calendar', 14), eventDatesLabel(ev)),
    ev.venue || ev.city ? h('span', { class: 'chip' }, icon('pin', 14), [ev.venue, ev.city].filter(Boolean).join(', ')) : null,
    ev.registrationState === 'OPEN' && ev.registrationCloses
      ? h('span', { class: 'chip' }, icon('clock', 14), t('auth.registrationDeadline', { date: fmtDay(ev.registrationCloses, { day: 'numeric', month: 'long' }) })) : null].filter(Boolean));
}
document.getElementById('points').append(...['login.point1', 'login.point2', 'login.point3'].map(k =>
  h('li', {}, icon('check', 18), h('span', {}, t(k)))));

// ---------------------------------------------------------------- sign in
const GOOGLE_G = '<svg width="18" height="18" viewBox="0 0 48 48" aria-hidden="true"><path fill="#FFC107" d="M43.6 20.1H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 8 3l5.7-5.7C34 6.1 29.3 4 24 4 13 4 4 13 4 24s9 20 20 20 20-9 20-20c0-1.3-.1-2.6-.4-3.9z"/><path fill="#FF3D00" d="m6.3 14.7 6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 8 3l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z"/><path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z"/><path fill="#1976D2" d="M43.6 20.1H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.6-.4-3.9z"/></svg>';
const authEl = document.getElementById('auth');
const field = (label, input, extra) => h('label', { class: 'field' }, h('span', { class: 'row', style: 'justify-content:space-between' }, label, extra || null), input);

/** An error code → our own text for it; else the server's message (Google round trip); else "Google sign-in didn't work". */
function errorText(code, message) {
  if (!code) return '';
  const key = `auth.err.${code}`;
  const text = t(key);
  return text === key ? message || t('auth.err.google') : text;
}

/** "Continue with Google": a browser navigation to the API, which sends the browser to Google and Google back to this page. */
function googleHref() {
  const u = new URL(options.googleUrl, API_URL);
  u.searchParams.set('Lang', state.lang);
  return u.href;
}

function renderAuth(initialError = '') {
  clear(authEl);
  authEl.append(h('h2', {}, t('auth.signInTitle')));
  // Google sends the browser back to a web address: not offered when the page was opened from disk
  if (location.protocol !== 'file:') {
    if (options.google) {
      authEl.append(h('a', { class: 'btn btn-google', href: googleHref(), html: GOOGLE_G }, t('auth.google')));
    } else {
      authEl.append(h('button', { class: 'btn btn-google', type: 'button', disabled: true, title: t('auth.googleOff'), html: GOOGLE_G }, t('auth.google')),
        h('p', { class: 'hint', style: 'margin-top:-6px' }, t('auth.googleOff')));
    }
    authEl.append(h('div', { class: 'divider' }, t('auth.or')));
  }

  const email = h('input', { class: 'input', type: 'email', autocomplete: 'email', required: true, maxlength: 254, inputmode: 'email' });
  const pass = h('input', { class: 'input', type: 'password', required: true, autocomplete: 'current-password', maxlength: 200 });
  const err = h('div', { class: 'alert error', role: 'alert', hidden: !initialError }, initialError);
  const submit = h('button', { class: 'btn btn-primary', type: 'submit' }, t('auth.submitSignIn'));
  const forgot = h('a', { href: `reset.html${eventQuery}`, class: 'small' }, t('auth.forgot'));
  authEl.append(h('form', {
    onsubmit: async e => {
      e.preventDefault();
      if (submit.disabled) return;
      submit.disabled = true;
      submit.textContent = t('auth.signingIn');
      err.hidden = true;
      markExpo('sign-in-submit');
      try {
        const r = await api('SignIn', { email: email.value, password: pass.value });
        setToken(r.token);
        if (r.twoFactor) { renderTwoFactor(); return; }
        location.href = next || (slug ? `index.html${eventQuery}` : r.next);
      } catch (ex) {
        err.textContent = ex.message;
        err.hidden = false;
        submit.disabled = false;
        submit.textContent = t('auth.submitSignIn');
      }
    },
  }, field(t('auth.email'), email), field(t('auth.password'), pass, forgot), err, submit));

  const closed = ev && !options.registrationOpen;
  authEl.append(h('div', { class: 'signup-cta' },
    h('span', {}, t('auth.newHere')),
    closed ? h('span', { class: 'muted small' }, registrationClosedText(ev))
      : h('a', { class: 'btn btn-outline', href: `register.html${eventQuery}` }, t('auth.createAccount'), icon(state.lang === 'he' ? 'left' : 'right', 15))));
  markExpo('sign-in-ready');
}
/** Second step for accounts with two-step sign-in: the 6-digit code from the authenticator app, or a recovery code. */
function renderTwoFactor() {
  clear(authEl);
  const code = h('input', { class: 'input', autocomplete: 'one-time-code', inputmode: 'numeric', required: true, maxlength: 12, placeholder: '123456',
    style: 'font-size:22px;letter-spacing:.2em;text-align:center', 'aria-label': t('auth.twoFactorCode') });
  const err = h('div', { class: 'alert error', role: 'alert', hidden: true });
  const submit = h('button', { class: 'btn btn-primary', type: 'submit' }, t('auth.twoFactorVerify'));
  authEl.append(h('h2', {}, icon('shield', 20), ' ', t('auth.twoFactorTitle')),
    h('p', { class: 'muted' }, t('auth.twoFactorText')),
    h('form', { onsubmit: async e => {
      e.preventDefault();
      if (submit.disabled) return;
      submit.disabled = true;
      submit.textContent = t('auth.signingIn');
      err.hidden = true;
      markExpo('sign-in-submit');
      try {
        const r = await api('VerifyTwoFactor', { code: code.value.trim() });
        setToken(r.token);
        location.href = next || (slug ? `index.html${eventQuery}` : r.next);
      } catch (ex) {
        err.textContent = ex.message;
        err.hidden = false;
        submit.disabled = false;
        submit.textContent = t('auth.twoFactorVerify');
        code.select();
        if (ex.status === 401 && ex.body?.error === 'twoFactorExpired') setTimeout(() => renderAuth(ex.message), 1500);
      }
    } }, field(t('auth.twoFactorCode'), code), h('p', { class: 'hint' }, t('auth.twoFactorRecovery')), err, submit),
    h('button', { class: 'btn btn-ghost btn-sm', type: 'button', onclick: () => renderAuth() }, t('auth.twoFactorBack')));
  setTimeout(() => code.focus(), 30);
  markExpo('two-factor-ready');
}

if (googleTwoFactor) renderTwoFactor();
else renderAuth(googleError || (verified && !verified.ok ? verified.text : '') || errorText(params.get('error')));
if (params.get('deleted') === '1') authEl.prepend(h('div', { class: 'alert ok', role: 'status' }, t('auth.accountDeleted')));
if (verified?.ok) authEl.prepend(h('div', { class: 'alert ok', role: 'status' }, t('auth.verified')));
if (params.has('error') || params.has('deleted') || params.has('verify')) history.replaceState(null, '', `index.html${eventQuery}`);

// ---------------------------------------------------------------- demo picker
if (options.demo) {
  const users = await api('GetDemoUsers');
  document.getElementById('demo').hidden = false;

  async function enter(id) {
    try {
      const r = await api('DemoSignIn', { participantId: id });
      setToken(r.token);
      location.href = next || r.next;
    } catch (err) {
      showError(err);
    }
  }

  const roleKeys = { 'Tom Becker': 'login.role.tom', 'Yael Cohen': 'login.role.yael', 'Noa Shapira': 'login.role.noa', 'Ravi Sharma': 'login.role.ravi' };
  const featured = document.getElementById('featured');
  for (const f of users.featured) {
    const p = f.person;
    const role = f.superAdmin ? t('login.role.super') : roleKeys[p.fullName] ? t(roleKeys[p.fullName]) : t(`type.${p.type}`);
    featured.append(h('button', { class: `card fcard${f.superAdmin ? ' super' : ''}`, onclick: () => enter(p.id) },
      h('span', { class: 'role' }, role),
      h('div', { class: 'person' }, avatarEl(p, 'lg'), h('div', { class: 'who' }, h('b', {}, p.fullName), h('span', {}, p.title))),
      h('div', { class: 'muted small' }, p.organization.name, ' · ', p.organization.country),
      h('span', { class: 'btn btn-primary btn-sm', style: 'align-self:flex-start' }, t('login.enter'), icon(state.lang === 'he' ? 'left' : 'right', 14))));
  }

  const others = document.getElementById('others');
  const q = document.getElementById('q');
  const renderOthers = () => {
    const term = q.value.trim().toLowerCase();
    clear(others);
    users.others
      .filter(p => !term || `${p.fullName} ${p.orgName}`.toLowerCase().includes(term))
      .forEach(p => others.append(h('button', { onclick: () => enter(p.id) }, personEl(p, `${t(`type.${p.type}`)} · ${p.orgName}`, 'sm'))));
  };
  q.addEventListener('input', renderOthers);
  renderOthers();
}

})().catch(err => { console.error(err); showError(err); });
