// Forgot password: ask for the email (reset.html), then choose a new password from the emailed link (reset.html?token=…).
(async () => {
'use strict';


await init('home', { auth: false });
document.title = `${t('reset.title')} · ${t('app.name')}`;
const langBtn = document.getElementById('lang');
langBtn.append(icon('globe', 16), ' ', t('header.otherLanguage'));
langBtn.addEventListener('click', switchLang);

const params = new URLSearchParams(location.search);
const token = params.get('token');
const back = `index.html${params.get('event') ? `?event=${encodeURIComponent(params.get('event'))}` : ''}`;
document.getElementById('home').href = back;
const card = document.getElementById('card');
const err = h('div', { class: 'alert error', role: 'alert', hidden: true });

if (!token) {
  const email = h('input', { class: 'input', type: 'email', autocomplete: 'email', required: true, maxlength: 254 });
  const btn = h('button', { class: 'btn btn-primary', type: 'submit' }, t('reset.send'));
  card.append(h('h1', {}, t('reset.title')), h('p', { class: 'muted' }, t('reset.text')), err,
    h('form', { onsubmit: async e => {
      e.preventDefault();
      btn.disabled = true;
      try {
        await api('ForgotPassword', { email: email.value });
        clear(card).append(h('h1', {}, t('reset.sentTitle')), h('p', { class: 'muted' }, t('reset.sent', { email: email.value })),
          h('a', { class: 'btn btn-outline', href: back }, t('auth.signInTitle')));
      } catch (ex) { err.textContent = ex.message; err.hidden = false; btn.disabled = false; }
    } }, h('label', { class: 'field' }, h('span', {}, t('auth.email')), email), btn),
    h('a', { class: 'small', href: back }, t('common.back')));
} else {
  const pass = h('input', { class: 'input', type: 'password', autocomplete: 'new-password', minlength: 8, maxlength: 200, required: true });
  const btn = h('button', { class: 'btn btn-primary', type: 'submit' }, t('reset.save'));
  card.append(h('h1', {}, t('reset.newTitle')), err,
    h('form', { onsubmit: async e => {
      e.preventDefault();
      if (pass.value.length < 8) { err.textContent = t('auth.passwordHint'); err.hidden = false; return; }
      btn.disabled = true;
      try {
        const r = await api('ResetPassword', { token, password: pass.value });
        setToken(r.token);
        location.href = r.next;
      } catch (ex) { err.textContent = ex.message; err.hidden = false; btn.disabled = false; }
    } }, h('label', { class: 'field' }, h('span', {}, t('reset.newPassword')), pass, h('span', { class: 'hint small muted' }, t('auth.passwordHint'))), btn));
}

})().catch(err => { console.error(err); showError(err); });
