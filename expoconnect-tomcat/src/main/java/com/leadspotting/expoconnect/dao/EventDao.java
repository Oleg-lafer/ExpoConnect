package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.EventStatus;
import com.leadspotting.expoconnect.model.UserAccount;

/** Table expo_event. */
public class EventDao extends Dao<Event> {

	EventDao() {
		super(Event.class, "expo_EVENT_event");
	}

	public enum ImageKind {
		LOGO("logo"), MAP("map");

		private final String columnPrefix;

		ImageKind(String columnPrefix) {
			this.columnPrefix = columnPrefix;
		}
	}

	public record Image(byte[] bytes, String contentType) {
	}

	@Override
	protected String[] columns() {
		return new String[] { "slug", "status", "owner_id", "require_approval", "name", "name_he", "description", "description_he", "venue",
				"venue_he", "city", "city_he", "country", "start_date", "end_date", "timezone", "day_start", "day_end", "slot_minutes",
				"default_duration_minutes", "buffer_minutes", "max_meetings_per_day", "request_ttl_hours", "pending_holds_time", "brand_color",
				"logo_version", "map_version", "chat_mode", "registration_opens", "registration_closes" };
	}

	/** Event lists and model reads only need metadata. Image bytes are read on demand. */
	@Override
	protected List<Event> select(String tail, Object... params) {
		return query("select id, " + String.join(", ", columns()) + " from expo_EVENT_event " + tail, params);
	}

	@Override
	protected Object[] values(Event e) {
		return new Object[] { e.getSlug(), e.getStatus(), id(e.getOwner()), e.getRequireApprovalValue(), e.getName(), e.getNameHe(),
				e.getDescription(), e.getDescriptionHe(), e.getVenue(), e.getVenueHe(), e.getCity(), e.getCityHe(), e.getCountry(), e.getStartDate(),
				e.getEndDate(), e.getTimezone(), e.getDayStart(), e.getDayEnd(), e.getSlotMinutes(), e.getDefaultDurationMinutes(),
				e.getBufferMinutes(), e.getMaxMeetingsPerDay(), e.getRequestTtlHours(), e.getPendingHoldsTimeValue(), e.getBrandColor(),
				e.getLogoVersion(), e.getMapVersion(), e.getChatMode(), e.getRegistrationOpens(), e.getRegistrationCloses() };
	}

	@Override
	protected Event read(Rows r, Map<String, Long> refs) throws SQLException {
		Event e = new Event();
		e.setSlug(r.str("slug"));
		e.setStatus(r.enumOf(EventStatus.class, "status"));
		refs.put("owner_id", r.lng("owner_id"));
		e.setRequireApproval(r.bool("require_approval"));
		e.setName(r.str("name"));
		e.setNameHe(r.str("name_he"));
		e.setDescription(r.str("description"));
		e.setDescriptionHe(r.str("description_he"));
		e.setVenue(r.str("venue"));
		e.setVenueHe(r.str("venue_he"));
		e.setCity(r.str("city"));
		e.setCityHe(r.str("city_he"));
		e.setCountry(r.str("country"));
		e.setStartDate(r.date("start_date"));
		e.setEndDate(r.date("end_date"));
		e.setTimezone(r.str("timezone"));
		e.setDayStart(r.time("day_start"));
		e.setDayEnd(r.time("day_end"));
		e.setSlotMinutes(r.num("slot_minutes"));
		e.setDefaultDurationMinutes(r.num("default_duration_minutes"));
		e.setBufferMinutes(r.num("buffer_minutes"));
		e.setMaxMeetingsPerDay(r.num("max_meetings_per_day"));
		e.setRequestTtlHours(r.num("request_ttl_hours"));
		e.setPendingHoldsTime(r.bool("pending_holds_time"));
		e.setBrandColor(r.str("brand_color"));
		e.setLogoVersion(r.lng("logo_version"));
		e.setMapVersion(r.lng("map_version"));
		e.setChatMode(r.str("chat_mode"));
		e.setRegistrationOpens(r.date("registration_opens"));
		e.setRegistrationCloses(r.date("registration_closes"));
		return e;
	}

	@Override
	protected void link(List<Fresh<Event>> fresh) {
		Map<Long, UserAccount> owners = Daos.accounts.byIds(refIds(fresh, "owner_id"));
		for (Fresh<Event> f : fresh) {
			f.object().setOwner(owners.get(f.ref("owner_id")));
		}
	}

	public Optional<Event> findBySlug(String slug) {
		return selectFirst("where slug = ?", slug);
	}

	/** The first event (the demo event). */
	public Optional<Event> first() {
		return selectFirst("order by id limit 1");
	}

	public List<Event> byOwner(Long ownerId) {
		return select("where owner_id = ? order by start_date desc, id desc", ownerId);
	}

	public Optional<Image> image(Long eventId, ImageKind kind) {
		String prefix = kind.columnPrefix;
		return Db.first("select " + prefix + "_bytes as bytes, " + prefix + "_content_type as content_type from expo_EVENT_event where id = ? and "
				+ prefix + "_bytes is not null", r -> new Image(r.bytes("bytes"), r.str("content_type")), eventId);
	}

	/** Save the image and its cache version together, even when two uploads arrive in the same tick. */
	public long saveImage(Long eventId, ImageKind kind, byte[] bytes, String contentType, long now) {
		String prefix = kind.columnPrefix;
		String version = prefix + "_version";
		return Db.tx(() -> {
			Db.update("update expo_EVENT_event set " + prefix + "_bytes = ?, " + prefix + "_content_type = ?, "
					+ version + " = greatest(?, coalesce(" + version + " + 1, ?)) where id = ?", bytes, contentType, now, now, eventId);
			return Db.first("select " + version + " from expo_EVENT_event where id = ?", r -> r.lng(1), eventId).orElseThrow();
		});
	}

	public void removeImage(Long eventId, ImageKind kind) {
		String prefix = kind.columnPrefix;
		Db.update("update expo_EVENT_event set " + prefix + "_bytes = null, " + prefix + "_content_type = null, "
				+ prefix + "_version = null where id = ?", eventId);
	}

	/**
	 * Row lock on the event until the transaction ends. Every scheduling write takes it first, so availability checks
	 * and the final insert/update run one at a time per event (no double booking of people or tables).
	 */
	public Event lock(Long id) {
		Db.list("select id from expo_EVENT_event where id = ? for update", r -> r.lng(1), id);
		return find(id);
	}
}
