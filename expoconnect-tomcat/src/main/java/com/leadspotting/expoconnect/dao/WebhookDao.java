package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.Webhook;
import com.leadspotting.expoconnect.security.Crypto;

/** Table webhook: addresses that get a signed POST when something happens. The signing secret is stored encrypted. */
public class WebhookDao extends Dao<Webhook> {

	WebhookDao() {
		super(Webhook.class, "expo_INTEGRATION_webhook");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "organization_id", "created_by_id", "scope", "url", "secret", "types", "active", "last_status", "last_at",
				"created_at" };
	}

	@Override
	protected Object[] values(Webhook w) {
		return new Object[] { id(w.getEvent()), id(w.getOrganization()), id(w.getCreatedBy()), w.getScope(), w.getUrl(), w.getSecret(), w.getTypes(),
				w.isActive(), w.getLastStatus(), w.getLastAt(), w.getCreatedAt() };
	}

	@Override
	protected Set<String> encrypted() {
		return Set.of("secret");
	}

	@Override
	protected Webhook read(Rows r, Map<String, Long> refs) throws SQLException {
		Webhook w = new Webhook();
		refs.put("event_id", r.lng("event_id"));
		refs.put("organization_id", r.lng("organization_id"));
		refs.put("created_by_id", r.lng("created_by_id"));
		w.setScope(r.str("scope"));
		w.setUrl(r.str("url"));
		w.setSecret(Crypto.decrypt(r.str("secret")));
		w.setTypes(r.str("types"));
		w.setActive(r.flag("active"));
		w.setLastStatus(r.integer("last_status"));
		w.setLastAt(r.instant("last_at"));
		w.setCreatedAt(r.instant("created_at"));
		return w;
	}

	@Override
	protected void link(List<Fresh<Webhook>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		Map<Long, Organization> orgs = Daos.organizations.byIds(refIds(fresh, "organization_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "created_by_id"));
		for (Fresh<Webhook> f : fresh) {
			f.object().setEvent(events.get(f.ref("event_id")));
			f.object().setOrganization(orgs.get(f.ref("organization_id")));
			f.object().setCreatedBy(ps.get(f.ref("created_by_id")));
		}
	}

	public List<Webhook> byEvent(Long eventId) {
		return select("where event_id = ? order by id desc", eventId);
	}

	@Override
	public void delete(Webhook w) {
		Db.update("delete from expo_INTEGRATION_webhook_delivery where webhook_id = ?", w.getId());
		super.delete(w);
	}
}
