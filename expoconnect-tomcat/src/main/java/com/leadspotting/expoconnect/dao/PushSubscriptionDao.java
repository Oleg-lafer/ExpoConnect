package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.PushSubscription;

/** Table push_subscription: browsers that get push notifications for a person. */
public class PushSubscriptionDao extends Dao<PushSubscription> {

	PushSubscriptionDao() {
		super(PushSubscription.class, "expo_COMMUNICATION_push_subscription");
	}

	@Override
	protected String[] columns() {
		return new String[] { "participant_id", "endpoint", "p256dh", "auth", "user_agent", "created_at" };
	}

	@Override
	protected Object[] values(PushSubscription s) {
		return new Object[] { id(s.getParticipant()), s.getEndpoint(), s.getP256dh(), s.getAuth(), s.getUserAgent(), s.getCreatedAt() };
	}

	@Override
	protected PushSubscription read(Rows r, Map<String, Long> refs) throws SQLException {
		PushSubscription s = new PushSubscription();
		refs.put("participant_id", r.lng("participant_id"));
		s.setEndpoint(r.str("endpoint"));
		s.setP256dh(r.str("p256dh"));
		s.setAuth(r.str("auth"));
		s.setUserAgent(r.str("user_agent"));
		s.setCreatedAt(r.instant("created_at"));
		return s;
	}

	@Override
	protected void link(List<Fresh<PushSubscription>> fresh) {
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "participant_id"));
		for (Fresh<PushSubscription> f : fresh) {
			f.object().setParticipant(ps.get(f.ref("participant_id")));
		}
	}

	public List<PushSubscription> byParticipant(Long participantId) {
		return select("where participant_id = ? order by id", participantId);
	}

	public Optional<PushSubscription> byEndpoint(String endpoint) {
		return selectFirst("where endpoint = ?", endpoint);
	}
}
