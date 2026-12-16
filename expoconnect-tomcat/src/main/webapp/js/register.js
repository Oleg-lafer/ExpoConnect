// Step-by-step sign-up: one question per screen. Required: name, email (+ password), company, LinkedIn.
// Afterwards three optional questions (how you attend, sectors, goal) that make the suggestions better;
// skipping them is fine — Discover asks again later.
(async () => {
'use strict';


await init('register', { auth: false });
const params = new URLSearchParams(location.search);
const slug = params.get('event') || params.get('Event');
const options = await api('GetAuthOptions', { event: slug });
const ev = options.event;
const eventQuery = ev?.slug ? `?event=${encodeURIComponent(ev.slug)}` : '';
document.title = `${t('nav.register')} · ${t('app.name')}`;

let me = null;
if (options.signedIn) {
  me = await api('GetMe');
  const member = (me.events || []).find(x => ev && x.eventId === ev.id);
  if (member) {
    // already in this event: just go there
    const r = member.current ? { next: me.participant && ['ORGANIZER', 'COORDINATOR'].includes(me.participant.type) ? 'admin.html' : 'home.html' }
      : await api('SwitchEvent', { participantId: member.participantId });
    location.replace(r.next);
    await new Promise(() => {});
  }
}
const signedIn = !!me;

// ---------------------------------------------------------------- page chrome
const tools = document.getElementById('tools');
if (signedIn) {
  tools.append(h('span', { class: 'ellipsis', style: 'max-width:220px' }, me.account.email),
    h('button', { class: 'btn btn-ghost btn-sm', onclick: signOut }, t('register.signOut')));
} else {
  tools.append(h('a', { class: 'btn btn-ghost btn-sm', href: `index.html${eventQuery}` }, t('auth.haveAccount')));
}
tools.append(h('button', { class: 'btn btn-ghost btn-sm lang-btn', onclick: switchLang, title: 'Language / שפה' }, icon('globe', 15), h('span', { class: 'lbl' }, t('header.otherLanguage'))));
document.getElementById('home-link').href = `index.html${eventQuery}`;
if (ev) {
  document.getElementById('event').append(icon('calendar', 16), h('span', {}, t('wz.joining'), ' ', h('b', {}, ev.name), ` · ${eventDatesLabel(ev)}`));
}

const stage = document.getElementById('stage');
const progress = document.getElementById('progress');

if (ev && !ev.registrationOpen) {
  stage.append(h('div', { class: 'wz-card' }, h('h1', { class: 'wz-q' }, registrationClosedText(ev)),
    h('a', { class: 'btn btn-outline', href: `index.html${eventQuery}` }, t('auth.signInTitle'))));
  await new Promise(() => {});
}

// ---------------------------------------------------------------- steps
const data = {
  fullName: signedIn ? (me.account.name || '') : '',
  email: '', password: '', company: '', linkedinUsername: '',
  type: null, interestIds: [], businessNeed: '',
};
const required = signedIn ? ['name', 'company', 'linkedin'] : ['name', 'email', 'password', 'company', 'linkedin'];
const optional = ['type', 'interests', 'need'];
let steps = required;
let index = 0;
let next = 'home.html';
let profile = null;

function drawProgress() {
  clear(progress);
  const all = [...required, ...optional];
  const at = steps === required ? index : required.length + index;
  all.forEach((s, i) => progress.append(h('i', { class: `${i >= required.length ? 'opt' : ''}${i < at ? ' done' : ''}` })));
}

function card(stepLabel, question, help, body, actions) {
  clear(stage).append(h('form', { class: 'wz-card', novalidate: true, onsubmit: e => { e.preventDefault(); actions.onNext(); } },
    h('div', { class: 'wz-step' }, stepLabel),
    h('h1', { class: 'wz-q' }, question),
    help ? h('p', { class: 'wz-help' }, help) : null,
    body,
    actions.error,
    h('div', { class: 'wz-actions' },
      actions.back ? h('button', { type: 'button', class: 'wz-back', onclick: actions.back }, icon(state.lang === 'he' ? 'right' : 'left', 16), t('common.back')) : null,
      h('span', { class: 'spacer' }),
      actions.skip ? h('button', { type: 'button', class: 'btn btn-ghost', onclick: actions.skip }, t('wz.skip')) : null,
      actions.nextBtn)));
  drawProgress();
  setTimeout(() => stage.querySelector('input, textarea, .wz-type')?.focus(), 30);
}

const errorBox = () => h('div', { class: 'alert error', role: 'alert', hidden: true });
function showErr(box, text) { box.textContent = text; box.hidden = false; }

function textStep(key, { type = 'text', autocomplete, value, validate, prefix, inputmode }) {
  const input = h('input', { class: 'input', type, autocomplete, value: value || '', maxlength: 200, inputmode, 'aria-label': t(`wz.${key}.q`) });
  const err = errorBox();
  const creates = index === steps.length - 1 && steps === required;
  const nextBtn = h('button', { class: 'btn btn-primary', type: 'submit' }, t(creates ? 'wz.create' : 'wz.continue'));
  const body = prefix ? h('div', { class: 'wz-li' }, h('span', { class: 'pre' }, prefix), input) : input;
  const extra = type === 'password' ? h('label', { class: 'row small muted', style: 'gap:6px;cursor:pointer' },
    h('input', { type: 'checkbox', onchange: e => { input.type = e.target.checked ? 'text' : 'password'; } }), t('wz.showPassword')) : null;
  card(t('wz.stepOf', { n: index + 1, total: required.length }), t(`wz.${key}.q`), t(`wz.${key}.help`),
    h('div', { class: 'stack', style: 'gap:8px' }, body, extra), {
    error: err, nextBtn,
    back: index > 0 ? () => { index--; render(); } : null,
    onNext: async () => {
      const v = input.value.trim();
      const problem = validate(v);
      if (problem) { showErr(err, problem); input.focus(); return; }
      data[stepField(key)] = key === 'password' ? input.value : key === 'linkedin' ? linkedinUsername(v) : v;
      if (index < steps.length - 1) { index++; render(); return; }
      nextBtn.disabled = true;
      await submit(err, nextBtn);
    },
  });
}

function stepField(key) {
  return { name: 'fullName', email: 'email', password: 'password', company: 'company', linkedin: 'linkedinUsername' }[key];
}

function linkedinUsername(raw) {
  const m = raw.match(/linkedin\.com\/in\/([^/?#]+)/i);
  const v = (m ? m[1] : raw).replace(/^\/+|\/+$/g, '').replace(/^@/, '');
  return /^[A-Za-z0-9\-_.%]{2,100}$/.test(v) ? v : null; // same rule as the server
}

const EMAIL_STEP_ERRORS = ['emailTaken', 'emailPreRegistered', 'invalidEmail', 'inviteSignInFirst'];

async function submit(err, btn) {
  btn.textContent = t('wz.creating');
  try {
    const body = { eventSlug: ev?.slug, fullName: data.fullName, company: data.company, linkedinUsername: data.linkedinUsername };
    const r = signedIn ? await api('Register', {}, body)
      : await api('JoinEvent', {}, { ...body, email: data.email, password: data.password });
    if (r.token) setToken(r.token); // a new account: signed in from now on
    next = r.next;
    profile = await api('GetMe');
    tools.querySelector('a.btn')?.remove(); // "I have an account" — they do now
    if (['ORGANIZER', 'COORDINATOR'].includes(profile.participant?.type)) { done(); return; }
    steps = optional;
    index = 0;
    render();
  } catch (ex) {
    const code = ex.body?.error;
    const back = EMAIL_STEP_ERRORS.includes(code) ? 'email' : code === 'weakPassword' ? 'password'
      : code === 'linkedinRequired' ? 'linkedin' : null;
    if (back && steps.includes(back) && steps.indexOf(back) !== index) {
      index = steps.indexOf(back);
      render();
      showErr(stage.querySelector('.alert.error'), ex.message);
      if (code === 'emailTaken') stage.querySelector('.alert.error').append(' ', h('a', { href: `index.html${eventQuery}` }, t('auth.signInTitle')));
      return;
    }
    showErr(err, ex.message);
    btn.disabled = false;
    btn.textContent = t('wz.create');
  }
}

// ---------------------------------------------------------------- optional questions
function typeStep() {
  const choices = ['EXHIBITOR', 'BUYER', 'VISITOR', 'INVESTOR'];
  const grid = h('div', { class: 'wz-types', role: 'radiogroup', 'aria-label': t('wz.type.q') }, choices.map(k => h('button', {
    type: 'button', class: 'wz-type', role: 'radio', 'aria-checked': String(data.type === k),
    onclick: () => { data.type = k; index++; render(); },
  }, h('b', {}, t(`register.typeName.${k}`)), h('span', {}, t(`register.typeDesc.${k}`)))));
  optionalCard('type', grid, null);
}

function interestsStep() {
  const picks = h('div', { class: 'picks' }, (profile?.event?.categories || ev?.categories || []).map(c => h('button', {
    type: 'button', class: 'chip cat pick', style: `--c:${c.color}`, 'aria-pressed': String(data.interestIds.includes(c.id)), 'data-id': c.id,
    onclick: e => { const b = e.currentTarget; b.setAttribute('aria-pressed', b.getAttribute('aria-pressed') === 'true' ? 'false' : 'true'); },
  }, c.name)));
  optionalCard('interests', picks, () => { data.interestIds = [...picks.querySelectorAll('[aria-pressed="true"]')].map(b => Number(b.dataset.id)); });
}

function needStep() {
  const ta = h('textarea', { class: 'input', maxlength: 1000, placeholder: t('register.businessNeedPh') }, data.businessNeed);
  optionalCard('need', ta, () => { data.businessNeed = ta.value.trim(); });
}

function optionalCard(key, body, collect) {
  const last = index === optional.length - 1;
  const err = errorBox();
  const nextBtn = key === 'type' ? null : h('button', { class: 'btn btn-primary', type: 'submit' }, t(last ? 'wz.finish' : 'wz.continue'));
  card(t('wz.optional', { n: index + 1, total: optional.length }), t(`wz.${key}.q`), t(`wz.${key}.help`), body, {
    error: err, nextBtn,
    back: index > 0 ? () => { index--; render(); } : null,
    skip: () => { if (last) finish(); else { index++; render(); } },
    onNext: () => { collect?.(); if (last) finish(); else { index++; render(); } },
  });
}

async function finish() {
  const body = {};
  if (data.type) body.type = data.type;
  if (data.interestIds.length) body.interestIds = data.interestIds;
  if (data.businessNeed) body.businessNeed = data.businessNeed;
  if (Object.keys(body).length) {
    try { await api('SaveProfile', {}, body); } catch { /* not critical: Discover asks again */ }
  }
  await offerPackages();
}

/** The event's participation packages, suggested once sign-up is done: choose one or skip (payment is arranged outside the app). */
let chosenPackage = null;
async function offerPackages() {
  let list = [];
  try { list = await api('GetPackages'); } catch { /* no packages: straight on */ }
  if (!list.length) { done(); return; }
  progress.hidden = true;
  const err = errorBox();
  const limits = p => [
    p.maxRequests == null ? t('wz.pkg.unlimited') : t('wz.pkg.requests', { n: p.maxRequests }),
    p.maxMeetingsPerDay ? t('wz.pkg.perDay', { n: p.maxMeetingsPerDay }) : null,
    p.sponsored ? t('wz.pkg.sponsored') : null,
  ].filter(Boolean);
  const choose = async (p, btn) => {
    btn.disabled = true;
    try {
      await api('ChoosePackage', {}, { packageId: p.id });
      chosenPackage = p;
      done();
    } catch (ex) { showErr(err, ex.message); btn.disabled = false; }
  };
  clear(stage).append(h('div', { class: 'wz-card' },
    h('div', { class: 'wz-step' }, t('wz.pkg.step')),
    h('h1', { class: 'wz-q' }, t('wz.pkg.q')),
    h('p', { class: 'wz-help' }, t('wz.pkg.help')),
    h('div', { class: 'wz-pkgs' }, list.map(p => {
      const btn = h('button', { type: 'button', class: `btn ${p.sponsored ? 'btn-primary' : 'btn-outline'}`, onclick: e => choose(p, e.currentTarget) }, t('wz.pkg.choose'));
      return h('div', { class: 'wz-pkg', style: `--c:${p.color || '#1B6EC2'}` },
        h('div', { class: 'row', style: 'justify-content:space-between;align-items:baseline;gap:8px' },
          h('b', {}, p.name), p.priceLabel ? h('span', { class: 'price' }, p.priceLabel) : null),
        h('ul', {}, limits(p).map(x => h('li', {}, icon('check', 14), h('span', {}, x)))),
        btn);
    })),
    err,
    h('p', { class: 'small muted' }, t('wz.pkg.payment')),
    h('div', { class: 'wz-actions' }, h('span', { class: 'spacer' }),
      h('button', { type: 'button', class: 'btn btn-ghost', onclick: () => done() }, t('wz.pkg.skip')))));
}

function done() {
  progress.hidden = true;
  const first = (data.fullName || profile?.participant?.fullName || '').split(' ')[0];
  const pending = profile?.approval === 'PENDING';
  clear(stage).append(h('div', { class: 'wz-card wz-done' },
    h('span', { class: 'big' }, icon('check', 30)),
    h('h1', { class: 'wz-q' }, t('wz.doneTitle', { name: first })),
    h('p', { class: 'wz-help', style: 'margin:0' }, pending ? t('wz.donePending') : t('wz.doneText')),
    chosenPackage ? h('p', { class: 'wz-hint' }, icon('check', 13), ' ', t('wz.pkg.chosen', { name: chosenPackage.name })) : null,
    !signedIn ? h('p', { class: 'wz-hint' }, icon('mail', 13), ' ', t('wz.verifySent', { email: data.email })) : null,
    h('a', { class: 'btn btn-primary', href: next, style: 'height:48px;padding:0 24px' }, t('wz.go', { event: ev?.name || t('app.name') }))));
}

function render() {
  if (steps === optional) {
    [typeStep, interestsStep, needStep][index]();
    return;
  }
  const key = steps[index];
  if (key === 'name') {
    textStep('name', { autocomplete: 'name', value: data.fullName, validate: v => (v.length < 2 ? t('wz.name.err') : null) });
  } else if (key === 'email') {
    textStep('email', { type: 'email', autocomplete: 'email', inputmode: 'email', value: data.email,
      validate: v => (/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(v) ? null : t('wz.email.err')) });
  } else if (key === 'password') {
    textStep('password', { type: 'password', autocomplete: 'new-password', value: data.password,
      validate: v => (v.length < 8 ? t('auth.passwordHint') : null) });
  } else if (key === 'company') {
    textStep('company', { autocomplete: 'organization', value: data.company, validate: v => (v ? null : t('wz.company.err')) });
  } else if (key === 'linkedin') {
    textStep('linkedin', { autocomplete: 'off', value: data.linkedinUsername, prefix: 'linkedin.com/in/',
      validate: v => (linkedinUsername(v) ? null : t('wz.linkedin.err')) });
    // keep the normalized username (not the pasted URL)
    const input = stage.querySelector('input.input');
    input.addEventListener('blur', () => { const u = linkedinUsername(input.value.trim()); if (u) input.value = u; });
  }
}

render();

})().catch(err => { console.error(err); showError(err); });
