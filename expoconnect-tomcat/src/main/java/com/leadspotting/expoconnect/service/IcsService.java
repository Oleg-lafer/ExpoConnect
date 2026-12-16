package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;


import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;

/**
 * iCalendar: a single meeting (.ics download, spec 8.2) and a person's whole calendar as a subscription feed that
 * Outlook, Apple Calendar and Google Calendar refresh by themselves (spec 8.2 / US-017, one-way, no account needed).
 */
public final class IcsService {

	private IcsService() {
	}


	private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

	public static String ics(Meeting m, Participant viewer) {
		List<String> lines = header("METHOD:PUBLISH");
		lines.addAll(event(m, viewer));
		lines.add("END:VCALENDAR");
		return fold(lines);
	}

	/** Every meeting this person is in (agreed, plus recent cancellations so calendar apps remove them). */
	public static String feed(Participant p, List<Meeting> meetings, Instant now) {
		List<String> lines = header("METHOD:PUBLISH");
		lines.add("X-WR-CALNAME:" + esc(p.getEvent().getName() + " · ExpoConnect"));
		lines.add("X-WR-TIMEZONE:" + p.getEvent().getTimezone());
		lines.add("REFRESH-INTERVAL;VALUE=DURATION:PT15M");
		lines.add("X-PUBLISHED-TTL:PT15M");
		for (Meeting m : meetings) {
			boolean agreed = m.occupiesSlot() || m.getStatus() == MeetingStatus.NO_SHOW;
			boolean recentlyCancelled = m.getStatus() == MeetingStatus.CANCELLED && m.getUpdatedAt() != null
					&& m.getUpdatedAt().isAfter(now.minusSeconds(14 * 86400));
			if ((agreed && m.attends(p)) || (recentlyCancelled && (m.involves(p) || m.guest(p).isPresent()))) {
				lines.addAll(event(m, p));
			}
		}
		lines.add("END:VCALENDAR");
		return fold(lines);
	}

	private static List<String> header(String method) {
		List<String> lines = new ArrayList<>();
		lines.add("BEGIN:VCALENDAR");
		lines.add("VERSION:2.0");
		lines.add("PRODID:-//LeadSpotting//ExpoConnect B2B//EN");
		lines.add("CALSCALE:GREGORIAN");
		lines.add(method);
		return lines;
	}

	private static List<String> event(Meeting m, Participant viewer) {
		String with = m.otherSideName(viewer);
		String company = m.involves(viewer) ? " (" + m.counterpartOf(viewer).getOrganization().getName() + ")" : "";
		String location;
		if (m.getResource() != null) {
			location = "Table " + m.getResource().getCode() + ", " + m.getResource().getZone() + ", " + m.getEvent().getVenue();
		} else if (m.getLocationLabel() != null) {
			location = "Booth " + m.getLocationLabel() + ", " + m.getEvent().getVenue();
		} else if (m.isTableWaitlisted()) {
			location = "Table to be assigned, " + m.getEvent().getVenue();
		} else {
			location = "Online";
		}
		String status = switch (m.getStatus()) {
			case CANCELLED, DECLINED, EXPIRED -> "CANCELLED";
			case PENDING -> "TENTATIVE";
			case RESCHEDULE_PROPOSED -> m.isPreviouslyConfirmed() ? "CONFIRMED" : "TENTATIVE";
			default -> "CONFIRMED";
		};
		List<String> lines = new ArrayList<>();
		lines.add("BEGIN:VEVENT");
		lines.add("UID:meeting-" + m.getId() + "@expoconnect.leadspotting");
		lines.add("DTSTAMP:" + UTC.format(m.getUpdatedAt() == null ? Instant.now() : m.getUpdatedAt()));
		lines.add("DTSTART:" + UTC.format(m.getStartAt()));
		lines.add("DTEND:" + UTC.format(m.getEndAt()));
		lines.add("SEQUENCE:" + m.getVersion());
		lines.add("SUMMARY:" + esc("Meeting: " + with + company));
		lines.add("DESCRIPTION:" + esc((m.getSubject() == null ? "" : m.getSubject() + "\n") + m.getEvent().getName()
				+ (m.getStatus() == MeetingStatus.PENDING ? "\nAwaiting confirmation" : "")));
		lines.add("LOCATION:" + esc(location));
		lines.add("STATUS:" + status);
		lines.add("END:VEVENT");
		return lines;
	}

	/** Lines longer than 75 octets are folded (RFC 5545 3.1). */
	private static String fold(List<String> lines) {
		StringBuilder sb = new StringBuilder();
		for (String line : lines) {
			String rest = line;
			boolean first = true;
			while (rest.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 74) {
				int cut = 0;
				int bytes = 0;
				while (cut < rest.length()) {
					int len = String.valueOf(rest.charAt(cut)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
					if (bytes + len > (first ? 74 : 73)) {
						break;
					}
					bytes += len;
					cut++;
				}
				sb.append(first ? "" : " ").append(rest, 0, cut).append("\r\n");
				rest = rest.substring(cut);
				first = false;
			}
			sb.append(first ? "" : " ").append(rest).append("\r\n");
		}
		return sb.toString();
	}

	private static String esc(String s) {
		return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n");
	}
}
