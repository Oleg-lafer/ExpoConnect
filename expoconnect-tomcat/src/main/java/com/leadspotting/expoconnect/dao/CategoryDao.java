package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;

/** Table category: the sectors of an event. */
public class CategoryDao extends Dao<Category> {

	CategoryDao() {
		super(Category.class, "expo_DISCOVERY_category");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "code", "name_en", "name_he", "color" };
	}

	@Override
	protected Object[] values(Category c) {
		return new Object[] { id(c.getEvent()), c.getCode(), c.getNameEn(), c.getNameHe(), c.getColor() };
	}

	@Override
	protected Category read(Rows r, Map<String, Long> refs) throws SQLException {
		Category c = new Category();
		refs.put("event_id", r.lng("event_id"));
		c.setCode(r.str("code"));
		c.setNameEn(r.str("name_en"));
		c.setNameHe(r.str("name_he"));
		c.setColor(r.str("color"));
		return c;
	}

	@Override
	protected void link(List<Fresh<Category>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		for (Fresh<Category> f : fresh) {
			f.object().setEvent(events.get(f.ref("event_id")));
		}
	}

	public List<Category> byEvent(Long eventId) {
		return select("where event_id = ? order by name_en, id", eventId);
	}

	/** Deletes the sector and takes it off every company and person first. */
	@Override
	public void delete(Category c) {
		Db.update("delete from expo_DISCOVERY_organization_category where categories_id = ?", c.getId());
		Db.update("delete from expo_DISCOVERY_participant_interest where interests_id = ?", c.getId());
		super.delete(c);
	}
}
