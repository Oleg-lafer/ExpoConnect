// Terms of use and privacy policy (public). Plain-language summary of what the platform keeps and why;
// the operator replaces the placeholder note with their legal text before going live.
(async () => {
'use strict';


await init('privacy', { auth: false });
document.title = `${t('privacy.title')} · ${t('app.name')}`;
const langBtn = document.getElementById('lang');
langBtn.append(icon('globe', 16), ' ', t('header.otherLanguage'));
langBtn.addEventListener('click', switchLang);

const SECTIONS = ['what', 'why', 'who', 'linkedin', 'messages', 'keep', 'rights', 'security', 'terms', 'contact'];
const doc = document.getElementById('doc');
doc.append(
  h('h1', {}, t('privacy.title')),
  h('p', { class: 'muted' }, t('privacy.updated')),
  h('div', { class: 'note' }, t('privacy.draft')),
  ...SECTIONS.flatMap(s => {
    const items = t(`privacy.${s}.items`);
    return [
      h('h2', {}, t(`privacy.${s}.title`)),
      h('p', {}, t(`privacy.${s}.text`)),
      ...(items !== `privacy.${s}.items` ? [h('ul', {}, items.split('|').map(x => h('li', {}, x)))] : []),
    ];
  }),
  h('p', { style: 'margin-top:20px' }, h('a', { class: 'btn btn-outline', href: 'settings.html#privacy' }, icon('lock', 16), t('privacy.manage'))));

})().catch(err => { console.error(err); showError(err); });
