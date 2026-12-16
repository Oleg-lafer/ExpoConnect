// Event reports for organizers and coordinators (spec 19.1): the whole event at a glance — registrations,
// profile completion, requests and acceptance, no-shows, satisfaction, and meetings by country, type, zone and sector.
(async () => {
'use strict';


await init('reports');
if (!isStaff()) location.replace('home.html');

const body = document.getElementById('body');
document.getElementById('privacy').append(icon('shield', 15), t('reports.privacy'));
if (isOrganizer()) document.getElementById('tools').append(h('a', { class: 'btn btn-ghost', href: 'audit.html' }, icon('history', 16), t('audit.title')));
document.getElementById('tools').append(
  h('a', { class: 'btn btn-ghost', href: 'api.html' }, icon('code', 16), t('apiDocs.title')),
  h('button', { type: 'button', class: 'btn btn-outline', onclick: () => download('ExportInsights') }, icon('download', 16), t('reports.export')),
  h('button', { class: 'btn btn-ghost', onclick: () => window.print() }, icon('print', 16), t('admin.print')));

function tile(value, label, sub, cls = '') {
  return h('div', { class: `card stat ${cls}` }, h('b', {}, value), h('span', {}, label), sub ? h('small', {}, sub) : null);
}

function bars(items, color = 'var(--blue)', label = x => x.name) {
  if (!items.length) return h('p', { class: 'small muted' }, t('stats.none'));
  const max = Math.max(1, ...items.map(x => x.count));
  return h('div', { class: 'hbars' }, items.flatMap(x => [h('span', { class: 'ellipsis', title: label(x) }, label(x)),
    h('div', { class: 'track' }, h('i', { style: `width:${(100 * x.count) / max}%;background:${x.color || color}` })), h('b', {}, x.count)]));
}

const card = (title, content, extra) => h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, title), extra || null), h('div', { class: 'card-body' }, content));

function typePair(name) {
  return name.split('×').map(x => t(`type.${x}`)).join(' × ');
}

function zoneName(z) {
  if (z === 'BOOTH') return t('location.BOOTH');
  if (z === 'ONLINE') return t('location.ONLINE');
  if (z === 'WAITLIST') return t('waitlist.short');
  return z;
}

async function load() {
  clear(body).append(loadingEl());
  try {
    const r = await api('GetInsights');
    const ratings = r.ratingCounts.map((n, i) => ({ name: '★'.repeat(i + 1), count: n })).reverse();
    clear(body).append(
      h('div', { class: 'kpi-grid' },
        tile(r.registered, t('reports.registered'), t('reports.approvedPending', { a: r.approved, p: r.pendingApproval }), 'hl'),
        tile(`${r.activePct}%`, t('reports.active'), t('reports.activeN', { n: r.active })),
        tile(r.companies, t('reports.companies')),
        tile(`${r.profileCompletePct}%`, t('reports.profileComplete'), t('reports.profileCompleteHint')),
        tile(r.requests, t('reports.requests'), t('reports.agreedN', { n: r.agreed })),
        tile(`${r.acceptancePct}%`, t('kpi.acceptance'), t('reports.declineRate', { n: r.declinePct })),
        tile(r.held, t('admin.held'), t('reports.noShowRate', { n: r.noShowPct })),
        tile(r.averageRating ?? '—', t('reports.satisfaction'), t('reports.ratingsN', { n: r.ratings }))),
      h('div', { class: 'grid cols-2', style: 'margin-bottom:16px' },
        card(t('reports.perDay'), h('div', { class: 'table-wrap' }, h('table', { class: 'data days-table' },
          h('thead', {}, h('tr', {}, [t('request.day'), t('reports.requests'), t('admin.planned'), t('admin.held')].map(x => h('th', {}, x)))),
          h('tbody', {}, r.perDay.map(d => h('tr', {}, h('td', {}, fmtDay(d.day)), h('td', {}, d.requests), h('td', {}, d.planned), h('td', {}, d.held))))))),
        card(t('reports.quality'), h('div', { class: 'stack', style: 'gap:12px' },
          h('div', { class: 'mq' },
            h('div', {}, h('b', {}, r.matchScoreAgreed ?? '—'), h('span', { class: 'small muted' }, t('reports.scoreAgreed'))),
            h('div', {}, h('b', {}, r.matchScoreDeclined ?? '—'), h('span', { class: 'small muted' }, t('reports.scoreDeclined')))),
          h('p', { class: 'small muted' }, t('reports.qualityHint')),
          h('div', { class: 'row wrap small' },
            h('span', { class: 'chip' }, icon('note', 12), t('reports.leadsN', { n: r.leads })),
            h('span', { class: 'chip chip-ok' }, t('reports.opportunitiesN', { n: r.opportunities })),
            r.waitlisted ? h('span', { class: 'chip chip-warn' }, icon('table', 12), t('reports.waitlistedN', { n: r.waitlisted })) : null)))),
      h('div', { class: 'grid cols-2', style: 'margin-bottom:16px' },
        card(t('reports.byCountry'), bars(r.byCountry), h('span', { class: 'small muted' }, t('reports.eachSide'))),
        card(t('reports.byType'), bars(r.byType, 'var(--purple)', x => typePair(x.name)))),
      h('div', { class: 'grid cols-2', style: 'margin-bottom:16px' },
        card(t('admin.bySector'), bars(r.bySector)),
        card(t('reports.byZone'), bars(r.byZone, 'var(--teal)', x => zoneName(x.name)))),
      card(t('reports.ratings'), bars(ratings, '#E8A317'), h('span', { class: 'small muted' }, t('reports.ratingsHint'))));
  } catch (err) { clear(body); showError(err); }
}

load();

})().catch(err => { console.error(err); showError(err); });
