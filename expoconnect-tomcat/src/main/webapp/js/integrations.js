// Integrations panel (spec 12.3), shared by Event setup (organizer: the whole event) and Company (admin: their company):
// webhooks that POST signed JSON to a CRM / Zapier / Make / own server when meetings, leads or registrations change,
// plus CSV exports in the HubSpot and Salesforce import formats.

/** scope: 'event' or 'company' — only changes the texts and which CSV links are shown. */
async function integrationsPanel(panel, scope) {
  clear(panel).append(loadingEl());
  const r = await api('GetWebhooks');
  const list = h('div', { class: 'rows' });
  const draw = items => {
    clear(list);
    if (!items.length) list.append(h('p', { class: 'muted small' }, t('hooks.none')));
    items.forEach(w => list.append(h('div', { class: 'hook' },
      h('div', { style: 'min-width:0' },
        h('code', { class: 'ellipsis', style: 'display:block', dir: 'ltr' }, w.url),
        h('div', { class: 'small muted' }, w.types.map(x => (x === '*' ? t('hooks.everything') : x)).join(', '),
          w.createdBy ? ` · ${t('hooks.by', { name: w.createdBy })}` : '')),
      // lastStatus = HTTP status of the last delivery (0 = could not connect)
      w.lastStatus == null ? h('span', { class: 'chip' }, t('hooks.status.NEW'))
        : h('span', { class: `chip hook-${w.lastStatus >= 200 && w.lastStatus < 300 ? 'SENT' : 'FAILED'}` },
          `${w.lastStatus ? `HTTP ${w.lastStatus}` : t('hooks.noConnection')}${w.lastAt ? ` · ${w.lastAt.slice(11, 16)}` : ''}`),
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-ghost btn-sm', onclick: () => test(w) }, icon('send', 14), t('hooks.test')),
        h('button', { class: 'btn btn-ghost btn-sm', onclick: () => deliveries(w) }, icon('history', 14), t('hooks.deliveries')),
        h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.delete'), 'aria-label': t('common.delete'), onclick: () => remove(w) }, icon('trash', 15))))));
  };
  draw(r.items);

  const reload = async () => { try { draw((await api('GetWebhooks')).items); } catch (err) { showError(err); } };

  async function test(w) {
    try {
      await api('TestWebhook', { id: w.id });
      toast(t('hooks.testQueued'), 'ok');
      // the sender runs every few seconds: look again shortly
      setTimeout(reload, 3000);
      setTimeout(reload, 7000);
    } catch (err) { showError(err); }
  }

  async function remove(w) {
    const ok = await confirmDialog({ title: t('hooks.deleteTitle'), text: w.url, confirmLabel: t('common.delete'), danger: true });
    if (!ok.ok) return;
    try { await api('DeleteWebhook', { id: w.id }); reload(); } catch (err) { showError(err); }
  }

  async function deliveries(w) {
    const d = modal({ title: t('hooks.deliveries'), subtitle: w.url, wide: true });
    d.body.append(loadingEl());
    try {
      const items = await api('GetWebhookDeliveries', { id: w.id });
      clear(d.body);
      if (!items.length) d.body.append(h('p', { class: 'muted' }, t('hooks.noDeliveries')));
      items.forEach(x => d.body.append(h('details', { class: 'delivery' },
        h('summary', {}, h('span', { class: `chip hook-${x.status}` }, t(`hooks.status.${x.status}`)), ' ', h('b', {}, x.type), ' ',
          h('span', { class: 'muted small' }, `${x.createdAt?.slice(5, 16) || ''}${x.responseCode ? ` · HTTP ${x.responseCode}` : ''}${x.attempts > 1 ? ` · ${t('hooks.attempts', { n: x.attempts })}` : ''}`)),
        x.error ? h('p', { class: 'small', style: 'color:#9B2C2C' }, x.error) : null,
        h('pre', { class: 'payload' }, pretty(x.payload)))));
    } catch (err) { clear(d.body); showError(err); }
  }

  // ---------------------------------------------------------------- add
  const url = h('input', { class: 'input', type: 'url', placeholder: 'https://hooks.zapier.com/…', dir: 'ltr', 'aria-label': t('hooks.url') });
  const boxes = r.types.map(x => h('label', { class: 'row small', style: 'gap:6px;cursor:pointer' },
    h('input', { type: 'checkbox', value: x, checked: true }), h('code', {}, x)));
  const add = h('button', { class: 'btn btn-primary', onclick: async () => {
    add.disabled = true;
    try {
      const picked = boxes.map(b => b.querySelector('input')).filter(b => b.checked).map(b => b.value);
      const w = await api('CreateWebhook', {}, { url: url.value.trim(), types: picked.length === r.types.length ? ['*'] : picked });
      url.value = '';
      showSecret(w);
      reload();
    } catch (err) { showError(err); }
    add.disabled = false;
  } }, icon('plus', 15), t('hooks.add'));

  // the built-in test receiver (demo mode): the API answers its full address
  const receiver = r.testReceiver ? new URL(r.testReceiver, API_URL).href : null;

  clear(panel).append(
    h('div', { class: 'grid cols-2', style: 'align-items:start' },
      h('section', { class: 'card card-pad sec' },
        h('h3', {}, icon('code', 16), ' ', t('hooks.title')),
        h('p', { class: 'small muted' }, t(scope === 'event' ? 'hooks.helpEvent' : 'hooks.helpCompany')),
        list,
        h('h3', { style: 'margin-top:14px' }, t('hooks.new')),
        h('label', { class: 'field' }, h('span', {}, t('hooks.url')), url),
        receiver ? h('button', { class: 'btn btn-ghost btn-sm', style: 'justify-self:start', onclick: () => { url.value = receiver; } }, icon('info', 14), t('hooks.useTestReceiver')) : null,
        h('div', { class: 'field' }, h('span', {}, t('hooks.events')), h('div', { class: 'hook-types' }, boxes)),
        h('div', {}, add)),
      h('section', { class: 'card card-pad sec' },
        h('h3', {}, icon('download', 16), ' ', t('hooks.crmTitle')),
        h('p', { class: 'small muted' }, t(scope === 'event' ? 'hooks.crmTextEvent' : 'hooks.crmText')),
        scope === 'event'
          ? h('div', { class: 'row wrap' },
            downloadButton(t('admin.exportPeople'), 'ExportParticipants'),
            downloadButton(t('admin.exportAll'), 'ExportMeetings'))
          : h('div', { class: 'row wrap' },
            downloadButton(t('leads.exportHubspot'), 'ExportLeads', { format: 'hubspot', scope: 'company' }),
            downloadButton(t('leads.exportSalesforce'), 'ExportLeads', { format: 'salesforce', scope: 'company' })),
        h('h3', { style: 'margin-top:14px' }, t('hooks.verifyTitle')),
        h('p', { class: 'small muted' }, t('hooks.verifyText')),
        h('pre', { class: 'payload' }, 'X-Expo-Event: meeting.confirmed\nX-Expo-Timestamp: 1763540000\nX-Expo-Signature: sha256=HMAC_SHA256(secret, timestamp + "." + body)'),
        receiver ? [h('h3', { style: 'margin-top:14px' }, t('hooks.receiverTitle')),
          h('p', { class: 'small muted' }, t('hooks.receiverText')),
          h('button', { class: 'btn btn-outline btn-sm', onclick: showReceived }, icon('history', 14), t('hooks.showReceived'))] : null)));
}

function pretty(s) {
  try { return JSON.stringify(JSON.parse(s), null, 2); } catch { return s || ''; }
}

function showSecret(w) {
  const d = modal({ title: t('hooks.created'), subtitle: t('hooks.secretText') });
  d.body.append(h('div', { class: 'linkbox' }, icon('lock', 14), h('code', { dir: 'ltr' }, w.secret),
    h('button', { class: 'btn btn-ghost btn-sm btn-icon', title: t('common.copy'), 'aria-label': t('common.copy'), onclick: () => copyText(w.secret) }, icon('copy', 15))));
  d.setFooter(h('button', { class: 'btn btn-primary', onclick: () => d.close() }, t('hooks.secretSaved')));
}

async function showReceived() {
  const d = modal({ title: t('hooks.receiverTitle'), wide: true });
  d.body.append(loadingEl());
  try {
    const items = await api('GetWebhookEcho');
    clear(d.body);
    if (!items.length) d.body.append(h('p', { class: 'muted' }, t('hooks.nothingReceived')));
    items.forEach(x => d.body.append(h('details', { class: 'delivery' },
      h('summary', {}, h('b', {}, x.type || '?'), ' ', h('span', { class: 'muted small' }, x.at.slice(11, 19))),
      h('div', { class: 'small muted', dir: 'ltr' }, x.signature || ''),
      h('pre', { class: 'payload' }, pretty(x.body)))));
  } catch (err) { clear(d.body); showError(err); }
}
