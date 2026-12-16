package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.ResourceType;

/** Table meeting_resource: meeting tables, rooms and VIP areas. */
public class ResourceDao extends Dao<MeetingResource> {

	ResourceDao() {
		super(MeetingResource.class, "expo_MEETING_resource");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "code", "zone", "capacity", "type", "checkin_code", "mapx", "mapy" };
	}

	@Override
	protected Object[] values(MeetingResource t) {
		return new Object[] { id(t.getEvent()), t.getCode(), t.getZone(), t.getCapacity(), t.getType(), t.getCheckinCode(), t.getMapX(), t.getMapY() };
	}

	@Override
	protected MeetingResource read(Rows r, Map<String, Long> refs) throws SQLException {
		MeetingResource t = new MeetingResource();
		refs.put("event_id", r.lng("event_id"));
		t.setCode(r.str("code"));
		t.setZone(r.str("zone"));
		t.setCapacity(r.num("capacity"));
		t.setType(r.enumOf(ResourceType.class, "type"));
		t.setCheckinCode(r.str("checkin_code"));
		t.setMapX(r.dbl("mapx"));
		t.setMapY(r.dbl("mapy"));
		return t;
	}

	@Override
	protected void link(List<Fresh<MeetingResource>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		for (Fresh<MeetingResource> f : fresh) {
			f.object().setEvent(events.get(f.ref("event_id")));
		}
	}

	public List<MeetingResource> byEvent(Long eventId) {
		return select("where event_id = ? order by code, id", eventId);
	}

	public List<MeetingResource> byEventAndType(Long eventId, ResourceType type) {
		return select("where event_id = ? and type = ? order by code, id", eventId, type);
	}

	public Optional<MeetingResource> byCheckinCode(String code) {
		return selectFirst("where checkin_code = ?", code);
	}
}
