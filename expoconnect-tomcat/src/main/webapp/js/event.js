// Event setup (organizers; super-admins in events they created): settings + sign-up link, sectors, tables,
// people (add / edit / invite / import CSV / export) and companies (profile, logo, products, booth).
(async () => {
'use strict';


await init('event');
if (!isStaff()) location.replace('admin.html');

// meeting coordinators work the entrance desk: they get only the Arrivals tab
const TABS = isOrganizer() ? ['settings', 'people', 'arrivals', 'companies', 'sectors', 'tables', 'venue', 'packages', 'integrations'] : ['arrivals'];
let tab = TABS.includes(location.hash.slice(1)) ? location.hash.slice(1) : TABS[0];
const tabsEl = document.getElementById('tabs');
const panel = document.getElementById('panel');
document.getElementById('sub').textContent = state.event.name;
if (TABS.length === 1) {
  tabsEl.hidden = true;
  document.querySelector('.page-head h1').textContent = t('setup.tab.arrivals');
  document.title = `${t('nav.arrivals')} · ${t('app.name')}`;
}

function renderTabs() {
  clear(tabsEl);
  TABS.forEach(k => tabsEl.append(h('button', { role: 'tab', class: k === tab ? 'active' : '', 'aria-selected': String(k === tab),
    onclick: () => { tab = k; history.replaceState(null, '', `#${k}`); renderTabs(); show(); } }, t(`setup.tab.${k}`))));
}

function show() {
  clearInterval(arrTimer);
  stopPeople();
  clear(panel).append(loadingEl());
  ({ settings, people, arrivals, companies, sectors, tables, venue, packages, integrations: () => integrationsPanel(panel, 'event') })[tab]()
    .catch(err => { clear(panel); showError(err); });
}

const input = (attrs = {}) => h('input', { class: 'input', ...attrs });
const fld = (label, control, hint) => h('label', { class: 'field' }, h('span', {}, label), control, hint ? h('span', { class: 'hint small muted' }, hint) : null);
const sel = (options, value) => h('select', { class: 'input' }, options.map(([v, l]) => h('option', { value: v, selected: String(v) === String(value) }, l)));

// ---------------------------------------------------------------- settings
async function settings() {
  const s = await api('GetEventSettings');
  const f = {
    name: input({ value: s.name, maxlength: 120 }), nameHe: input({ value: s.nameHe || '', maxlength: 120, dir: 'rtl' }),
    description: h('textarea', { class: 'input', rows: 2, maxlength: 2000 }, s.description || ''),
    descriptionHe: h('textarea', { class: 'input', rows: 2, maxlength: 2000, dir: 'rtl' }, s.descriptionHe || ''),
    venue: input({ value: s.venue || '' }), venueHe: input({ value: s.venueHe || '', dir: 'rtl' }),
    city: input({ value: s.city || '' }), cityHe: input({ value: s.cityHe || '', dir: 'rtl' }), country: input({ value: s.country || '' }),
    startDate: input({ type: 'date', value: s.startDate }), endDate: input({ type: 'date', value: s.endDate }),
    timezone: input({ value: s.timezone, list: 'tzs' }),
    dayStart: input({ type: 'time', value: s.dayStart, step: 900 }), dayEnd: input({ type: 'time', value: s.dayEnd, step: 900 }),
    defaultDurationMinutes: sel(state.event.durations.map(d => [d, t('common.minutes', { n: d })]), s.defaultDurationMinutes),
    slotMinutes: sel([15, 20, 30, 60].map(d => [d, t('common.minutes', { n: d })]), s.slotMinutes),
    bufferMinutes: input({ type: 'number', min: 0, max: 60, value: s.bufferMinutes }),
    maxMeetingsPerDay: input({ type: 'number', min: 1, max: 50, value: s.maxMeetingsPerDay }),
    requestTtlHours: input({ type: 'number', min: 1, max: 720, value: s.requestTtlHours }),
    status: sel(['DRAFT', 'OPEN', 'LIVE', 'ENDED', 'ARCHIVED'].map(x => [x, t(`eventStatus.${x}`)]), s.status),
    requireApproval: h('input', { type: 'checkbox', checked: s.requireApproval }),
    registrationOpens: input({ type: 'date', value: s.registrationOpens || '' }),
    registrationCloses: input({ type: 'date', value: s.registrationCloses || '' }),
    pendingHoldsTime: h('input', { type: 'checkbox', checked: s.pendingHoldsTime }),
    slug: input({ value: s.slug, maxlength: 60, dir: 'ltr', pattern: '[a-z0-9][a-z0-9-]{2,59}' }),
    brandColor: input({ type: 'color', value: s.brandColor || '#1B6EC2', style: 'width:56px;height:40px;padding:2px' }),
    chatMode: sel(['CONNECTED', 'EVERYONE', 'OFF'].map(x => [x, t(`setup.chat.${x}`)]), s.chatMode || 'CONNECTED'),
  };
  let brandSet = !!s.brandColor;
  f.brandColor.addEventListener('input', () => { brandSet = true; brandPreview(); });
  const sample = h('div', { class: 'row wrap', style: 'gap:8px' });
  const brandPreview = () => {
    const c = brandSet ? f.brandColor.value : '#1B6EC2';
    clear(sample).append(h('span', { class: 'btn btn-sm', style: `background:${c};color:#fff;pointer-events:none` }, t('setup.brandSample')),
      h('span', { class: 'chip', style: `color:${c};border-color:${c}` }, t('nav.discover')));
  };
  brandPreview();
  const resetBrand = h('button', { type: 'button', class: 'btn btn-ghost btn-sm', onclick: () => { brandSet = false; f.brandColor.value = '#1B6EC2'; brandPreview(); } }, t('setup.brandReset'));
  const eventLogo = logoEditor({ name: s.name, logoUrl: s.logoUrl, color: '#0B1D3A', initials: (s.name || '?').slice(0, 2).toUpperCase() },
    dataUrl => api('UploadEventLogo', {}, { dataUrl }));
  const link = h('code', {}, s.signupLink);
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    try {
      const body = {};
      for (const [k, el] of Object.entries(f)) body[k] = el.type === 'checkbox' ? el.checked : el.value;
      ['defaultDurationMinutes', 'slotMinutes', 'bufferMinutes', 'maxMeetingsPerDay', 'requestTtlHours'].forEach(k => { body[k] = Number(body[k]); });
      body.brandColor = brandSet ? f.brandColor.value : '';
      const r = await api('SaveEventSettings', {}, body);
      link.textContent = r.signupLink;
      toast(t('profile.saved'), 'ok');
    } catch (err) { showError(err); }
    save.disabled = false;
  } }, icon('check', 16), t('common.save'));
  clear(panel).append(
    h('datalist', { id: 'tzs' }, ['Asia/Jerusalem', 'Europe/London', 'Europe/Berlin', 'Europe/Paris', 'America/New_York', 'Asia/Dubai', 'Asia/Singapore'].map(z => h('option', { value: z }))),
    h('div', { class: 'grid cols-2', style: 'align-items:start' },
      h('section', { class: 'card card-pad sec' }, h('h3', {}, t('setup.registration')),
        h('div', { class: 'linkbox' }, icon('link', 14), link,
          h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.copy'), 'aria-label': t('common.copy'), onclick: () => copyText(link.textContent, t('events.linkCopied')) }, icon('copy', 15))),
        h('div', { class: 'form-grid' }, fld(t('setup.f.status'), f.status, t('setup.statusHint')), fld(t('setup.f.slug'), f.slug),
          fld(t('setup.f.registrationOpens'), f.registrationOpens, t('setup.registrationOpensHint')),
          fld(t('setup.f.registrationCloses'), f.registrationCloses, t('setup.registrationClosesHint'))),
        h('p', { class: `small ${s.registrationState === 'OPEN' ? 'muted' : ''}`, style: s.registrationState === 'OPEN' ? '' : 'color:var(--warning)' },
          t(`setup.registrationState.${s.registrationState || 'OPEN'}`)),
        h('label', { class: 'row', style: 'gap:8px;cursor:pointer' }, f.requireApproval, t('setup.f.requireApproval')),
        h('h3', {}, t('setup.basics')),
        h('div', { class: 'form-grid' }, fld(t('setup.f.name'), f.name), fld(t('setup.f.nameHe'), f.nameHe),
          h('div', { class: 'full' }, fld(t('setup.f.description'), f.description)), h('div', { class: 'full' }, fld(t('setup.f.descriptionHe'), f.descriptionHe)),
          fld(t('setup.f.venue'), f.venue), fld(t('setup.f.venueHe'), f.venueHe), fld(t('setup.f.city'), f.city), fld(t('setup.f.cityHe'), f.cityHe),
          fld(t('setup.f.country'), f.country))),
      h('section', { class: 'card card-pad sec' }, h('h3', {}, t('setup.dates')),
        h('div', { class: 'form-grid' }, fld(t('setup.f.startDate'), f.startDate), fld(t('setup.f.endDate'), f.endDate),
          fld(t('setup.f.dayStart'), f.dayStart), fld(t('setup.f.dayEnd'), f.dayEnd), h('div', { class: 'full' }, fld(t('setup.f.timezone'), f.timezone))),
        h('h3', {}, t('setup.meetings')),
        h('div', { class: 'form-grid' }, fld(t('setup.f.defaultDuration'), f.defaultDurationMinutes), fld(t('setup.f.slot'), f.slotMinutes),
          fld(t('setup.f.buffer'), f.bufferMinutes, t('setup.bufferHint')), fld(t('setup.f.maxPerDay'), f.maxMeetingsPerDay),
          fld(t('setup.f.ttl'), f.requestTtlHours, t('setup.ttlHint'))),
        h('label', { class: 'row', style: 'gap:8px;cursor:pointer;align-items:flex-start' }, f.pendingHoldsTime,
          h('span', {}, t('setup.f.pendingHolds'), h('span', { class: 'hint small muted', style: 'display:block' }, t('setup.pendingHoldsHint')))),
        fld(t('setup.f.chatMode'), f.chatMode, t('setup.chatHint')),
        h('h3', {}, t('setup.branding')),
        h('p', { class: 'small muted' }, t('setup.brandingHint')),
        eventLogo,
        h('div', { class: 'row wrap', style: 'gap:10px' }, h('label', { class: 'field' }, h('span', {}, t('setup.f.brandColor')), f.brandColor), sample, resetBrand),
        h('p', { class: 'small muted' }, t('setup.counts', { people: s.participants, meetings: s.meetings })))),
    h('div', { class: 'sticky-save' }, save));
}

// ---------------------------------------------------------------- sectors
async function sectors() {
  const list = await api('GetSectors');
  const rows = h('div', { class: 'rows' });
  const row = c => {
    const color = input({ type: 'color', value: c?.color || '#1B6EC2', 'aria-label': t('setup.f.color') });
    const en = input({ value: c?.nameEn || '', placeholder: t('setup.f.nameEn'), maxlength: 60 });
    const he = input({ value: c?.nameHe || '', placeholder: t('setup.f.nameHeShort'), maxlength: 60, dir: 'rtl', class: 'input he' });
    const el = h('div', { class: 'erow sector' }, color, en, he, h('span', { class: 'small muted cnt' }, c ? t('setup.peopleCount', { n: c.people }) : ''),
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-primary btn-sm', onclick: async () => {
          try {
            const body = { nameEn: en.value, nameHe: he.value, color: color.value };
            if (c) await api('UpdateSector', { id: c.id }, body); else await api('AddSector', {}, body);
            toast(t('profile.saved'), 'ok'); sectors();
          } catch (err) { showError(err); }
        } }, t('common.save')),
        c ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
          const ok = await confirmDialog({ title: t('setup.deleteSector', { name: c.nameEn }), text: t('setup.deleteSectorText', { n: c.people }), confirmLabel: t('common.delete'), danger: true });
          if (!ok.ok) return;
          try { await api('DeleteSector', { id: c.id }); sectors(); } catch (err) { showError(err); }
        } }, icon('trash', 15)) : null));
    return el;
  };
  list.forEach(c => rows.append(row(c)));
  clear(panel).append(h('section', { class: 'card card-pad sec' },
    h('p', { class: 'muted small' }, t('setup.sectorsHelp')), rows,
    h('div', {}, h('button', { class: 'btn btn-outline', onclick: () => { rows.append(row(null)); rows.lastChild.querySelector('input:not([type=color])').focus(); } }, icon('plus', 15), t('setup.addSector')))));
}

// ---------------------------------------------------------------- participation packages (billing without payments)
// e.g. "Basic" (10 requests), "Premium" (unlimited, 12 meetings/day), "Sponsor" (shown first in Discover).
async function packages() {
  const list = await api('GetEventPackages');
  const rows = h('div', { class: 'rows' });
  const num = v => (v === '' || v == null ? null : Number(v));
  const row = x => {
    const color = input({ type: 'color', value: x?.color || '#1B6EC2', 'aria-label': t('setup.f.color') });
    const name = input({ value: x?.name || '', placeholder: t('packages.name'), maxlength: 60, 'aria-label': t('packages.name') });
    const nameHe = input({ value: x?.nameHe || '', placeholder: t('setup.f.nameHeShort'), maxlength: 60, dir: 'rtl', 'aria-label': t('setup.f.nameHeShort') });
    const reqs = input({ type: 'number', min: 0, max: 10000, value: x?.maxRequests ?? '', placeholder: '∞', 'aria-label': t('packages.maxRequests') });
    const perDay = input({ type: 'number', min: 1, max: 50, value: x?.maxMeetingsPerDay ?? '', placeholder: t('packages.eventDefault'), 'aria-label': t('packages.perDay') });
    const price = input({ value: x?.priceLabel || '', placeholder: '€ 490', maxlength: 40, 'aria-label': t('packages.price') });
    const sponsored = h('input', { type: 'checkbox', checked: !!x?.sponsored });
    return h('div', { class: 'erow pkg' }, color, name, nameHe, reqs, perDay, price,
      h('label', { class: 'row small', style: 'gap:6px;cursor:pointer' }, sponsored, t('packages.sponsored')),
      h('div', { class: 'acts' },
        x ? h('span', { class: 'small muted' }, t('setup.peopleCount', { n: x.people })) : null,
        h('button', { class: 'btn btn-primary btn-sm', onclick: async () => {
          try {
            const body = { name: name.value, nameHe: nameHe.value, maxRequests: num(reqs.value), maxMeetingsPerDay: num(perDay.value),
              sponsored: sponsored.checked, priceLabel: price.value, color: color.value };
            if (x) await api('UpdatePackage', { id: x.id }, body); else await api('AddPackage', {}, body);
            toast(t('profile.saved'), 'ok'); packages();
          } catch (err) { showError(err); }
        } }, t('common.save')),
        x ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
          const ok = await confirmDialog({ title: t('packages.delete', { name: x.name }), text: t('packages.deleteText', { n: x.people }), confirmLabel: t('common.delete'), danger: true });
          if (!ok.ok) return;
          try { await api('DeletePackage', { id: x.id }); packages(); } catch (err) { showError(err); }
        } }, icon('trash', 15)) : null));
  };
  list.forEach(x => rows.append(row(x)));
  clear(panel).append(h('section', { class: 'card card-pad sec' },
    h('p', { class: 'muted small' }, t('packages.help')),
    h('div', { class: 'pkg-table' },
      h('div', { class: 'erow pkg head' }, ...['', 'packages.name', 'setup.f.nameHeShort', 'packages.maxRequests', 'packages.perDay', 'packages.price', '', '']
        .map(k => h('span', { class: 'small muted' }, k ? t(k) : ''))),
      rows),
    h('div', {}, h('button', { class: 'btn btn-outline', onclick: () => { rows.append(row(null)); rows.lastChild.querySelector('input:not([type=color])').focus(); } }, icon('plus', 15), t('packages.add'))),
    h('p', { class: 'small muted' }, t('packages.assignHint'))));
}

// ---------------------------------------------------------------- tables
async function tables() {
  const list = await api('GetTables');
  const rows = h('div', { class: 'rows' });
  const row = r => {
    const code = input({ value: r?.code || '', placeholder: 'T01', maxlength: 20 });
    const zone = input({ value: r?.zone || 'B2B Lounge', maxlength: 60 });
    const cap = input({ type: 'number', min: 2, max: 30, value: r?.capacity || 4, 'aria-label': t('setup.f.capacity') });
    const type = sel(['TABLE', 'ROOM', 'VIP'].map(x => [x, t(`resource.${x}`)]), r?.type || 'TABLE');
    return h('div', { class: 'erow table' }, code, zone, cap, type,
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-primary btn-sm', onclick: async () => {
          try {
            const body = { code: code.value, zone: zone.value, capacity: Number(cap.value), type: type.value };
            if (r) await api('UpdateTable', { id: r.id }, body); else await api('AddTable', {}, body);
            toast(t('profile.saved'), 'ok'); tables();
          } catch (err) { showError(err); }
        } }, t('common.save')),
        r ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
          try { await api('DeleteTable', { id: r.id }); tables(); } catch (err) { showError(err); }
        } }, icon('trash', 15)) : null));
  };
  list.forEach(r => rows.append(row(r)));
  clear(panel).append(h('section', { class: 'card card-pad sec' },
    h('div', { class: 'row wrap', style: 'justify-content:space-between' }, h('p', { class: 'muted small' }, t('setup.tablesHelp', { n: list.length })),
      h('div', { class: 'row wrap' },
        h('a', { class: 'btn btn-outline btn-sm', href: 'qr.html' }, icon('qr', 15), t('setup.printQr')),
        h('button', { class: 'btn btn-ghost btn-sm', onclick: () => { tab = 'venue'; history.replaceState(null, '', '#venue'); renderTabs(); show(); } }, icon('map', 15), t('setup.placeOnMap')))),
    h('div', { class: 'erow table', style: 'border:0;padding:0 10px;background:none' }, ...['code', 'zone', 'capacity', 'type'].map(k => h('span', { class: 'small muted' }, t(`setup.f.${k}`))), h('span')),
    rows,
    h('div', {}, h('button', { class: 'btn btn-outline', onclick: () => { rows.append(row(null)); rows.lastChild.querySelector('input').focus(); } }, icon('plus', 15), t('setup.addTable')))));
}

// ---------------------------------------------------------------- venue map (spec 9.3): upload a floor plan, place tables and booths
async function venue() {
  const v = await api('GetVenue');
  const pins = new Map(); // "TABLE:12" -> {x, y}
  v.tables.forEach(x => { if (x.x != null) pins.set(`TABLE:${x.id}`, { x: x.x, y: x.y }); });
  v.booths.forEach(x => { if (x.x != null) pins.set(`BOOTH:${x.id}`, { x: x.x, y: x.y }); });
  const items = [...v.tables.map(x => ({ key: `TABLE:${x.id}`, kind: 'TABLE', id: x.id, label: x.code, sub: x.zone })),
    ...v.booths.map(x => ({ key: `BOOTH:${x.id}`, kind: 'BOOTH', id: x.id, label: x.booth, sub: x.name }))];
  const changed = new Set();
  let selected = items.find(i => !pins.has(i.key))?.key || null;

  const fileIn = h('input', { type: 'file', accept: 'image/png,image/jpeg,image/webp,image/svg+xml', hidden: true, onchange: async e => {
    const file = e.target.files[0];
    if (!file) return;
    if (file.size > 3 * 1024 * 1024) { toast(t('setup.mapTooLarge'), 'error'); return; }
    const dataUrl = await new Promise(res => { const r = new FileReader(); r.onload = () => res(r.result); r.readAsDataURL(file); });
    try { await api('UploadVenueMap', {}, { dataUrl }); toast(t('setup.mapSaved'), 'ok'); venue(); } catch (err) { showError(err); }
  } });
  const stage = h('div', { class: 'map-stage editing' });
  const listEl = h('div', { class: 'pin-list' });
  const hint = h('p', { class: 'small muted' });
  const save = h('button', { class: 'btn btn-primary', disabled: true, onclick: async () => {
    save.disabled = true;
    try {
      await api('SaveVenuePins', {}, [...changed].map(k => { const [kind, id] = k.split(':'); const p = pins.get(k); return { kind, id: Number(id), x: p ? p.x : null, y: p ? p.y : null }; }));
      changed.clear(); toast(t('setup.pinsSaved'), 'ok');
    } catch (err) { showError(err); save.disabled = false; }
  } }, icon('check', 16), t('setup.savePins'));

  function draw() {
    const item = items.find(i => i.key === selected);
    hint.textContent = item ? t('setup.clickToPlace', { label: item.label }) : t('setup.pickToPlace');
    stage.querySelectorAll('.map-dot, .map-label').forEach(x => x.remove());
    for (const it of items) {
      const p = pins.get(it.key);
      if (!p) continue;
      stage.append(h('span', { class: `map-dot ${it.kind === 'TABLE' ? 'table' : 'booth'}${it.key === selected ? ' hit' : ''}`, style: `left:${p.x}%;top:${p.y}%`, title: `${it.label} · ${it.sub}` }),
        h('span', { class: 'map-label', style: `left:${p.x}%;top:${p.y}%` }, it.label));
    }
    clear(listEl).append(...items.map(it => h('div', { class: `pin-item${it.key === selected ? ' on' : ''}` },
      h('button', { type: 'button', class: 'pick', onclick: () => { selected = it.key; draw(); } },
        h('i', { class: `map-dot static ${it.kind === 'TABLE' ? 'table' : 'booth'}` }), h('b', {}, it.label), h('span', { class: 'small muted ellipsis' }, it.sub),
        pins.has(it.key) ? icon('check', 13) : null),
      pins.has(it.key) ? h('button', { type: 'button', class: 'btn btn-ghost btn-sm btn-icon', title: t('setup.removePin'), 'aria-label': t('setup.removePin'),
        onclick: () => { pins.delete(it.key); changed.add(it.key); save.disabled = false; draw(); } }, icon('x', 13)) : null)));
  }
  stage.addEventListener('click', e => {
    if (!selected) return;
    const img = stage.querySelector('img');
    const rect = img.getBoundingClientRect();
    const x = Math.round(((e.clientX - rect.left) / rect.width) * 10000) / 100;
    const y = Math.round(((e.clientY - rect.top) / rect.height) * 10000) / 100;
    if (x < 0 || x > 100 || y < 0 || y > 100) return;
    pins.set(selected, { x, y });
    changed.add(selected);
    save.disabled = false;
    const i = items.findIndex(it => it.key === selected);
    selected = items.slice(i + 1).find(it => !pins.has(it.key))?.key || selected;
    draw();
  });

  const upload = h('button', { class: 'btn btn-outline', onclick: () => fileIn.click() }, icon('upload', 15), t(v.mapUrl ? 'setup.replaceMap' : 'setup.uploadMap'));
  const remove = v.mapUrl ? h('button', { class: 'btn btn-ghost', onclick: async () => {
    const ok = await confirmDialog({ title: t('setup.removeMap'), confirmLabel: t('common.delete'), danger: true });
    if (!ok.ok) return;
    try { await api('RemoveVenueMap'); venue(); } catch (err) { showError(err); }
  } }, icon('trash', 15), t('setup.removeMap')) : null;
  if (!v.mapUrl) {
    clear(panel).append(h('section', { class: 'card card-pad sec' }, h('p', { class: 'muted' }, t('setup.mapHelp')), h('div', {}, upload), fileIn));
    return;
  }
  stage.append(h('img', { src: v.mapUrl, alt: t('map.venue'), draggable: 'false' }));
  clear(panel).append(h('section', { class: 'card card-pad sec' },
    h('div', { class: 'row wrap', style: 'justify-content:space-between' }, h('p', { class: 'muted small', style: 'max-width:640px' }, t('setup.mapHelp')),
      h('div', { class: 'row wrap' }, upload, remove, save)), fileIn,
    hint,
    h('div', { class: 'venue-edit' }, h('div', { class: 'map-scroll' }, stage), listEl)));
  draw();
}

// ---------------------------------------------------------------- people
const ALL_TYPES = ['EXHIBITOR', 'BUYER', 'VISITOR', 'INVESTOR', 'ORGANIZER', 'COORDINATOR'];

// one page at a time, filtered on the server: works the same for 50 or 5,000 people
const PEOPLE_PAGE = 50;
const peopleState = { page: 0, q: '', type: '', approval: '' };
let stopPeople = () => {};

async function people() {
  stopPeople();
  const q = input({ placeholder: t('setup.searchPeople'), type: 'search', value: peopleState.q, 'aria-label': t('setup.searchPeople') });
  const typeF = sel([['', `${t('discover.type')}: ${t('common.all')}`], ...ALL_TYPES.map(x => [x, t(`type.${x}`)])], peopleState.type);
  const statusF = sel([['', `${t('admin.status')}: ${t('common.all')}`], ...['PENDING', 'APPROVED', 'REJECTED'].map(x => [x, t(`approval.status.${x}`)])], peopleState.approval);
  typeF.setAttribute('aria-label', t('discover.type'));
  statusF.setAttribute('aria-label', t('admin.status'));
  const out = h('div', { class: 'people' });
  const count = h('span', { class: 'muted small' });
  const status = h('p', { class: 'small muted', role: 'status', hidden: true });
  const pager = h('div', { class: 'row', style: 'justify-content:center;gap:8px;margin-top:12px' });
  let timer;
  let request;
  stopPeople = () => {
    clearTimeout(timer);
    request?.abort();
  };
  const loading = () => {
    status.hidden = false;
    status.textContent = t('common.loading');
    clear(pager);
  };
  const load = async () => {
    if (!out.isConnected) return;
    stopPeople();
    const current = request = new AbortController();
    const { page, q, type, approval } = peopleState;
    loading();
    markExpo('people-load-start');
    try {
      const r = await readApi('GetPeople', { page, size: PEOPLE_PAGE, q, type, approval }, current.signal);
      if (current.signal.aborted) return;
      status.hidden = true;
      count.textContent = t(r.total === 1 ? 'setup.peopleCount1' : 'setup.peopleCount', { n: r.total });
      clear(out).append(...r.items.map(personRow));
      const pages = Math.max(1, Math.ceil(r.total / PEOPLE_PAGE));
      if (pages > 1) {
        pager.append(
          h('button', { class: 'btn btn-ghost btn-sm', disabled: page === 0, onclick: () => { peopleState.page = page - 1; load(); } }, t('common.previous')),
          h('span', { class: 'small' }, t('audit.pageOf', { n: page + 1, total: pages })),
          h('button', { class: 'btn btn-ghost btn-sm', disabled: !r.hasMore, onclick: () => { peopleState.page = page + 1; load(); } }, t('common.next')));
      }
      markExpo('people-ready');
    } catch (err) {
      if (current.signal.aborted) return;
      clear(status).append(err.message, ' ',
        h('button', { type: 'button', class: 'btn btn-outline btn-sm', onclick: load }, t('common.retry')));
    }
  };
  q.addEventListener('input', () => {
    stopPeople();
    peopleState.q = q.value.trim();
    peopleState.page = 0;
    loading();
    timer = setTimeout(load, 250);
  });
  typeF.addEventListener('change', () => { peopleState.type = typeF.value; peopleState.page = 0; load(); });
  statusF.addEventListener('change', () => { peopleState.approval = statusF.value; peopleState.page = 0; load(); });
  clear(panel).append(
    h('div', { class: 'toolbar' }, h('div', { class: 'search' }, icon('search', 16), q), typeF, statusF,
      h('button', { class: 'btn btn-primary', onclick: () => memberPicker(load) }, icon('plus', 15), t('setup.addPerson')),
      h('button', { class: 'btn btn-outline', onclick: importDialog }, icon('upload', 15), t('setup.import')),
      h('button', { type: 'button', class: 'btn btn-ghost', onclick: () => download('ExportParticipants') }, icon('download', 15), t('admin.exportPeople'))),
    status, count, out, pager);
  await load();
}

function personRow(r) {
  const p = r.person;
  return h('div', { class: 'prow' },
    h('div', { class: 'person' }, avatarEl(p, 'sm'), h('div', { class: 'who' }, h('b', {}, p.fullName), h('span', {}, [p.title, p.organization.name].filter(Boolean).join(' · ')))),
    h('div', { class: 'meta' },
      h('span', { class: 'chip' }, t(`type.${p.type}`)),
      h('span', { class: `chip appr-${r.approval}` }, t(`approval.status.${r.approval}`)),
      // which package, and whether they bought it themselves (with the date) or the organizer gave it
      r.packageName ? h('span', { class: `chip${r.packageBoughtAt ? ' pkg-bought' : ''}`,
        title: r.packageBoughtAt ? t('setup.pkgBoughtTitle', { date: r.packageBoughtAt.replace('T', ' ') }) : t('setup.pkgGiven') },
        icon(r.packageBoughtAt ? 'check' : 'star', 12),
        [r.packageName, r.packagePrice].filter(Boolean).join(' · '), ' · ',
        r.packageBoughtAt ? t('setup.pkgBought', { date: fmtDay(r.packageBoughtAt.slice(0, 10), { day: 'numeric', month: 'short' }) }) : t('setup.pkgGivenShort'))
        : h('span', { class: 'chip muted' }, t('setup.noPackage')),
      r.email ? h('span', { class: 'chip small ellipsis', style: 'max-width:220px' }, icon('mail', 12), r.email) : null,
      r.demo ? h('span', { class: 'chip' }, t('setup.demoPerson')) : r.claimed ? h('span', { class: 'chip' }, icon('check', 12), t('setup.hasAccount'))
        : r.inviteLink ? h('button', { class: 'chip', style: 'cursor:pointer', onclick: () => copyText(r.inviteLink, t('setup.inviteCopied')) }, icon('link', 12), t('setup.copyInvite')) : null,
      r.arrivedAt ? h('span', { class: 'chip chip-ok' }, icon('check', 12), t('arrivals.at', { time: arrivalTime(r.arrivedAt) })) : null,
      r.meetings ? h('span', { class: 'muted small' }, t('setup.meetingsCount', { n: r.meetings })) : null),
    h('div', { class: 'acts' },
      !r.claimed && !r.demo && r.email ? h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('setup.emailInvite'), 'aria-label': t('setup.emailInvite'), onclick: async () => {
        try { await api('InvitePerson', { id: p.id }, { send: true }); toast(t('setup.inviteSent', { email: r.email }), 'ok'); people(); } catch (err) { showError(err); }
      } }, icon('mail', 15)) : null,
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.edit'), 'aria-label': t('common.edit'), onclick: () => personDialog(r) }, icon('edit', 15)),
      h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: async () => {
        const ok = await confirmDialog({ title: t('setup.removePerson', { name: p.fullName }), text: t('setup.removePersonText'), confirmLabel: t('common.delete'), danger: true });
        if (!ok.ok) return;
        try { await api('DeletePerson', { id: p.id }); toast(t('setup.removed')); people(); } catch (err) { showError(err); }
      } }, icon('trash', 15))));
}

function picks(selected) {
  const box = h('div', { class: 'picks' }, state.event.categories.map(c => h('button', {
    type: 'button', class: 'chip cat pick', style: `--c:${c.color}`, 'aria-pressed': String(selected.includes(c.id)), 'data-id': c.id,
    onclick: e => { const b = e.currentTarget; b.setAttribute('aria-pressed', b.getAttribute('aria-pressed') === 'true' ? 'false' : 'true'); },
  }, c.name)));
  box.values = () => [...box.querySelectorAll('[aria-pressed="true"]')].map(b => Number(b.dataset.id));
  return box;
}

function memberPicker(refreshPeople) {
  const selected = new Map();
  let page = 0;
  let request;
  let failedPage = 0;
  let timer;
  let saving = false;
  const stopSearch = () => {
    clearTimeout(timer);
    request?.abort();
  };
  const d = modal({ title: t('setup.addPerson'), onClose: stopSearch });
  const search = input({ type: 'search', placeholder: t('setup.memberSearch'), 'aria-label': t('setup.memberSearch') });
  const options = h('div', { class: 'member-options', role: 'group', 'aria-label': t('setup.memberOptions') });
  const selection = h('div', { class: 'row wrap member-selection', 'aria-label': t('setup.memberSelected'), role: 'group' });
  const searchStatus = h('p', { class: 'small muted', role: 'status' });
  const feedback = h('div', { role: 'status' });
  const more = h('button', { type: 'button', class: 'btn btn-ghost btn-sm', hidden: true, onclick: () => load(page + 1) }, t('common.more'));
  const retry = h('button', { type: 'button', class: 'btn btn-outline btn-sm', hidden: true, onclick: () => load(failedPage) }, t('common.retry'));
  const add = h('button', { type: 'button', class: 'btn btn-primary', disabled: true, onclick: submit }, t('setup.memberAddSelected'));
  const picker = h('fieldset', { class: 'member-picker' },
    h('details', { open: true },
      h('summary', { tabindex: 0 }, t('setup.memberOptions')),
      h('div', { class: 'stack member-picker-body' }, search, options, searchStatus, more, retry)),
    selection);
  d.body.append(picker, feedback);
  d.setFooter(h('button', { type: 'button', class: 'btn btn-ghost', onclick: d.close }, t('common.cancel')), add);
  setTimeout(() => { if (d.el.isConnected) search.focus(); }, 0);

  function memberName(member) {
    return member.name || member.maskedEmail;
  }

  function renderSelection() {
    clear(selection).append(...[...selected.values()].map(member => h('button', {
      type: 'button', class: 'chip', 'aria-label': t('setup.memberRemove', { name: memberName(member) }),
      onclick: () => {
        selected.delete(member.accountId);
        const checkbox = options.querySelector(`input[value="${member.accountId}"]`);
        if (checkbox) checkbox.checked = false;
        search.focus();
        renderSelection();
      },
    }, h('bdi', {}, memberName(member)), icon('x', 13))));
    add.disabled = saving || selected.size === 0;
  }

  function option(member) {
    const box = h('input', { type: 'checkbox', value: member.accountId, checked: selected.has(member.accountId) });
    box.addEventListener('change', () => {
      if (box.checked) selected.set(member.accountId, member);
      else selected.delete(member.accountId);
      renderSelection();
    });
    return h('label', { class: 'member-option' }, box, h('span', {},
      h('bdi', {}, memberName(member)), member.name ? h('bdi', { class: 'small muted' }, member.maskedEmail) : null));
  }

  async function load(nextPage) {
    stopSearch();
    const current = request = new AbortController();
    const query = search.value.trim();
    if (nextPage === 0) clear(options);
    more.hidden = true;
    retry.hidden = true;
    searchStatus.textContent = t('common.loading');
    markExpo('member-search-start');
    try {
      const result = await readApi('SearchEventMembers', { q: query, page: nextPage }, current.signal);
      if (current.signal.aborted) return;
      page = result.page;
      options.append(...result.items.map(option));
      searchStatus.textContent = page === 0 && !result.items.length
        ? t(query ? 'setup.memberEmpty' : 'setup.memberNoneAvailable') : '';
      more.hidden = !result.hasMore;
      markExpo('member-search-ready');
    } catch (error) {
      if (current.signal.aborted) return;
      failedPage = nextPage;
      searchStatus.textContent = error.message;
      retry.hidden = false;
    }
  }

  async function submit() {
    if (saving || selected.size === 0) return;
    saving = true;
    picker.disabled = true;
    add.disabled = true;
    feedback.textContent = t('setup.memberAdding');
    const submitted = new Map(selected);
    markExpo('member-save-start');
    try {
      const result = await api('AddEventMembers', {}, { accountIds: [...submitted.keys()] });
      clear(feedback);
      const added = t('setup.memberAdded', { n: result.added.length });
      refreshPeople();
      if (!d.el.isConnected || !result.skipped.length) {
        if (d.el.isConnected) d.close();
        toast(result.skipped.length ? t('setup.memberResult', { added: result.added.length, skipped: result.skipped.length }) : added, 'ok');
        return;
      }
      selected.clear();
      feedback.append(h('p', {}, added), h('ul', { class: 'small' }, result.skipped.map(item =>
        h('li', {}, t(`setup.memberSkip.${item.reason}`, { name: memberName(submitted.get(item.accountId)) })))));
      load(0);
    } catch (error) {
      if (d.el.isConnected) clear(feedback).append(h('div', { class: 'alert error' }, error.message));
      else showError(error);
    } finally {
      saving = false;
      picker.disabled = false;
      if (d.el.isConnected) renderSelection();
    }
  }

  search.addEventListener('input', () => {
    stopSearch();
    clear(options);
    more.hidden = true;
    retry.hidden = true;
    searchStatus.textContent = t('common.loading');
    timer = setTimeout(() => load(0), 200);
  });
  load(0);
}

async function personDialog(r) {
  const p = r.person;
  let pkgs = [];
  try { pkgs = await api('GetEventPackages'); } catch { /* packages are optional */ }
  const d = modal({ title: p.fullName, wide: true });
  const f = {
    fullName: input({ value: p?.fullName || '', maxlength: 120 }),
    email: input({ type: 'email', value: r?.email || '', maxlength: 254 }),
    type: sel(ALL_TYPES.map(x => [x, t(`type.${x}`)]), p?.type || 'VISITOR'),
    title: input({ value: p?.title || '', maxlength: 120 }),
    company: input({ value: p?.organization.name || '', maxlength: 120 }),
    country: input({ value: p?.country || '', maxlength: 80 }),
    linkedinUsername: input({ value: p?.linkedinUsername || '', maxlength: 200, dir: 'ltr' }),
    booth: input({ value: p?.organization.booth || '', maxlength: 20 }),
    languages: input({ value: (p?.languages || ['English']).join(', '), maxlength: 200 }),
    businessNeed: h('textarea', { class: 'input', rows: 2, maxlength: 1000 }, p?.businessNeed || ''),
    approval: sel(['APPROVED', 'PENDING', 'REJECTED'].map(x => [x, t(`approval.status.${x}`)]), r?.approval || 'APPROVED'),
  };
  const pkg = sel([['', t('packages.none')], ...pkgs.map(x => [x.id, x.name])], r?.packageId || '');
  const interests = picks((p?.interests || []).map(c => c.id));
  const companyAdmin = h('input', { type: 'checkbox', checked: !!p?.companyAdmin });
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.append(h('div', { class: 'form-grid' },
    fld(t('register.fullName'), f.fullName), fld(t('auth.email'), f.email), fld(t('setup.f.role'), f.type), fld(t('register.jobTitle'), f.title),
    fld(t('register.companyName'), f.company), fld(t('register.country'), f.country), fld(t('register.linkedin'), f.linkedinUsername), fld(t('setup.f.booth'), f.booth),
    fld(t('register.languages'), f.languages), fld(t('setup.f.approval'), f.approval),
    pkgs.length ? fld(t('packages.package'), pkg) : null,
    h('div', { class: 'full' }, fld(t('register.businessNeed'), f.businessNeed)),
    h('div', { class: 'full field' }, h('span', {}, t('register.interests')), interests),
    h('label', { class: 'row full', style: 'gap:8px;cursor:pointer' }, companyAdmin, t('setup.companyAdmin'))), err);
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    const body = Object.fromEntries(Object.entries(f).map(([k, el]) => [k, el.value]));
    body.interestIds = interests.values();
    body.companyAdmin = companyAdmin.checked;
    if (pkgs.length) body.packageId = pkg.value ? Number(pkg.value) : 0;
    try {
      await api('UpdatePerson', { id: p.id }, body);
      d.close(); toast(t('profile.saved'), 'ok'); people();
    } catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, t('common.save'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

function importDialog() {
  const d = modal({ title: t('setup.import'), subtitle: t('setup.importHelp'), wide: true });
  const ta = h('textarea', { class: 'input', rows: 8, dir: 'ltr', style: 'font-family:ui-monospace,Consolas,monospace;font-size:12.5px',
    placeholder: 'name,email,company,type,title,country,linkedin,booth,sectors\nDana Levi,dana@acme.com,Acme Foods,buyer,Head of Procurement,Israel,dana-levi,,Food & Beverage; Packaging' });
  const file = h('input', { type: 'file', accept: '.csv,text/csv,text/plain', onchange: async e => { const fl = e.target.files[0]; if (fl) ta.value = await fl.text(); } });
  const send = h('input', { type: 'checkbox' });
  const result = h('div', {});
  d.body.append(h('div', { class: 'stack', style: 'gap:10px' }, file, ta,
    h('label', { class: 'row', style: 'gap:8px;cursor:pointer' }, send, t('setup.sendInvites')), result));
  const go = h('button', { class: 'btn btn-primary', onclick: async () => {
    go.disabled = true;
    try {
      const r = await api('ImportParticipants', {}, { csv: ta.value, sendInvites: send.checked });
      clear(result).append(h('div', { class: `alert ${r.errors.length ? 'warn' : 'info'}` },
        t('setup.importResult', { created: r.created, updated: r.updated, skipped: r.skipped }),
        r.errors.length ? h('ul', { style: 'margin:6px 0 0;padding-inline-start:18px' }, r.errors.map(e => h('li', {}, t('setup.importLine', { line: e.line, message: e.message })))) : null));
      people();
    } catch (ex) { showError(ex); }
    go.disabled = false;
  } }, icon('upload', 15), t('setup.importGo'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.close')), go);
}

// ---------------------------------------------------------------- arrivals
// The entrance / registration desk: find a person and mark that they physically arrived (or undo a mistake).
// Only approved attendees are expected. Several desks can work at once: the counts refresh every 20 seconds,
// and marking someone another desk already marked keeps the first time.
const ATTENDEE_TYPES = ALL_TYPES.filter(x => x !== 'ORGANIZER' && x !== 'COORDINATOR');
const arrState = { page: 0, q: '', type: '', state: 'NOT_ARRIVED' };
let arrTimer = null;

/** "09:12" today, "Sun 29 Nov 09:12" on another day (event time). */
function arrivalTime(local) {
  const day = local.slice(0, 10);
  const time = local.slice(11, 16);
  return day === eventNow(state.event.timezone).day ? time : `${fmtDay(day)} ${time}`;
}

async function arrivals() {
  const q = input({ placeholder: t('setup.searchPeople'), type: 'search', value: arrState.q, 'aria-label': t('setup.searchPeople') });
  const typeF = sel([['', `${t('discover.type')}: ${t('common.all')}`], ...ATTENDEE_TYPES.map(x => [x, t(`type.${x}`)])], arrState.type);
  const stateF = sel(['NOT_ARRIVED', 'ARRIVED', 'ALL'].map(x => [x, t(`arrivals.state.${x}`)]), arrState.state);
  typeF.setAttribute('aria-label', t('discover.type'));
  stateF.setAttribute('aria-label', t('arrivals.show'));
  const stats = h('div', {});
  const out = h('div', { class: 'people' });
  const count = h('span', { class: 'muted small' });
  const pager = h('div', { class: 'row', style: 'justify-content:center;gap:8px;margin-top:12px' });
  let items = [];

  const drawStats = s => {
    const pct = s.expected ? Math.round(100 * s.arrived / s.expected) : 0;
    clear(stats).append(
      h('div', { class: 'kpi-grid' },
        h('div', { class: 'card stat hl' }, h('b', {}, h('bdi', { dir: 'ltr' }, `${s.arrived} / ${s.expected}`)), h('span', {}, t('arrivals.arrived')),
          h('small', {}, t('arrivals.pctOfExpected', { pct }))),
        h('div', { class: 'card stat' }, h('b', {}, String(s.expected - s.arrived)), h('span', {}, t('arrivals.state.NOT_ARRIVED'))),
        h('div', { class: 'card stat' }, h('b', {}, String(s.arrivedToday)), h('span', {}, t('arrivals.today'))),
        h('div', { class: `card stat${s.pending ? ' warn' : ''}` }, h('b', {}, String(s.pending)), h('span', {}, t('arrivals.pending')),
          h('small', {}, t('arrivals.pendingHint')))),
      h('div', { class: 'arr-bar', role: 'progressbar', 'aria-valuemin': '0', 'aria-valuemax': String(s.expected), 'aria-valuenow': String(s.arrived),
        'aria-label': t('arrivals.arrived') }, h('i', { style: `width:${pct}%` })),
      h('div', { class: 'meta row wrap', style: 'gap:6px;margin:10px 0 14px' }, s.byType.map(x =>
        h('span', { class: 'chip' }, t(`type.${x.type}`), ' ', h('b', { dir: 'ltr' }, `${x.arrived}/${x.expected}`)))));
  };

  const load = async () => {
    const s = arrState;
    try {
      const r = await api('GetArrivals', { page: s.page, size: PEOPLE_PAGE, q: s.q, type: s.type, state: s.state });
      items = r.items;
      drawStats(r.stats);
      count.textContent = t(r.total === 1 ? 'setup.peopleCount1' : 'setup.peopleCount', { n: r.total });
      clear(out).append(...(items.length ? items.map(row) : [h('div', { class: 'empty' }, t('arrivals.empty'))]));
      const pages = Math.max(1, Math.ceil(r.total / PEOPLE_PAGE));
      clear(pager);
      if (pages > 1) {
        pager.append(
          h('button', { class: 'btn btn-ghost btn-sm', disabled: s.page === 0, onclick: () => { s.page--; load(); } }, t('common.previous')),
          h('span', { class: 'small' }, t('audit.pageOf', { n: s.page + 1, total: pages })),
          h('button', { class: 'btn btn-ghost btn-sm', disabled: !r.hasMore, onclick: () => { s.page++; load(); } }, t('common.next')));
      }
    } catch (err) { showError(err); }
  };

  // marks (POST: MarkArrived) or undoes (DELETE: UndoArrival) one arrival; the row stays in place (so a mistake can be undone right away)
  const act = async (r, method, rowEl) => {
    try {
      const res = await api(method === 'DELETE' ? 'UndoArrival' : 'MarkArrived', { id: r.person.id });
      const i = items.indexOf(r);
      if (i >= 0) items[i] = res.item;
      rowEl.replaceWith(row(res.item));
      drawStats(res.stats);
      const name = r.person.fullName;
      if (method === 'DELETE') toast(t('arrivals.undone', { name }));
      else if (res.item.markedBy && res.item.markedBy !== state.me.fullName && !r.arrivedAt) {
        toast(t('arrivals.already', { name, time: arrivalTime(res.item.arrivedAt), by: res.item.markedBy }));
      } else toast(t('arrivals.marked', { name }), 'ok');
      q.focus(); q.select();
    } catch (err) { showError(err); }
  };

  function row(r) {
    const p = r.person;
    const el = h('div', { class: `prow arow${r.arrivedAt ? ' arrived' : ''}` },
      h('div', { class: 'person' }, avatarEl(p, 'sm'), h('div', { class: 'who' }, h('b', {}, p.fullName), h('span', {}, [p.title, p.organization.name].filter(Boolean).join(' · ')))),
      h('div', { class: 'meta' },
        h('span', { class: 'chip' }, t(`type.${p.type}`)),
        p.organization.booth ? h('span', { class: 'chip' }, t('arrivals.booth', { booth: p.organization.booth })) : null,
        r.packageName ? h('span', { class: 'chip' }, icon('star', 12), r.packageName) : null),
      r.arrivedAt
        ? h('span', { class: 'chip chip-ok', title: r.markedBy ? t('arrivals.by', { name: r.markedBy }) : '' }, icon('check', 12),
          t('arrivals.at', { time: arrivalTime(r.arrivedAt) }), r.markedBy ? h('span', { class: 'muted small' }, ` · ${r.markedBy}`) : null)
        : h('span', { class: 'chip muted' }, t('arrivals.state.NOT_ARRIVED')),
      h('div', { class: 'acts' }, r.arrivedAt
        ? h('button', { class: 'btn btn-ghost btn-sm', onclick: () => act(r, 'DELETE', el) }, t('arrivals.undo'))
        : h('button', { class: 'btn btn-primary btn-sm', onclick: () => act(r, 'POST', el) }, icon('check', 14), t('arrivals.mark'))));
    return el;
  }

  let timer;
  const search = () => { clearTimeout(timer); arrState.q = q.value.trim(); arrState.page = 0; return load(); };
  q.addEventListener('input', () => { clearTimeout(timer); timer = setTimeout(search, 250); });
  // Enter: search now; if exactly one person is found and not marked yet, mark them
  q.addEventListener('keydown', async e => {
    if (e.key !== 'Enter') return;
    e.preventDefault();
    await search();
    const notYet = items.filter(x => !x.arrivedAt);
    if (items.length === 1 && notYet.length === 1) act(notYet[0], 'POST', out.firstElementChild);
  });
  typeF.addEventListener('change', () => { arrState.type = typeF.value; arrState.page = 0; load(); });
  stateF.addEventListener('change', () => { arrState.state = stateF.value; arrState.page = 0; load(); });

  clear(panel).append(
    stats,
    h('div', { class: 'toolbar' }, h('div', { class: 'search' }, icon('search', 16), q), stateF, typeF,
      h('button', { class: 'btn btn-outline', onclick: load }, t('arrivals.refresh')),
      h('button', { type: 'button', class: 'btn btn-ghost', onclick: () => download('ExportParticipants') }, icon('download', 15), t('admin.exportPeople'))),
    h('p', { class: 'muted small', style: 'margin:-4px 0 10px' }, t('arrivals.tip')),
    count, out, pager);
  await load();
  q.focus();
  // other desks: keep the counts current (the list itself only reloads when asked, so rows don't jump under the mouse)
  clearInterval(arrTimer);
  arrTimer = setInterval(async () => {
    if (tab !== 'arrivals' || document.visibilityState !== 'visible') return;
    try { drawStats((await api('GetArrivals', { size: 1, state: arrState.state })).stats); } catch { /* next time */ }
  }, 20000);
}

// ---------------------------------------------------------------- companies
const ORG_TYPES = ['MANUFACTURER', 'IMPORTER', 'DISTRIBUTOR', 'SERVICES', 'RETAILER', 'INVESTOR', 'ORGANIZER'];

async function companies() {
  const list = await api('GetEventCompanies');
  const q = input({ placeholder: t('setup.searchCompanies'), type: 'search' });
  const grid = h('div', { class: 'co-grid' });
  const draw = () => {
    const term = q.value.trim().toLowerCase();
    clear(grid).append(...list.filter(x => !term || x.company.name.toLowerCase().includes(term)).map(x => {
      const o = x.company;
      return h('article', { class: 'card co' },
        h('div', { class: 'top' }, orgLogoEl(o), h('div', { style: 'min-width:0;flex:1' }, h('b', { class: 'ellipsis', style: 'display:block' }, o.name),
          h('span', { class: 'muted small' }, [t(`orgType.${o.type}`), o.country, o.booth ? t('discover.booth', { code: o.booth }) : null].filter(Boolean).join(' · '))),
          h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.edit'), 'aria-label': t('common.edit'), onclick: () => companyDialog(x) }, icon('edit', 15))),
        h('div', { class: 'row wrap', style: 'gap:4px' }, o.categories.map(catChip)),
        h('div', { class: 'muted small' }, t('setup.members', { names: x.members.join(', ') })));
    }));
  };
  q.addEventListener('input', draw);
  clear(panel).append(h('div', { class: 'toolbar' }, h('div', { class: 'search' }, icon('search', 16), q)), grid);
  draw();
}

function companyDialog(x) {
  const o = x.company;
  const d = modal({ title: o.name, wide: true });
  const f = {
    name: input({ value: o.name, maxlength: 120 }), country: input({ value: o.country || '' }), city: input({ value: o.city || '' }),
    website: input({ value: o.website || '', dir: 'ltr' }), type: sel(ORG_TYPES.map(k => [k, t(`orgType.${k}`)]), o.type),
    employeeRange: input({ value: o.employeeRange || '', placeholder: '11-50' }), booth: input({ value: o.booth || '', maxlength: 20 }),
    targetMarkets: input({ value: (o.targetMarkets || []).join(', ') }),
    description: h('textarea', { class: 'input', rows: 3, maxlength: 2000 }, o.description || ''),
    products: h('textarea', { class: 'input', rows: 3, maxlength: 4000, placeholder: t('company.productsPh') }, x.products || ''),
  };
  const sectors = picks(o.categories.map(c => c.id));
  const logo = logoEditor(o, dataUrl => api('UploadEventCompanyLogo', { id: o.id }, { dataUrl }));
  const err = h('div', { class: 'alert error', hidden: true });
  d.body.append(h('div', { class: 'stack', style: 'gap:14px' }, logo, h('div', { class: 'form-grid' },
    fld(t('register.companyName'), f.name), fld(t('company.type'), f.type), fld(t('register.country'), f.country), fld(t('register.city'), f.city),
    fld(t('register.website'), f.website), fld(t('company.size'), f.employeeRange), fld(t('setup.f.booth'), f.booth), fld(t('register.targetMarkets'), f.targetMarkets),
    h('div', { class: 'full' }, fld(t('register.companyDescription'), f.description)),
    h('div', { class: 'full' }, fld(t('company.products'), f.products, t('company.productsHint'))),
    h('div', { class: 'full field' }, h('span', {}, t('register.companySectors')), sectors)), err));
  const save = h('button', { class: 'btn btn-primary', onclick: async () => {
    save.disabled = true;
    const body = Object.fromEntries(Object.entries(f).map(([k, el]) => [k, el.value]));
    body.categoryIds = sectors.values();
    try { await api('UpdateEventCompany', { id: o.id }, body); d.close(); toast(t('profile.saved'), 'ok'); companies(); }
    catch (ex) { err.textContent = ex.message; err.hidden = false; save.disabled = false; }
  } }, t('common.save'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), save);
}

renderTabs();
show();

})().catch(err => { console.error(err); showError(err); });
