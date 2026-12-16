package com.leadspotting.expoconnect.commands;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.integration.GoogleCalendarService;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.AvailabilityRule;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.Interval;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.web.Call;

/** Calendar data, shared free slots, personal meeting hours and blocked times. */
public final class CalendarCommands {

	private CalendarCommands() {
	}

	/** kind: BUSY (default, blocked time) or OPEN ("open to meet"). */
	public record BlockInput(String date, String start, String end, String reason, String kind) {
	}

	/** GetCalendar from, to: everything the calendar page needs for the date range [from, to] (event-local dates). */
	public static Object calendar(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		LocalDate fromDay = parse(c.str("from"));
		LocalDate toDay = parse(c.str("to"));
		if (toDay.isBefore(fromDay) || toDay.isAfter(fromDay.plusDays(62))) {
			throw ApiException.badRequest("validation");
		}
		Instant start = EventTime.midnight(e, fromDay);
		Instant end = EventTime.midnight(e, toDay.plusDays(1));
		ZonedDateTime now = EventTime.local(e, App.now());
		List<Views.BusyView> googleBusy = new ArrayList<>();
		for (Interval i : GoogleCalendarService.busy(me.getId(), start, end)) {
			googleBusy.add(new Views.BusyView(EventTime.localDate(e, i.start()).toString(), EventTime.hhmm(e, i.start()), EventTime.hhmm(e, i.end()),
					EventTime.minutesOfDay(e, i.start()), EventTime.localDate(e, i.end()).equals(EventTime.localDate(e, i.start()))
							? EventTime.minutesOfDay(e, i.end()) : 24 * 60));
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("timezone", e.getTimezone());
		out.put("today", now.toLocalDate().toString());
		out.put("nowMinutes", now.getHour() * 60 + now.getMinute());
		out.put("dayStart", e.getDayStart().format(EventTime.HHMM));
		out.put("dayEnd", e.getDayEnd().format(EventTime.HHMM));
		out.put("eventDays", e.days().stream().map(LocalDate::toString).toList());
		out.put("meetings", Daos.meetings.forParticipantBetween(me.getId(), start, end).stream().map(m -> ViewMapper.meeting(m, me, c.lang())).toList());
		out.put("blocks", Daos.blocks.overlapping(me.getId(), start, end).stream().map(ViewMapper::block).toList());
		out.put("googleBusy", googleBusy);
		out.put("google", Map.of("enabled", GoogleCalendarService.isEnabled(), "connected", GoogleCalendarService.isConnected(me.getId())));
		return out;
	}

	/** GetAvailability [with] [date] [duration] [exclude] [company]: slots when both I and {@code with} are free; all event days unless {@code date}. */
	public static Object availability(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		String date = c.str("date");
		int duration = c.integer("duration", 30);
		Long company = c.lng("company");
		if (company != null) {
			// "meet the company": times when I and at least one of its people are free
			List<Participant> members = SchedulingService.companyMembers(e, company);
			if (members.isEmpty()) {
				throw ApiException.notFound("Company");
			}
			List<Map<String, Object>> out = new ArrayList<>();
			for (LocalDate d : date == null ? e.days() : List.of(parse(date))) {
				if (e.isEventDay(d)) {
					out.add(Map.of("date", d.toString(), "slots",
							SchedulingService.markFullTables(e, d, duration, AvailabilityService.companySlots(me, members, d, duration))));
				}
			}
			return Map.of("days", out, "members", members.size());
		}
		Participant other = null;
		Long withId = c.lng("with");
		if (withId != null) {
			other = Daos.participants.get(withId).orElseThrow(() -> ApiException.notFound("Participant"));
			if (!other.getEvent().getId().equals(e.getId())) {
				throw ApiException.notFound("Participant");
			}
		}
		List<Map<String, Object>> out = new ArrayList<>();
		for (LocalDate d : date == null ? e.days() : List.of(parse(date))) {
			if (!e.isEventDay(d)) {
				continue;
			}
			var slots = AvailabilityService.sharedSlots(me, other, d, duration, c.lng("exclude"));
			out.add(Map.of("date", d.toString(), "slots", other == null ? slots : SchedulingService.markFullTables(e, d, duration, slots)));
		}
		return Map.of("days", out);
	}

	/**
	 * GetAvailabilityAt date, time, [duration], ids (comma separated): is each of these people free at one time? For the
	 * "invite" list, so busy people are marked before you pick them. Only free/busy, never what they are busy with.
	 */
	public static Object freeAt(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		Instant start = EventTime.toInstant(e, c.str("date"), c.str("time"));
		Instant end = start.plusSeconds(c.integer("duration", 30) * 60L);
		List<Long> ids = Arrays.stream(c.str("ids", "").split(",")).map(String::trim).filter(s -> s.matches("\\d+")).map(Long::valueOf).distinct()
				.limit(60).toList();
		List<Map<String, Object>> out = new ArrayList<>();
		for (Long id : ids) {
			Participant p = Daos.participants.find(id);
			if (p == null || !p.getEvent().getId().equals(e.getId()) || (!p.isApproved() && !p.getId().equals(me.getId()))) {
				continue;
			}
			var problem = AvailabilityService.check(p, start, end, null);
			out.add(Map.of("id", id, "free", problem.isEmpty(), "reason", problem.map(x -> x.code()).orElse("")));
		}
		return out;
	}

	/** GetAvailabilityRules: my meeting hours per event day. */
	public static Object rules(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		List<Views.RuleView> out = new ArrayList<>();
		for (LocalDate d : e.days()) {
			AvailabilityRule r = Daos.rules.byParticipantAndDay(me.getId(), d).orElse(null);
			out.add(r == null
					? new Views.RuleView(d.toString(), e.getDayStart().format(EventTime.HHMM), e.getDayEnd().format(EventTime.HHMM), true)
					: new Views.RuleView(d.toString(), r.getStartTime().format(EventTime.HHMM), r.getEndTime().format(EventTime.HHMM), r.isAvailable()));
		}
		return out;
	}

	/** SaveAvailabilityRules, Data [{date, start, end, available}, …]. */
	public static Object saveRules(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		for (Views.RuleView v : c.data(Views.RuleView[].class)) {
			LocalDate d = parse(v.date());
			if (!e.isEventDay(d)) {
				throw ApiException.badRequest("notEventDay");
			}
			LocalTime start;
			LocalTime end;
			try {
				start = LocalTime.parse(v.start());
				end = LocalTime.parse(v.end());
			} catch (DateTimeParseException | NullPointerException ex) {
				throw ApiException.badRequest("invalidDateTime");
			}
			if (!end.isAfter(start)) {
				throw ApiException.badRequest("invalidDateTime");
			}
			AvailabilityRule r = Daos.rules.byParticipantAndDay(me.getId(), d).orElseGet(() -> new AvailabilityRule(me, d, start, end, v.available()));
			r.setStartTime(start);
			r.setEndTime(end);
			r.setAvailable(v.available());
			Daos.rules.save(r);
		}
		return rules(c);
	}

	/** AddBlock, Data {date, start, end, reason, kind}. */
	public static Object addBlock(Call c) {
		Participant me = c.me();
		Event e = me.getEvent();
		BlockInput body = c.data(BlockInput.class);
		Instant start = EventTime.toInstant(e, body.date(), body.start());
		Instant end = EventTime.toInstant(e, body.date(), body.end());
		if (!end.isAfter(start)) {
			throw ApiException.badRequest("invalidDateTime");
		}
		String reason = body.reason() == null || body.reason().isBlank() ? null : body.reason().trim();
		String kind = AvailabilityBlock.OPEN.equalsIgnoreCase(body.kind() == null ? "" : body.kind().trim()) ? AvailabilityBlock.OPEN : AvailabilityBlock.BUSY;
		if (AvailabilityBlock.OPEN.equals(kind) && (start.isBefore(EventTime.dayStart(e, EventTime.localDate(e, start)))
				|| end.isAfter(EventTime.dayEnd(e, EventTime.localDate(e, start))))) {
			// "open to meet" can widen my own hours, never the event's
			throw new ApiException(HttpStatus.BAD_REQUEST, "outsideEventHours",
					Map.of("start", e.getDayStart().format(EventTime.HHMM), "end", e.getDayEnd().format(EventTime.HHMM)));
		}
		return ViewMapper.block(Daos.blocks.insert(new AvailabilityBlock(me, start, end, reason, kind)));
	}

	/** DeleteBlock id. */
	public static Object deleteBlock(Call c) {
		Participant me = c.me();
		AvailabilityBlock b = Daos.blocks.get(c.id("id")).orElseThrow(() -> ApiException.notFound("Block"));
		if (!b.getParticipant().getId().equals(me.getId())) {
			throw ApiException.notFound("Block");
		}
		Daos.blocks.delete(b);
		return null;
	}

	/** GetBlocks: my blocked and "open to meet" times. */
	public static Object blocks(Call c) {
		return Daos.blocks.byParticipant(c.me().getId()).stream().map(ViewMapper::block).toList();
	}

	static LocalDate parse(String s) {
		try {
			return LocalDate.parse(s);
		} catch (DateTimeParseException | NullPointerException ex) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}
}
