package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.ContactMark;
import com.leadspotting.expoconnect.model.Participant;

/** Table contact_mark: people someone saved as a favorite or hid from their lists. */
public class ContactMarkDao extends Dao<ContactMark> {

	ContactMarkDao() {
		super(ContactMark.class, "expo_DISCOVERY_contact_mark");
	}

	@Override
	protected String[] columns() {
		return new String[] { "owner_id", "target_id", "kind", "created_at" };
	}

	@Override
	protected Object[] values(ContactMark m) {
		return new Object[] { id(m.getOwner()), id(m.getTarget()), m.getKind(), m.getCreatedAt() };
	}

	@Override
	protected ContactMark read(Rows r, Map<String, Long> refs) throws SQLException {
		ContactMark m = new ContactMark();
		refs.put("owner_id", r.lng("owner_id"));
		refs.put("target_id", r.lng("target_id"));
		m.setKind(r.enumOf(ContactMark.Kind.class, "kind"));
		m.setCreatedAt(r.instant("created_at"));
		return m;
	}

	@Override
	protected void link(List<Fresh<ContactMark>> fresh) {
		Set<Long> people = new HashSet<>(refIds(fresh, "owner_id"));
		people.addAll(refIds(fresh, "target_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<ContactMark> f : fresh) {
			f.object().setOwner(ps.get(f.ref("owner_id")));
			f.object().setTarget(ps.get(f.ref("target_id")));
		}
	}

	public List<ContactMark> byOwner(Long ownerId) {
		return select("where owner_id = ? order by id", ownerId);
	}

	public Optional<ContactMark> byOwnerAndTarget(Long ownerId, Long targetId) {
		return selectFirst("where owner_id = ? and target_id = ?", ownerId, targetId);
	}

	public List<ContactMark> byTarget(Long targetId) {
		return select("where target_id = ? order by id", targetId);
	}
}
