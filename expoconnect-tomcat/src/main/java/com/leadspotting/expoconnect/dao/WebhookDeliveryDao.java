package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Webhook;
import com.leadspotting.expoconnect.model.WebhookDelivery;

/** Table webhook_delivery: one POST to a webhook (waiting, sent or failed), with retries. */
public class WebhookDeliveryDao extends Dao<WebhookDelivery> {

	WebhookDeliveryDao() {
		super(WebhookDelivery.class, "expo_INTEGRATION_webhook_delivery");
	}

	@Override
	protected String[] columns() {
		return new String[] { "webhook_id", "type", "payload", "status", "attempts", "response_code", "error", "created_at", "next_attempt_at",
				"sent_at" };
	}

	@Override
	protected Object[] values(WebhookDelivery d) {
		return new Object[] { id(d.getWebhook()), d.getType(), d.getPayload(), d.getStatus(), d.getAttempts(), d.getResponseCode(), d.getError(),
				d.getCreatedAt(), d.getNextAttemptAt(), d.getSentAt() };
	}

	@Override
	protected WebhookDelivery read(Rows r, Map<String, Long> refs) throws SQLException {
		WebhookDelivery d = new WebhookDelivery();
		refs.put("webhook_id", r.lng("webhook_id"));
		d.setType(r.str("type"));
		d.setPayload(r.str("payload"));
		d.setStatus(r.str("status"));
		d.setAttempts(r.num("attempts"));
		d.setResponseCode(r.integer("response_code"));
		d.setError(r.str("error"));
		d.setCreatedAt(r.instant("created_at"));
		d.setNextAttemptAt(r.instant("next_attempt_at"));
		d.setSentAt(r.instant("sent_at"));
		return d;
	}

	@Override
	protected void link(List<Fresh<WebhookDelivery>> fresh) {
		Map<Long, Webhook> hooks = Daos.webhooks.byIds(refIds(fresh, "webhook_id"));
		for (Fresh<WebhookDelivery> f : fresh) {
			f.object().setWebhook(hooks.get(f.ref("webhook_id")));
		}
	}

	/** Deliveries waiting to be sent now, oldest first. */
	public List<WebhookDelivery> due(Instant now, int limit) {
		return select("where status = 'PENDING' and next_attempt_at <= ? order by id limit ?", now, limit);
	}

	public List<WebhookDelivery> byWebhook(Long webhookId, int limit) {
		return select("where webhook_id = ? order by id desc limit ?", webhookId, limit);
	}

	public long failedSince(Instant since) {
		return Db.number("select count(*) from expo_INTEGRATION_webhook_delivery where status = 'FAILED' and created_at > ?", since);
	}
}
