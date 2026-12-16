package com.leadspotting.expoconnect.commands;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.CompanyService;
import com.leadspotting.expoconnect.service.Csv;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.LeadService;
import com.leadspotting.expoconnect.service.StatsService;
import com.leadspotting.expoconnect.web.Call;

/** "My company": the team, the company's meetings (admins) and statistics (spec 5.4, 19.2). */
public final class CompanyCommands {

	private CompanyCommands() {
	}

	public record AdminInput(Boolean companyAdmin) {
	}

	/** GetCompany: my company, its people in this event and their meeting counts (admins also see emails and invite links). */
	public static Object team(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		boolean admin = me.isCompanyAdmin() && !me.getType().isStaff();
		Instant now = App.now();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("company", ViewMapper.org(me.getOrganization(), lang));
		out.put("isAdmin", admin);
		out.put("members", CompanyService.team(me).stream().map(p -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("person", ViewMapper.person(p, lang));
			m.put("me", p.getId().equals(me.getId()));
			m.put("companyAdmin", p.isCompanyAdmin());
			m.put("approval", p.getApproval().name());
			m.put("claimed", p.getAccount() != null || p.isDemo());
			if (admin) {
				m.put("email", p.getEmail());
				m.put("inviteLink", p.getAccount() == null && !p.isDemo() ? EventSetupService.inviteLink(p) : null);
			}
			List<Meeting> theirs = Daos.meetings.forParticipant(p.getId()).stream().filter(x -> x.attends(p)).toList();
			m.put("upcoming", theirs.stream().filter(x -> x.occupiesSlot() && x.getEndAt().isAfter(now)).count());
			m.put("pending", theirs.stream().filter(x -> MeetingStatus.OPEN.contains(x.getStatus())).count());
			m.put("held", theirs.stream().filter(x -> x.getStatus() == MeetingStatus.COMPLETED || x.getStatus() == MeetingStatus.CHECKED_IN).count());
			return m;
		}).toList());
		return out;
	}

	/** InviteColleague, Data {fullName, email, title, sendInvite} (company admins): adds a colleague to the event. */
	public static Object invite(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		Participant p = CompanyService.invite(me, c.data(CompanyService.ColleagueInput.class), lang);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("person", ViewMapper.person(p, lang));
		out.put("inviteLink", EventSetupService.inviteLink(p));
		return out;
	}

	/** SetCompanyAdmin id, Data {companyAdmin} (company admins). */
	public static Object setAdmin(Call c) {
		Participant me = c.me();
		Participant p = CompanyService.setAdmin(me, c.id("id"), Boolean.TRUE.equals(c.data(AdminInput.class).companyAdmin()));
		return Map.of("id", p.getId(), "companyAdmin", p.isCompanyAdmin());
	}

	/** RemoveColleague id (company admins; only people without meetings). */
	public static Object remove(Call c) {
		CompanyService.remove(c.me(), c.id("id"));
		return null;
	}

	/** GetCompanyMeetings [day] [member] (company admins): every meeting of the company's people; day = one event day, member = one colleague. */
	public static Object meetings(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		LeadService.requireCompanyAdmin(me);
		Event e = me.getEvent();
		String day = c.str("day");
		LocalDate d = day == null || day.isBlank() ? null : CalendarCommands.parse(day.trim());
		Long member = c.lng("member");
		Map<Long, Meeting> found = new LinkedHashMap<>();
		Map<Long, List<Views.PersonBrief>> colleagues = new LinkedHashMap<>();
		for (Participant p : CompanyService.team(me)) {
			if (member != null && !member.equals(p.getId())) {
				continue;
			}
			for (Meeting m : Daos.meetings.forParticipant(p.getId())) {
				if (d != null && !EventTime.localDate(e, m.getStartAt()).equals(d)) {
					continue;
				}
				found.putIfAbsent(m.getId(), m);
				colleagues.computeIfAbsent(m.getId(), k -> new ArrayList<>()).add(ViewMapper.brief(p));
			}
		}
		return found.values().stream().sorted(Comparator.comparing(Meeting::getStartAt)).map(m -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("meeting", ViewMapper.meeting(m, me, lang));
			row.put("colleagues", colleagues.get(m.getId()));
			return row;
		}).toList();
	}

	/** GetMyStats: my own statistics (any participant). */
	public static Object myStats(Call c) {
		return StatsService.stats(List.of(c.me()), c.lang());
	}

	/** GetCompanyStats (company admins): the whole company's statistics. */
	public static Object companyStats(Call c) {
		Participant me = c.me();
		LeadService.requireCompanyAdmin(me);
		return StatsService.stats(CompanyService.team(me), c.lang());
	}

	/** ExportCompanyMeetings (company admins): the company's meetings as CSV. */
	public static Object exportMeetings(Call c) {
		Participant me = c.me();
		LeadService.requireCompanyAdmin(me);
		Event e = me.getEvent();
		Csv csv = new Csv();
		csv.row("Date", "Start", "End", "Status", "Our people", "Met with", "Their company", "Country", "Location", "Subject");
		Map<Long, Meeting> all = new LinkedHashMap<>();
		Map<Long, List<String>> ours = new LinkedHashMap<>();
		for (Participant p : CompanyService.team(me)) {
			for (Meeting m : Daos.meetings.forParticipant(p.getId())) {
				all.putIfAbsent(m.getId(), m);
				ours.computeIfAbsent(m.getId(), k -> new ArrayList<>()).add(p.getFullName());
			}
		}
		all.values().stream().sorted(Comparator.comparing(Meeting::getStartAt)).forEach(m -> {
			Participant other = me.isColleagueOf(m.getRequester()) ? m.getRecipient() : m.getRequester();
			String where = m.getResource() != null ? m.getResource().getCode() + " · " + m.getResource().getZone()
					: m.getLocationLabel() != null ? "Booth " + m.getLocationLabel() : "";
			csv.row(EventTime.localDate(e, m.getStartAt()).toString(), EventTime.hhmm(e, m.getStartAt()), EventTime.hhmm(e, m.getEndAt()),
					m.getStatus().name(), String.join("; ", ours.get(m.getId())), other.getFullName(), other.getOrganization().getName(), other.getCountry(),
					where, m.getSubject());
		});
		AuditService.log(me, "export.companyMeetings", "company", me.getOrganization().getId(), me.getOrganization().getName(), null);
		return csv.download("company-meetings.csv");
	}
}
