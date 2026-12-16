(async () => {
'use strict';


await init('profile');

// back from "Connect Google Calendar" (google-callback.jsp): #google=connected or #google=error&error=<code>&message=<text>
const back = new URLSearchParams(location.hash.slice(1));
if (back.get('google') === 'connected') toast(t('profile.googleJustConnected'), 'ok');
if (back.get('google') === 'error') toast(back.get('message') || t('profile.googleError'), 'error');
if (back.has('google')) history.replaceState(null, '', location.pathname + location.search);

let me = state.me;
let o = me.organization;
const input = (attrs = {}) => h('input', { class: 'input', ...attrs });
const fld = (label, control, hint) => h('label', { class: 'field' }, h('span', {}, label), control, hint ? h('span', { class: 'hint small muted' }, hint) : null);
const sel = (options, value) => h('select', { class: 'input' }, options.map(([v, l]) => h('option', { value: v, selected: v === value }, l)));
function picks(selected) {
  const box = h('div', { class: 'picks' }, state.event.categories.map(c => h('button', {
    type: 'button', class: 'chip cat pick', style: `--c:${c.color}`, 'aria-pressed': String(selected.includes(c.id)), 'data-id': c.id,
    onclick: e => { const b = e.currentTarget; b.setAttribute('aria-pressed', b.getAttribute('aria-pressed') === 'true' ? 'false' : 'true'); },
  }, c.name)));
  box.values = () => [...box.querySelectorAll('[aria-pressed="true"]')].map(b => Number(b.dataset.id));
  return box;
}

// ---------------------------------------------------------------- profile card
function drawProfile() {
  clear(document.getElementById('profile')).append(
    h('div', { class: 'profile-head' }, avatarEl(me, 'lg'),
      h('div', { class: 'grow' }, h('h2', {}, me.fullName), h('div', { class: 'muted' }, [me.title, o.name].filter(Boolean).join(' · ')),
        h('div', { class: 'row wrap', style: 'margin-top:6px' }, h('span', { class: 'chip' }, t(`type.${me.type}`)),
          me.country || o.city ? h('span', { class: 'chip' }, icon('pin', 12), [o.city, me.country || o.country].filter(Boolean).join(', ')) : null,
          o.booth ? h('span', { class: 'chip' }, t('discover.booth', { code: o.booth })) : null,
          state.package ? h('span', { class: 'chip', style: `border-color:${state.package.color || 'var(--border)'}` }, icon('star', 12), state.package.name) : null)),
      h('button', { class: 'btn btn-outline btn-sm', onclick: editProfile }, icon('edit', 14), t('profile.edit'))),
    ...(state.package ? [packageBox(state.package)] : []),
    h('dl', { class: 'kv' },
      [h('dt', {}, t('profile.need')), h('dd', {}, me.businessNeed || h('span', { class: 'muted' }, t('profile.notSet')))],
      [h('dt', {}, t('profile.interests')), h('dd', { class: 'row wrap' }, me.interests.length ? me.interests.map(catChip) : h('span', { class: 'muted' }, t('profile.notSet')))],
      [h('dt', {}, t('profile.languages')), h('dd', {}, me.languages.join(', '))]));
}

/** My participation package: what it includes and how much of it I've used. */
function packageBox(p) {
  const used = p.maxRequests != null ? Math.min(100, Math.round((100 * p.requestsSent) / Math.max(1, p.maxRequests))) : null;
  return h('div', { class: 'pkg-box', style: `--c:${p.color || 'var(--blue)'}` },
    h('div', { class: 'row', style: 'justify-content:space-between;gap:8px' }, h('b', {}, t('packages.yours', { name: p.name })),
      p.sponsored ? h('span', { class: 'chip small' }, icon('star', 12), t('discover.sponsored')) : null),
    h('div', { class: 'small' }, p.maxRequests != null ? t('packages.requestsUsed', { n: p.requestsSent, max: p.maxRequests }) : t('packages.unlimited')),
    used != null ? h('div', { class: 'track', role: 'progressbar', 'aria-valuemin': 0, 'aria-valuemax': p.maxRequests, 'aria-valuenow': p.requestsSent, 'aria-label': t('packages.maxRequests') },
      h('i', { style: `width:${used}%` })) : null,
    p.maxMeetingsPerDay ? h('div', { class: 'small muted' }, t('packages.perDayN', { n: p.maxMeetingsPerDay })) : null);
}

function editProfile() {
  const d = modal({ title: t('profile.edit'), wide: true });
  const staff = ['ORGANIZER', 'COORDINATOR'].includes(me.type);
  const f = {
    fullName: input({ value: me.fullName, maxlength: 120, autocomplete: 'name' }),
    title: input({ value: me.title || '', maxlength: 120 }),
    country: input({ value: me.country || '', maxlength: 80 }),
    languages: input({ value: me.languages.join(', '), maxlength: 200 }),
    linkedinUsername: input({ value: me.linkedinUsername || '', maxlength: 200, dir: 'ltr' }),
    businessNeed: h('textarea', { class: 'input', rows: 3, maxlength: 1000, placeholder: t('register.businessNeedPh') }, me.businessNeed || ''),
  };
  const type = staff ? null : sel(['EXHIBITOR', 'BUYER', 'VISITOR', 'INVESTOR'].map(k => [k, t(`register.typeName.${k}`)]), me.type);
  const interests = picks(me.interests.map(c => c.id));
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.append(h('div', { class: 'form-grid' },
    fld(t('register.fullName'), f.fullName), fld(t('register.jobTitle'), f.title),
    type ? fld(t('register.type'), type) : h('span'), fld(t('register.country'), f.country),
    fld(t('register.languages'), f.languages), fld(t('register.linkedin'), f.linkedinUsername),
    h('div', { class: 'full' }, fld(t('register.businessNeed'), f.businessNeed)),
    h('div', { class: 'full field' }, h('span', {}, t('register.interests')), interests)), err);
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    const body = Object.fromEntries(Object.entries(f).map(([k, el]) => [k, el.value]));
    body.interestIds = interests.values();
    if (type) body.type = type.value;
    try {
      me = await api('SaveProfile', {}, body);
      o = me.organization;
      d.close(); drawProfile(); li.value = me.linkedinUsername || '';
      toast(t('profile.saved'), 'ok');
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, t('common.save'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

// ---------------------------------------------------------------- company card
const ORG_TYPES = ['MANUFACTURER', 'IMPORTER', 'DISTRIBUTOR', 'SERVICES', 'RETAILER', 'INVESTOR'];
function drawCompany() {
  const box = clear(document.getElementById('company'));
  box.append(
    h('div', { class: 'profile-head' }, orgLogoEl(o, 'sq lg'),
      h('div', { class: 'grow' }, h('b', {}, o.name),
        h('div', { class: 'muted small' }, [t(`orgType.${o.type}`), [o.city, o.country].filter(Boolean).join(', '), o.employeeRange ? t('company.employees', { n: o.employeeRange }) : null].filter(Boolean).join(' · ')),
        o.website ? h('a', { href: o.website, target: '_blank', rel: 'noopener', class: 'small', dir: 'ltr' }, o.website.replace(/^https?:\/\//, '')) : null)),
    h('dl', { class: 'kv' },
      [h('dt', {}, t('register.companyDescription')), h('dd', {}, o.description || h('span', { class: 'muted' }, t('profile.notSet')))],
      [h('dt', {}, t('company.products')), h('dd', {}, o.products.length ? h('ul', { class: 'products' }, o.products.map(p => h('li', {}, p))) : h('span', { class: 'muted' }, t('profile.notSet')))],
      o.categories.length ? [h('dt', {}, t('profile.sectors')), h('dd', { class: 'row wrap' }, o.categories.map(catChip))] : null,
      o.targetMarkets.length ? [h('dt', {}, t('profile.markets')), h('dd', {}, o.targetMarkets.join(', '))] : null,
      o.booth ? [h('dt', {}, t('setup.f.booth')), h('dd', {}, o.booth)] : null));
}

const editCompanyBtn = document.getElementById('edit-company');
editCompanyBtn.append(icon('edit', 14), t('company.edit'));
editCompanyBtn.addEventListener('click', () => {
  const d = modal({ title: t('company.edit'), subtitle: t('company.sharedNote'), wide: true });
  const f = {
    name: input({ value: o.name, maxlength: 120 }), country: input({ value: o.country || '' }), city: input({ value: o.city || '' }),
    website: input({ value: o.website || '', dir: 'ltr', placeholder: 'https://' }), type: sel(ORG_TYPES.map(k => [k, t(`orgType.${k}`)]), o.type),
    employeeRange: input({ value: o.employeeRange || '', placeholder: '11-50' }), booth: input({ value: o.booth || '', maxlength: 20 }),
    targetMarkets: input({ value: o.targetMarkets.join(', '), placeholder: t('register.targetMarketsPh') }),
    description: h('textarea', { class: 'input', rows: 3, maxlength: 2000 }, o.description || ''),
    products: h('textarea', { class: 'input', rows: 4, maxlength: 4000, placeholder: t('company.productsPh') }, o.products.join('\n')),
  };
  const sectors = picks(o.categories.map(c => c.id));
  const logo = logoEditor(o, async dataUrl => {
    const r = await api('UploadCompanyLogo', {}, { dataUrl });
    o = { ...o, logoUrl: r.logoUrl };
    drawCompany();
    return r;
  });
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.append(h('div', { class: 'stack', style: 'gap:14px' }, logo, h('div', { class: 'form-grid' },
    fld(t('register.companyName'), f.name), fld(t('company.type'), f.type), fld(t('register.country'), f.country), fld(t('register.city'), f.city),
    fld(t('register.website'), f.website), fld(t('company.size'), f.employeeRange),
    me.type === 'EXHIBITOR' ? fld(t('setup.f.booth'), f.booth) : h('span'), fld(t('register.targetMarkets'), f.targetMarkets),
    h('div', { class: 'full' }, fld(t('register.companyDescription'), f.description)),
    h('div', { class: 'full' }, fld(t('company.products'), f.products, t('company.productsHint'))),
    h('div', { class: 'full field' }, h('span', {}, t('register.companySectors')), sectors)), err));
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    const body = Object.fromEntries(Object.entries(f).map(([k, el]) => [k, el.value]));
    if (me.type !== 'EXHIBITOR') delete body.booth;
    body.categoryIds = sectors.values();
    try {
      o = await api('SaveCompany', {}, body);
      me = { ...me, organization: o };
      d.close(); drawCompany(); drawProfile();
      toast(t('profile.saved'), 'ok');
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, t('common.save'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
});

drawProfile();
drawCompany();

// ---------------------------------------------------------------- LinkedIn username
const li = document.getElementById('li');
li.value = me.linkedinUsername || '';
document.getElementById('li-form').addEventListener('submit', async e => {
  e.preventDefault();
  try {
    const p = await api('SetLinkedin', { username: li.value });
    li.value = p.linkedinUsername || '';
    toast(t('profile.linkedinSaved'), 'ok');
  } catch (err) { showError(err); }
});
document.getElementById('my-brief').addEventListener('click', () => openBrief(me.id));

// ---------------------------------------------------------------- availability
const availEl = document.getElementById('avail');
let rules = [];
const times = [];
for (let m = toMin(state.event.dayStart); m <= toMin(state.event.dayEnd); m += 30) times.push(`${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`);
function toMin(s) { const [a, b] = s.split(':').map(Number); return a * 60 + b; }

async function loadRules() {
  rules = await api('GetAvailabilityRules');
  clear(availEl);
  for (const r of rules) {
    const cb = h('input', { type: 'checkbox', checked: r.available });
    const from = h('select', { class: 'input', 'aria-label': t('profile.from') }, times.map(x => h('option', { value: x, selected: x === r.start }, x)));
    const to = h('select', { class: 'input', 'aria-label': t('profile.to') }, times.map(x => h('option', { value: x, selected: x === r.end }, x)));
    const sync = () => { from.disabled = to.disabled = !cb.checked; };
    cb.addEventListener('change', sync);
    sync();
    r.el = { cb, from, to };
    availEl.append(h('b', {}, fmtLongDay(r.date)), h('label', { class: 'row small' }, cb, t('profile.attending')), from, to);
  }
}
document.getElementById('save-avail').addEventListener('click', async () => {
  try {
    await api('SaveAvailabilityRules', {}, rules.map(r => ({ date: r.date, start: r.el.from.value, end: r.el.to.value, available: r.el.cb.checked })));
    toast(t('profile.saved'), 'ok');
    loadRules();
  } catch (err) { showError(err); }
});

// ---------------------------------------------------------------- blocks
const blocksEl = document.getElementById('blocks');
async function loadBlocks() {
  const blocks = await api('GetBlocks');
  clear(blocksEl);
  if (!blocks.length) blocksEl.append(h('p', { class: 'muted small' }, t('profile.noBlocks')));
  for (const b of blocks) {
    const open = b.kind === 'OPEN';
    blocksEl.append(h('div', { class: 'block-row' }, h('span', { style: open ? 'color:var(--teal)' : '' }, icon(open ? 'users' : 'ban', 16)),
      h('div', { style: 'flex:1;min-width:0' }, h('b', { class: 'small' }, `${fmtDay(b.date)} · ${b.start}–${b.end}`),
        h('div', { class: 'muted small ellipsis' }, [open ? t('calendar.openToMeet') : null, b.reason || (open ? null : t('calendar.blocked'))].filter(Boolean).join(' · '))),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', 'aria-label': t('common.delete'), title: t('common.delete'), onclick: async () => {
        try { await api('DeleteBlock', { id: b.id }); toast(t('calendar.blockDeleted')); loadBlocks(); } catch (err) { showError(err); }
      } }, icon('trash', 15))));
  }
}

// ---------------------------------------------------------------- Google Calendar
const googleEl = document.getElementById('google');
/** "Connect Google Calendar": a browser navigation to the API with this sign-in; Google comes back to this page. */
function googleConnectHref(connectUrl) {
  const u = new URL(connectUrl, API_URL);
  u.searchParams.set('Token', token() || '');
  u.searchParams.set('return', 'profile.html');
  u.searchParams.set('Lang', state.lang);
  return u.href;
}

async function loadGoogle() {
  const g = await api('GetGoogleStatus');
  clear(googleEl).append(h('div', { class: 'gcal' }, h('span', { class: 'logo' }, icon('calendar', 20)),
    h('div', { class: 'stack', style: 'gap:8px' },
      h('p', { class: 'small muted' }, t('profile.googleHelp')),
      !g.enabled ? h('div', { class: 'alert warn small' }, t('profile.googleDisabled'))
        : g.connected
          ? h('div', { class: 'row wrap' }, h('span', { class: 'status st-COMPLETED' }, g.email ? t('profile.googleConnectedAs', { email: g.email }) : t('profile.googleConnected')),
            h('button', { class: 'btn btn-outline btn-sm', onclick: async () => { try { await api('DisconnectGoogleCalendar'); loadGoogle(); } catch (err) { showError(err); } } }, t('profile.googleDisconnect')))
          : h('a', { class: 'btn btn-primary', href: googleConnectHref(g.connectUrl) }, icon('calendar', 16), t('profile.googleConnect')))));
}

Promise.all([loadRules(), loadBlocks(), loadGoogle()]).catch(showError);

})().catch(err => { console.error(err); showError(err); });
