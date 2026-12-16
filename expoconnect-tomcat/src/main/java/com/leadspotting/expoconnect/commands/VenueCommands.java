package com.leadspotting.expoconnect.commands;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.dao.EventDao.Image;
import com.leadspotting.expoconnect.dao.EventDao.ImageKind;
import com.leadspotting.expoconnect.dao.OrganizationDao.Logo;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.ProfileService;
import com.leadspotting.expoconnect.service.QrCodes;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.FileResult;

/**
 * Event branding (logo, US-016), the venue map with tables and booths on it (spec 9.3), the printable QR codes that let
 * people check in at their table (spec 11.1), and the images themselves (event logo, venue map, company logos).
 */
public final class VenueCommands {

	private static final int MAX_LOGO = 512 * 1024;
	private static final int MAX_MAP = 3 * 1024 * 1024;
	/** Images carry their version in the address, so browsers may keep them a long time. */
	private static final int IMAGE_CACHE_SECONDS = 30 * 24 * 3600;

	private VenueCommands() {
	}

	public record ImageInput(String dataUrl) {
	}

	/** Where to put one pin: kind TABLE (id = table id) or BOOTH (id = company id); x / y in percent, both null = remove. */
	public record Pin(String kind, Long id, Double x, Double y) {
	}

	// ---------------------------------------------------------------- images (public: an image tag can't send the sign-in token)

	/** GetEventLogo Id, [v]: the event's logo, shown on its sign-up page before anyone signs in. */
	public static Object eventLogo(Call c) {
		Image logo = Daos.events.image(imageId(c), ImageKind.LOGO).orElseThrow(() -> ApiException.notFound("Logo"));
		return image(c, logo.contentType(), logo.bytes());
	}

	/** GetVenueMap Id, [v]: the venue map. */
	public static Object map(Call c) {
		Image map = Daos.events.image(imageId(c), ImageKind.MAP).orElseThrow(() -> ApiException.notFound("Map"));
		return image(c, map.contentType(), map.bytes());
	}

	/** GetLogo Id, [v]: a company's logo (Id = company id). */
	public static Object companyLogo(Call c) {
		Logo logo = Daos.organizations.logo(imageId(c)).orElseThrow(() -> ApiException.notFound("Logo"));
		return image(c, logo.contentType(), logo.bytes());
	}

	/** The image addresses handed out by ViewMapper use "Id"; "id" works too. */
	private static Long imageId(Call c) {
		Long id = c.lng("Id");
		return id != null ? id : c.id("id");
	}

	/** SVGs are sent with a sandboxing CSP so scripts inside them never run. */
	private static FileResult image(Call c, String contentType, byte[] bytes) {
		c.response().setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox");
		c.response().setHeader("X-Content-Type-Options", "nosniff");
		return FileResult.inline(contentType, bytes, IMAGE_CACHE_SECONDS);
	}

	// ---------------------------------------------------------------- uploads (organizer)

	/** UploadEventLogo, Data {dataUrl}: PNG, JPEG, WebP or SVG data URL of at most 512 KB. */
	public static Object uploadLogo(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		long version = save(e, ImageKind.LOGO, ProfileService.decodeImage(c.data(ImageInput.class).dataUrl(), MAX_LOGO, "logoTooLarge"));
		AuditService.log(me, "event.logo", "event", e.getId(), e.getName(), null);
		return Map.of("logoUrl", ViewMapper.eventImageUrl("GetEventLogo", e.getId(), version));
	}

	/** RemoveEventLogo. */
	public static Object removeLogo(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		Daos.events.removeImage(e.getId(), ImageKind.LOGO);
		AuditService.log(me, "event.logoRemoved", "event", e.getId(), e.getName(), null);
		return Map.of("removed", true);
	}

	/** UploadVenueMap, Data {dataUrl}: PNG, JPEG, WebP or SVG data URL of at most 3 MB. */
	public static Object uploadMap(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		long version = save(e, ImageKind.MAP, ProfileService.decodeImage(c.data(ImageInput.class).dataUrl(), MAX_MAP, "mapTooLarge"));
		AuditService.log(me, "event.map", "event", e.getId(), e.getName(), null);
		return Map.of("mapUrl", ViewMapper.eventImageUrl("GetVenueMap", e.getId(), version));
	}

	/** RemoveVenueMap. */
	public static Object removeMap(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		Daos.events.removeImage(e.getId(), ImageKind.MAP);
		AuditService.log(me, "event.mapRemoved", "event", e.getId(), e.getName(), null);
		return Map.of("removed", true);
	}

	private static long save(Event e, ImageKind kind, ProfileService.Image img) {
		return Daos.events.saveImage(e.getId(), kind, img.bytes(), img.contentType(), App.clock().millis());
	}

	// ---------------------------------------------------------------- map pins

	/** GetVenue: where tables and booths are on the map (tables, plus one booth per company that has a booth number). */
	public static Object venue(Call c) {
		return venueView(c.me().getEvent());
	}

	/** SaveVenuePins, Data [{kind: TABLE | BOOTH, id, x, y}, …]: place pins (x / y null: remove the pin). */
	public static Object pins(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		Pin[] body = c.data(Pin[].class);
		if (body == null || java.util.Arrays.asList(body).contains(null)) {
			throw ApiException.badRequest("validation");
		}
		for (Pin p : body) {
			Double x = clamp(p.x());
			Double y = clamp(p.y());
			if ((x == null) != (y == null)) {
				throw ApiException.badRequest("validation");
			}
			if ("TABLE".equals(p.kind())) {
				MeetingResource r = Daos.resources.get(p.id()).filter(t -> t.getEvent().getId().equals(e.getId()))
						.orElseThrow(() -> ApiException.notFound("Table"));
				r.setMapX(x);
				r.setMapY(y);
				Daos.resources.update(r);
			} else if ("BOOTH".equals(p.kind())) {
				Organization o = EventSetupService.company(e, p.id());
				o.setMapX(x);
				o.setMapY(y);
				Daos.organizations.update(o);
			} else {
				throw ApiException.badRequest("validation");
			}
		}
		AuditService.log(me, "event.mapPins", "event", e.getId(), e.getName(), body.length + " pins");
		return venueView(e);
	}

	private static Double clamp(Double v) {
		if (v == null) {
			return null;
		}
		if (v.isNaN() || v < 0 || v > 100) {
			throw ApiException.badRequest("validation");
		}
		return Math.round(v * 100) / 100.0;
	}

	private static Map<String, Object> venueView(Event e) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("mapUrl", ViewMapper.mapUrl(e));
		List<Map<String, Object>> tables = new ArrayList<>();
		for (MeetingResource r : Daos.resources.byEvent(e.getId())) {
			Map<String, Object> t = new LinkedHashMap<>();
			t.put("id", r.getId());
			t.put("code", r.getCode());
			t.put("zone", r.getZone());
			t.put("type", r.getType().name());
			t.put("x", r.getMapX());
			t.put("y", r.getMapY());
			tables.add(t);
		}
		out.put("tables", tables);
		List<Map<String, Object>> booths = new ArrayList<>();
		for (Organization o : EventSetupService.companies(e)) {
			if (o.getBooth() == null || o.getBooth().isBlank()) {
				continue;
			}
			Map<String, Object> b = new LinkedHashMap<>();
			b.put("id", o.getId());
			b.put("name", o.getName());
			b.put("booth", o.getBooth());
			b.put("color", o.getColor());
			b.put("x", o.getMapX());
			b.put("y", o.getMapY());
			booths.add(b);
		}
		out.put("booths", booths);
		return out;
	}

	// ---------------------------------------------------------------- QR check-in codes

	/** GetTableQrCodes: one printable card per table, its check-in link and QR code (SVG text). Tables without a code get one. */
	public static Object qr(Call c) {
		Event e = c.staff().getEvent();
		List<Map<String, Object>> out = new ArrayList<>();
		for (MeetingResource r : Daos.resources.byEvent(e.getId())) {
			if (r.getCheckinCode() == null) {
				r.setCheckinCode(EventSetupService.newCheckinCode());
				Daos.resources.update(r);
			}
			String link = EmailService.link("/checkin.html?t=" + r.getCheckinCode());
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", r.getId());
			m.put("code", r.getCode());
			m.put("zone", r.getZone());
			m.put("type", r.getType().name());
			m.put("link", link);
			m.put("svg", QrCodes.svg(link));
			out.add(m);
		}
		return out;
	}

	/** RotateTableQrCode id: a new secret for one table (its printed QR code stops working). */
	public static Object rotate(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		MeetingResource r = Daos.resources.get(c.id("id")).filter(t -> t.getEvent().getId().equals(e.getId()))
				.orElseThrow(() -> ApiException.notFound("Table"));
		r.setCheckinCode(EventSetupService.newCheckinCode());
		Daos.resources.update(r);
		AuditService.log(me, "table.qrRotate", "table", r.getId(), r.getCode(), null);
		return Map.of("id", r.getId(), "link", EmailService.link("/checkin.html?t=" + r.getCheckinCode()));
	}
}
