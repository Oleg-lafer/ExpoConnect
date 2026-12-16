package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.AuditEntry;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.Csv;
import com.leadspotting.expoconnect.web.Call;

/** The event's audit trail for its organizers (spec 17.1). */
public final class AuditCommands {

	private AuditCommands() {
	}

	/**
	 * GetAuditLog [action, q, page, size]: one page of the trail, newest first. action = prefix such as "export" or
	 * "person"; q = text in who / what / details. Answers {items, total, page, size}.
	 */
	public static Object list(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		String action = c.str("action", "").trim();
		String q = c.str("q", "").trim().toLowerCase(Locale.ROOT);
		int page = Math.max(0, c.integer("page", 0));
		int size = Math.max(1, Math.min(c.integer("size", 50), 200));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("items", Daos.audit.search(e.getId(), action, q, page, size).stream().map(a -> view(a, e)).toList());
		out.put("total", Daos.audit.count(e.getId(), action, q));
		out.put("page", page);
		out.put("size", size);
		return out;
	}

	/** ExportAuditLog: the whole trail as audit-log.csv. */
	public static Object export(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		Csv csv = new Csv();
		csv.row("When", "Who", "Action", "What", "Details", "IP");
		for (AuditEntry a : Daos.audit.byEvent(e.getId())) {
			csv.row(ViewMapper.local(e, a.getAt()), a.getActorName(), a.getAction(), a.getTargetName(), a.getDetails(), a.getIp());
		}
		AuditService.log(me, "export.audit", "event", e.getId(), e.getName(), null);
		return csv.download("audit-log.csv");
	}

	static Map<String, Object> view(AuditEntry a, Event e) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", a.getId());
		m.put("at", e == null ? a.getAt().toString() : ViewMapper.local(e, a.getAt()));
		m.put("actor", a.getActorName());
		m.put("action", a.getAction());
		m.put("targetType", a.getTargetType());
		m.put("target", a.getTargetName());
		m.put("details", a.getDetails());
		m.put("ip", a.getIp());
		return m;
	}
}
