package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.service.MatchIndex;

/** Table participation_package: ticket types with meeting limits. */
public class PackageDao extends Dao<ParticipationPackage> {

	PackageDao() {
		super(ParticipationPackage.class, "expo_EVENT_package");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "name", "name_he", "max_requests", "max_meetings_per_day", "sponsored", "price_label", "color" };
	}

	@Override
	protected Object[] values(ParticipationPackage p) {
		return new Object[] { id(p.getEvent()), p.getName(), p.getNameHe(), p.getMaxRequests(), p.getMaxMeetingsPerDay(), p.getSponsoredValue(),
				p.getPriceLabel(), p.getColor() };
	}

	@Override
	protected ParticipationPackage read(Rows r, Map<String, Long> refs) throws SQLException {
		ParticipationPackage p = new ParticipationPackage();
		refs.put("event_id", r.lng("event_id"));
		p.setName(r.str("name"));
		p.setNameHe(r.str("name_he"));
		p.setMaxRequests(r.integer("max_requests"));
		p.setMaxMeetingsPerDay(r.integer("max_meetings_per_day"));
		p.setSponsored(r.bool("sponsored"));
		p.setPriceLabel(r.str("price_label"));
		p.setColor(r.str("color"));
		return p;
	}

	@Override
	protected void link(List<Fresh<ParticipationPackage>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		for (Fresh<ParticipationPackage> f : fresh) {
			f.object().setEvent(events.get(f.ref("event_id")));
		}
	}

	public List<ParticipationPackage> byEvent(Long eventId) {
		return select("where event_id = ? order by id", eventId);
	}

	/** Requests someone sent themselves (not ones the event team sent for them). */
	public long requestsSent(Long participantId) {
		return Db.number("select count(*) from expo_MEETING where requester_id = ? and booked_by_id is null", participantId);
	}

	@Override
	public ParticipationPackage update(ParticipationPackage p) {
		super.update(p);
		MatchIndex.eventChanged();
		return p;
	}

	@Override
	public void delete(ParticipationPackage p) {
		super.delete(p);
		MatchIndex.eventChanged();
	}
}
