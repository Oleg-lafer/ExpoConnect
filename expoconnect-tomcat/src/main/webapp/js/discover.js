(async () => {
'use strict';


await init('discover');

// ---------------------------------------------------------------- "tell us what you're looking for" nudge
// Sign-up only asks for name, email, company and LinkedIn; without interests the suggestions are generic.
function nudge() {
  let hidden = false;
  try { hidden = sessionStorage.getItem('expo.nudge') === 'later'; } catch { /* private mode */ }
  if (isStaff() || state.profileComplete || hidden) return null;
  const me = state.me;
  let type = me.type;
  const types = h('div', { class: 'seg wrap-seg', role: 'radiogroup', 'aria-label': t('register.type') },
    ['EXHIBITOR', 'BUYER', 'VISITOR', 'INVESTOR'].map(k => h('button', {
      type: 'button', role: 'radio', class: k === type ? 'active' : '', 'aria-checked': String(k === type),
      onclick: e => { type = k; types.querySelectorAll('button').forEach(b => { b.classList.toggle('active', b === e.currentTarget); b.setAttribute('aria-checked', String(b === e.currentTarget)); }); },
    }, t(`register.typeName.${k}`))));
  const picks = h('div', { class: 'picks' }, state.event.categories.map(c => h('button', {
    type: 'button', class: 'chip cat pick', style: `--c:${c.color}`, 'aria-pressed': 'false', 'data-id': c.id,
    onclick: e => { const b = e.currentTarget; b.setAttribute('aria-pressed', b.getAttribute('aria-pressed') === 'true' ? 'false' : 'true'); },
  }, c.name)));
  const need = h('input', { class: 'input', maxlength: 1000, placeholder: t('register.businessNeedPh'), 'aria-label': t('register.businessNeed') });
  const box = h('section', { class: 'card nudge' },
    h('div', { class: 'nudge-head' }, h('span', { class: 'nudge-ic' }, icon('spark', 20)),
      h('div', {}, h('h2', {}, t('nudge.title')), h('p', { class: 'muted small' }, t('nudge.text')))),
    h('div', { class: 'stack', style: 'gap:12px' },
      h('div', { class: 'field' }, h('span', {}, t('register.type')), types),
      h('div', { class: 'field' }, h('span', {}, t('register.interests')), picks),
      h('label', { class: 'field' }, h('span', {}, t('register.businessNeed')), need)),
    h('div', { class: 'row wrap', style: 'justify-content:flex-end;gap:8px' },
      h('button', { class: 'btn btn-ghost', onclick: () => {
        try { sessionStorage.setItem('expo.nudge', 'later'); } catch { /* ignore */ }
        box.remove();
      } }, t('nudge.later')),
      h('button', { class: 'btn btn-primary', onclick: async () => {
        const interestIds = [...picks.querySelectorAll('[aria-pressed="true"]')].map(b => Number(b.dataset.id));
        if (!interestIds.length) { toast(t('nudge.pickOne'), 'error'); return; }
        try {
          await api('SaveProfile', {}, { type, interestIds, businessNeed: need.value || undefined });
          state.profileComplete = true;
          box.remove();
          toast(t('nudge.saved'), 'ok');
          load();
        } catch (err) { showError(err); }
      } }, icon('check', 16), t('nudge.save'))));
  return box;
}

const q = document.getElementById('q');
const ac = document.getElementById('ac');
const typeSel = document.getElementById('type');
const catSel = document.getElementById('category');
const countrySel = document.getElementById('country');
const langSel = document.getElementById('language');
const marketSel = document.getElementById('market');
const availSel = document.getElementById('available');
const togglesEl = document.getElementById('toggles');
const savedEl = document.getElementById('saved');
const saveSlot = document.getElementById('save-slot');
const list = document.getElementById('list');
const count = document.getElementById('count');
document.getElementById('search-ic').replaceWith(icon('search', 16));

const organizer = isStaff();
const all = label => `${label}: ${t('common.all')}`;
typeSel.append(h('option', { value: '' }, all(t('discover.type'))),
  ['EXHIBITOR', 'BUYER', 'INVESTOR', 'VISITOR'].map(x => h('option', { value: x }, t(`type.${x}`))));
catSel.append(h('option', { value: '' }, all(t('discover.category'))),
  state.event.categories.map(c => h('option', { value: c.id }, c.name)));
const today = eventNow(state.event.timezone).day;
availSel.append(h('option', { value: '' }, t('discover.freeAnyDay')),
  state.event.days.filter(d => d >= today).map(d => h('option', { value: d }, t('discover.freeOn', { day: fmtDay(d) }))));

// favorites / hidden toggles
let favorites = false;
let showHidden = false;
const favBtn = h('button', { type: 'button', class: 'toggle', 'aria-pressed': 'false', onclick: () => { favorites = !favorites; drawToggles(); load(); } }, icon('star', 14), t('discover.favorites'));
const hiddenBtn = h('button', { type: 'button', class: 'toggle', 'aria-pressed': 'false', onclick: () => { showHidden = !showHidden; drawToggles(); load(); } }, icon('eyeOff', 14), t('discover.showHidden'));
function drawToggles() { favBtn.setAttribute('aria-pressed', String(favorites)); hiddenBtn.setAttribute('aria-pressed', String(showHidden)); }
if (!organizer) togglesEl.append(favBtn, hiddenBtn);

const nudgeBox = nudge();
if (nudgeBox) list.before(nudgeBox);
const SEARCH_DELAY = 500;
let searchTimer;
let resultsRequest;

// filter menus: countries, languages and target markets of the people in the event
const facets = await api('GetFacets', { eventId: state.event.id }).catch(() => ({ countries: [], languages: [], markets: [] }));
countrySel.append(h('option', { value: '' }, all(t('discover.country'))), facets.countries.map(c => h('option', { value: c }, c)));
langSel.append(h('option', { value: '' }, all(t('discover.language'))), facets.languages.map(c => h('option', { value: c }, c)));
marketSel.append(h('option', { value: '' }, all(t('discover.market'))), facets.markets.map(c => h('option', { value: c }, c)));

// ---------------------------------------------------------------- filters <-> URL (saved searches are URL queries)
function query() {
  const p = new URLSearchParams();
  if (q.value.trim()) p.set('q', q.value.trim());
  if (typeSel.value) p.set('type', typeSel.value);
  if (catSel.value) p.set('category', catSel.value);
  if (countrySel.value) p.set('country', countrySel.value);
  if (langSel.value) p.set('language', langSel.value);
  if (marketSel.value) p.set('market', marketSel.value);
  if (availSel.value) p.set('available', availSel.value);
  if (favorites) p.set('favorites', 'true');
  if (showHidden) p.set('hidden', 'true');
  return p;
}

function apply(params) {
  const p = new URLSearchParams(params);
  q.value = p.get('q') || '';
  const set = (sel, v) => { sel.value = v || ''; if (sel.value !== (v || '')) sel.value = ''; };
  set(typeSel, p.get('type')); set(catSel, p.get('category')); set(countrySel, p.get('country'));
  set(langSel, p.get('language')); set(marketSel, p.get('market')); set(availSel, p.get('available'));
  favorites = p.get('favorites') === 'true';
  showHidden = p.get('hidden') === 'true';
  drawToggles();
}

// ---------------------------------------------------------------- saved searches
async function loadSaved() {
  if (organizer) return;
  try {
    const items = await api('GetSavedSearches');
    clear(savedEl);
    if (items.length) savedEl.append(h('span', { class: 'small muted' }, icon('bookmark', 13), ' ', t('discover.saved')));
    items.forEach(s => savedEl.append(h('span', { class: 'chip', role: 'button', tabindex: 0, title: t('discover.runSearch'),
      onclick: () => { apply(s.query); load(); }, onkeydown: e => { if (e.key === 'Enter') { apply(s.query); load(); } } },
      s.name, h('button', { class: 'x', 'aria-label': t('common.delete'), title: t('common.delete'), onclick: async e => {
        e.stopPropagation();
        try { await api('DeleteSavedSearch', { id: s.id }); loadSaved(); } catch (err) { showError(err); }
      } }, icon('x', 12)))));
  } catch { /* not important */ }
}

function saveDialog() {
  const d = modal({ title: t('discover.saveSearch'), subtitle: t('discover.saveHelp') });
  const name = h('input', { class: 'input', maxlength: 60, placeholder: t('discover.saveNamePh') });
  d.body.append(h('label', { class: 'field' }, h('span', {}, t('discover.saveName')), name));
  const go = h('button', { class: 'btn btn-primary', onclick: async () => {
    if (!name.value.trim()) { name.focus(); return; }
    try {
      await api('SaveSearch', {}, { name: name.value.trim(), query: query().toString() });
      d.close(); toast(t('discover.searchSaved'), 'ok'); loadSaved();
    } catch (err) { showError(err); }
  } }, icon('bookmark', 15), t('common.save'));
  d.setFooter(h('button', { class: 'btn btn-ghost', onclick: () => d.close() }, t('common.cancel')), go);
  setTimeout(() => name.focus(), 50);
}

// ---------------------------------------------------------------- autocomplete
let acItems = [];
let acIndex = -1;
let suggestionsRequest;
let suggestionsDismissed = false;
function closeAc() {
  suggestionsRequest?.abort();
  acItems = [];
  ac.hidden = true;
  q.setAttribute('aria-expanded', 'false');
  acIndex = -1;
}
function pickAc(item) {
  closeAc();
  if (item.kind === 'sector') { catSel.value = item.value; q.value = ''; }
  else if (item.kind === 'country') { countrySel.value = countrySel.querySelector(`option[value="${CSS.escape(item.value)}"]`) ? item.value : ''; q.value = countrySel.value ? '' : item.value; }
  else q.value = item.value;
  load();
}
function drawAc() {
  clear(ac);
  acItems.forEach((it, i) => ac.append(h('button', { type: 'button', role: 'option', class: i === acIndex ? 'on' : '', 'aria-selected': String(i === acIndex),
    onmousedown: e => { e.preventDefault(); pickAc(it); } },
    icon({ company: 'briefcase', person: 'user', sector: 'grid', product: 'spark', country: 'globe' }[it.kind] || 'search', 14),
    h('span', { class: 'ellipsis' }, it.label), h('span', { class: 'kind' }, t(`discover.ac.${it.kind}`)))));
  ac.hidden = !acItems.length;
  q.setAttribute('aria-expanded', String(!ac.hidden));
}
async function loadSuggestions(term) {
  if (term.length < 2 || document.activeElement !== q) return;
  const request = new AbortController();
  suggestionsRequest = request;
  try {
    const items = await readApi('GetSuggestions', { eventId: state.event.id, q: term }, request.signal);
    if (request.signal.aborted) return;
    acItems = items;
    drawAc();
  } catch {
    if (!request.signal.aborted) closeAc();
  } finally {
    if (suggestionsRequest === request) suggestionsRequest = undefined;
  }
}

q.addEventListener('input', event => {
  clearTimeout(searchTimer);
  resultsRequest?.abort();
  closeAc();
  suggestionsDismissed = false;
  if (event.isComposing) return;
  searchTimer = setTimeout(() => {
    load();
    if (!suggestionsDismissed) loadSuggestions(q.value.trim());
  }, SEARCH_DELAY);
});
q.addEventListener('keydown', e => {
  if (e.key === 'Escape') { suggestionsDismissed = true; closeAc(); return; }
  if (ac.hidden) return;
  if (e.key === 'ArrowDown') { e.preventDefault(); acIndex = Math.min(acItems.length - 1, acIndex + 1); drawAc(); }
  else if (e.key === 'ArrowUp') { e.preventDefault(); acIndex = Math.max(-1, acIndex - 1); drawAc(); }
  else if (e.key === 'Enter' && acIndex >= 0) { e.preventDefault(); pickAc(acItems[acIndex]); }
});
q.addEventListener('blur', closeAc);

// ---------------------------------------------------------------- cards
const BREAKDOWN = [['activity', 30], ['need', 25], ['products', 20], ['geography', 10], ['availability', 10], ['extra', 5]];

async function setMark(r, kind) {
  const p = r.participant;
  try {
    if (kind) await api('SetMark', { participantId: p.id }, { kind });
    else await api('RemoveMark', { participantId: p.id });
    if (kind === 'HIDDEN') {
      toast(t('discover.hiddenMsg', { name: p.fullName }));
    } else if (kind === 'FAVORITE') toast(t('discover.favoritedMsg', { name: p.fullName }), 'ok');
    load();
  } catch (err) { showError(err); }
}

function card(r) {
  const p = r.participant;
  const o = p.organization;
  const why = h('div', { class: 'bars', hidden: true },
    BREAKDOWN.map(([k, max]) => [
      h('span', {}, t(`discover.breakdown.${k}`)),
      h('div', { class: 'bar' }, h('i', { style: `width:${Math.round(100 * r.breakdown[k] / max)}%` })),
      h('span', { class: 'muted' }, `${r.breakdown[k]}/${max}`)]));
  const meeting = r.meeting;
  const actions = [];
  if (!organizer) {
    if (meeting && ['PENDING', 'RESCHEDULE_PROPOSED', 'CONFIRMED', 'CHECKED_IN'].includes(meeting.status)) {
      actions.push(h('button', { class: 'btn btn-outline btn-sm', onclick: () => openMeetingDialog(meeting.id, load) },
        icon('calendar', 14), t('discover.viewMeeting')));
    } else {
      actions.push(h('button', { class: 'btn btn-primary btn-sm', onclick: () => openRequestDialog({ person: p, onDone: load, companyMembers: r.companyMembers }) },
        icon('plus', 14), t('discover.request')));
    }
  }
  actions.push(h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openBrief(p.id) }, icon('linkedin', 14), t('discover.brief')));
  // the server decides whether a chat is allowed (organizer setting); the messages page explains when it isn't
  if (!organizer && (meeting || state.event.chatMode === 'EVERYONE')) {
    actions.push(h('button', { class: 'btn btn-ghost btn-sm', onclick: () => openChat(p.id) }, icon('chat', 14), t('chat.message')));
  }
  actions.push(h('button', { class: 'btn btn-ghost btn-sm', 'aria-expanded': 'false', onclick: e => {
    why.hidden = !why.hidden; e.currentTarget.setAttribute('aria-expanded', String(!why.hidden));
  } }, icon('info', 14), t('discover.why')));
  const fav = r.mark === 'FAVORITE';
  const hiddenMark = r.mark === 'HIDDEN';
  const marks = organizer ? null : h('div', { class: 'marks' },
    h('button', { class: `btn btn-ghost btn-sm btn-icon${fav ? ' on' : ''}`, 'aria-pressed': String(fav), title: t(fav ? 'discover.unfavorite' : 'discover.favorite'),
      'aria-label': t(fav ? 'discover.unfavorite' : 'discover.favorite'), onclick: () => setMark(r, fav ? null : 'FAVORITE') }, icon(fav ? 'starFill' : 'star', 16)),
    h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t(hiddenMark ? 'discover.unhide' : 'discover.hide'), 'aria-label': t(hiddenMark ? 'discover.unhide' : 'discover.hide'),
      onclick: () => setMark(r, hiddenMark ? null : 'HIDDEN') }, icon(hiddenMark ? 'check' : 'eyeOff', 16)));

  return h('article', { class: `card pcard${fav ? ' fav' : ''}${hiddenMark ? ' hiddenmark' : ''}${r.sponsored ? ' sponsored' : ''}` },
    r.sponsored ? h('span', { class: 'sponsor-tag' }, icon('star', 11), t('discover.sponsored')) : null,
    h('div', { class: 'top' },
      orgLogoEl(o),
      h('div', { class: 'org' }, h('b', { class: 'ellipsis' }, o.name), h('span', { class: 'muted small' }, [o.city, o.country].filter(Boolean).join(', '))),
      organizer ? null : ring(r.score),
      marks),
    h('div', { class: 'person' }, avatarEl(p, 'sm'), h('div', { class: 'who' }, h('b', {}, p.fullName), h('span', {}, p.title))),
    h('div', { class: 'row wrap' },
      h('span', { class: 'chip' }, t(`type.${p.type}`)),
      o.booth ? h('span', { class: 'chip' }, icon('pin', 12), t('discover.booth', { code: o.booth })) : null,
      r.companyMembers > 1 ? h('span', { class: 'chip', title: t('discover.teamHint') }, icon('users', 12), t('discover.team', { n: r.companyMembers })) : null,
      o.categories.map(catChip),
      hiddenMark ? h('span', { class: 'chip' }, icon('eyeOff', 12), t('discover.hiddenTag')) : null,
      meeting ? statusEl(meeting.status) : null,
      meeting ? h('span', { class: 'muted small' }, `${fmtDay(meeting.date)} ${meeting.start}`) : null),
    // their next "open to meet" window: a good time to ask them
    r.openToMeet ? h('div', {}, h('span', { class: 'open-tag', title: r.openToMeet.reason || '' }, icon('users', 12),
      t('discover.openToMeet', { when: `${fmtDay(r.openToMeet.date)} ${r.openToMeet.start}–${r.openToMeet.end}` }))) : null,
    organizer ? null : h('div', { class: 'reason' }, icon('spark', 13), r.reason),
    h('p', { class: 'desc' }, o.description),
    why,
    h('div', { class: 'foot' }, actions));
}

async function load() {
  clearTimeout(searchTimer);
  closeAc();
  resultsRequest?.abort();
  const request = new AbortController();
  resultsRequest = request;
  const params = query();
  history.replaceState(null, '', params.toString() ? `?${params}` : 'discover.html');
  list.setAttribute('aria-busy', 'true');
  clear(list).append(...Array.from({ length: 3 }, () => h('div', { class: 'card skeleton-card', 'aria-hidden': 'true' },
    h('div', { class: 'skeleton-line' }), h('div', { class: 'skeleton-line' }), h('div', { class: 'skeleton-line' }))));
  clear(saveSlot);
  const filtered = [...params.keys()].length > 0;
  if (!organizer && filtered) saveSlot.append(h('button', { class: 'btn btn-ghost btn-sm', onclick: saveDialog }, icon('bookmark', 14), t('discover.saveSearch')));
  try {
    // one page at a time (best matches first); "Show more" adds the next page
    const getPage = page => readApi('GetParticipants', { ...Object.fromEntries(params), eventId: state.event.id, page, size: PAGE }, request.signal);
    const first = await getPage(0);
    if (request.signal.aborted) return;
    count.textContent = t('discover.results', { n: first.total });
    clear(list);
    if (!first.total) list.append(h('p', { class: 'empty', style: 'grid-column:1/-1' }, t(favorites ? 'discover.noFavorites' : 'discover.noResults')));
    first.items.forEach(r => list.append(card(r)));
    let page = 0;
    let more = first.hasMore;
    const moreBtn = h('button', { class: 'btn btn-outline more-btn', onclick: async () => {
      if (request.signal.aborted || moreBtn.disabled) return;
      moreBtn.disabled = true;
      try {
        const next = await getPage(page + 1);
        if (request.signal.aborted) return;
        page++;
        more = next.hasMore;
        next.items.forEach(r => moreWrap.before(card(r)));
        if (!more) moreWrap.remove(); else moreBtn.disabled = false;
      } catch (err) {
        if (!request.signal.aborted) { showError(err); moreBtn.disabled = false; }
      }
    } }, t('discover.showMore'));
    const moreWrap = h('div', { style: 'grid-column:1/-1;display:flex;justify-content:center' }, moreBtn);
    if (more) list.append(moreWrap);
  } catch (err) {
    if (!request.signal.aborted) {
      count.textContent = '';
      clear(list).append(h('p', { class: 'alert error', role: 'alert' }, err.message));
    }
  } finally {
    if (!request.signal.aborted) list.removeAttribute('aria-busy');
  }
}
const PAGE = 48;

[typeSel, catSel, countrySel, langSel, marketSel, availSel].forEach(s => s.addEventListener('change', load));
apply(location.search);
loadSaved();
load();

})().catch(err => { console.error(err); showError(err); });
