package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.SavedSearch;

/** Table saved_search: Discover searches someone saved. */
public class SavedSearchDao extends Dao<SavedSearch> {

	SavedSearchDao() {
		super(SavedSearch.class, "expo_DISCOVERY_saved_search");
	}

	@Override
	protected String[] columns() {
		return new String[] { "owner_id", "name", "query", "created_at" };
	}

	@Override
	protected Object[] values(SavedSearch s) {
		return new Object[] { id(s.getOwner()), s.getName(), s.getQuery(), s.getCreatedAt() };
	}

	@Override
	protected SavedSearch read(Rows r, Map<String, Long> refs) throws SQLException {
		SavedSearch s = new SavedSearch();
		refs.put("owner_id", r.lng("owner_id"));
		s.setName(r.str("name"));
		s.setQuery(r.str("query"));
		s.setCreatedAt(r.instant("created_at"));
		return s;
	}

	@Override
	protected void link(List<Fresh<SavedSearch>> fresh) {
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "owner_id"));
		for (Fresh<SavedSearch> f : fresh) {
			f.object().setOwner(ps.get(f.ref("owner_id")));
		}
	}

	public List<SavedSearch> byOwner(Long ownerId) {
		return select("where owner_id = ? order by created_at desc, id desc", ownerId);
	}

	public long countByOwner(Long ownerId) {
		return Db.number("select count(*) from expo_DISCOVERY_saved_search where owner_id = ?", ownerId);
	}
}
