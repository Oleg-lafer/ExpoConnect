// API documentation: every command of ExpoConnect.jsp (ListCommands), grouped by who may call it.
(async () => {
'use strict';


await init('api');

const ROLES = ['ANYONE', 'SIGNED_IN', 'PARTICIPANT', 'STAFF', 'ORGANIZER', 'SUPER_ADMIN'];
const docsEl = document.getElementById('docs');
docsEl.append(loadingEl());
let list;
try {
  list = await api('ListCommands');
} catch (err) {
  clear(docsEl);
  showError(err);
  throw err;
}

function saveList() {
  const blob = new Blob([JSON.stringify(list, null, 2)], { type: 'application/json' });
  const a = h('a', { href: URL.createObjectURL(blob), download: 'expoconnect-commands.json' });
  document.body.append(a);
  a.click();
  setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 1000);
}
document.getElementById('tools').append(
  h('button', { type: 'button', class: 'btn btn-outline', onclick: saveList }, icon('download', 16), t('apiDocs.download')));

const groups = {};
for (const c of list) (groups[c.role] ||= []).push(c);

function commandEl(c) {
  const opts = c.options || [];
  return h('div', { class: 'op', 'data-search': c.command.toLowerCase() },
    h('div', { class: 'op-head' },
      h('code', { class: 'path' }, c.command),
      opts.includes('GET') ? h('span', { class: 'verb get' }, t('apiDocs.get')) : null,
      opts.includes('ALLOW_REJECTED') ? h('span', { class: 'chip' }, t('apiDocs.allowRejected')) : null));
}

const search = h('input', { class: 'input api-search', type: 'search', placeholder: t('apiDocs.search'), 'aria-label': t('apiDocs.search') });
const example = `${API_URL}?Command=GetAuthOptions`;
clear(docsEl).append(
  h('div', { class: 'card api-intro' },
    h('div', {}, t('apiDocs.intro', { n: list.length })),
    h('pre', { class: 'schema' }, 'POST ExpoConnect.jsp\n  Command=GetMe\n  Token=…\n  Lang=he\n  id=12\n  Data={"reason":"…"}'),
    h('div', {}, icon('lock', 14), ' ', t('apiDocs.auth'), ' ', h('code', {}, 'Token'), ' · ', h('code', {}, 'Lang=he')),
    h('div', {}, icon('code', 14), ' ', h('a', { href: example, target: '_blank', rel: 'noopener' }, 'ExpoConnect.jsp?Command=GetAuthOptions')),
    h('div', {}, icon('code', 14), ' ', t('apiDocs.webhooks'))),
  search,
  ...ROLES.filter(r => groups[r]).map(role => h('details', { class: 'card tag', 'data-tag': role, open: true },
    h('summary', {}, h('span', {}, t(`apiDocs.role.${role}`)), h('span', { class: 'chip' }, groups[role].length)),
    groups[role].sort((a, b) => a.command.localeCompare(b.command)).map(commandEl))));

search.addEventListener('input', () => {
  const q = search.value.trim().toLowerCase();
  docsEl.querySelectorAll('details.tag').forEach(tag => {
    let any = false;
    tag.querySelectorAll('.op').forEach(op => { const hit = !q || op.dataset.search.includes(q); op.hidden = !hit; any ||= hit; });
    tag.hidden = !any;
  });
});

})().catch(err => { console.error(err); showError(err); });
