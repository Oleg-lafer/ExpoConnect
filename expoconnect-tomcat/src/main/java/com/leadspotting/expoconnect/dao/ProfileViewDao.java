package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ProfileView;

/** Table profile_view: who looked at whose profile (exhibitor statistics). */
public class ProfileViewDao extends Dao<ProfileView> {

	ProfileViewDao() {
		super(ProfileView.class, "expo_ACTIVITY_profile_view");
	}

	@Override
	protected String[] columns() {
		return new String[] { "viewer_id", "viewed_id", "`at`" };
	}

	@Override
	protected Object[] values(ProfileView v) {
		return new Object[] { id(v.getViewer()), id(v.getViewed()), v.getAt() };
	}

	@Override
	protected ProfileView read(Rows r, Map<String, Long> refs) throws SQLException {
		ProfileView v = new ProfileView();
		refs.put("viewer_id", r.lng("viewer_id"));
		refs.put("viewed_id", r.lng("viewed_id"));
		v.setAt(r.instant("at"));
		return v;
	}

	@Override
	protected void link(List<Fresh<ProfileView>> fresh) {
		Set<Long> people = new HashSet<>(refIds(fresh, "viewer_id"));
		people.addAll(refIds(fresh, "viewed_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<ProfileView> f : fresh) {
			f.object().setViewer(ps.get(f.ref("viewer_id")));
			f.object().setViewed(ps.get(f.ref("viewed_id")));
		}
	}

	public List<ProfileView> byViewedIn(Collection<Long> viewedIds) {
		return viewedIds.isEmpty() ? List.of() : select("where viewed_id in (?) order by id", viewedIds);
	}

	public boolean existsSince(Long viewerId, Long viewedId, Instant after) {
		return Db.number("select count(*) from expo_ACTIVITY_profile_view where viewer_id = ? and viewed_id = ? and `at` > ?", viewerId, viewedId, after) > 0;
	}

	public List<ProfileView> byViewerOrViewed(Long viewerId, Long viewedId) {
		return select("where viewer_id = ? or viewed_id = ? order by id", viewerId, viewedId);
	}
}
