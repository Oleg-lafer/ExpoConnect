package com.leadspotting.expoconnect.commands;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.Csv;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.LeadService;
import com.leadspotting.expoconnect.service.LeadService.NoteInput;
import com.leadspotting.expoconnect.web.Call;

/** Meeting notes, ratings and leads (spec 12). Private to the person, their assignee and their company admins. */
public final class LeadCommands {

	private LeadCommands() {
	}

	/** GetMeetingNote id (the meeting): my note on it (note: null if none yet); canRate once the meeting has started. */
	public static Object note(Call c) {
		Participant me = c.me();
		Map<String, Object> out = new LinkedHashMap<>();
		MeetingNote n = LeadService.mine(me, c.id("id")).orElse(null);
		out.put("note", n == null ? null : view(n, me));
		out.put("canRate", true);
		return out;
	}

	/**
	 * SaveMeetingNote id (the meeting), Data {rating, interest, notes, discoveredInterests, followUp, followUpDate,
	 * leadStatus, estimatedValue, currency, assigneeId}.
	 */
	public static Object saveNote(Call c) {
		Participant me = c.me();
		return view(LeadService.save(me, c.id("id"), c.data(NoteInput.class)), me);
	}

	/**
	 * GetLeads [scope = mine | company] [status] [due]: mine = owned by or assigned to me; company = every lead of my
	 * company (company admins). status filters by lead status; due = only follow-ups due.
	 */
	public static Object list(Call c) {
		Participant me = c.me();
		String status = c.str("status");
		boolean due = c.flag("due");
		List<MeetingNote> all = leads(me, c.str("scope", "mine"));
		LocalDate today = EventTime.localDate(me.getEvent(), App.now());
		Map<String, Long> counts = new LinkedHashMap<>();
		for (LeadStatus s : LeadStatus.values()) {
			counts.put(s.name(), all.stream().filter(n -> n.getLeadStatus() == s).count());
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("counts", counts);
		out.put("due", all.stream().filter(n -> LeadService.isDue(n, today)).count());
		out.put("total", all.size());
		out.put("items", all.stream()
				.filter(n -> status == null || status.isBlank() || n.getLeadStatus().name().equalsIgnoreCase(status))
				.filter(n -> !due || LeadService.isDue(n, today))
				.map(n -> view(n, me)).toList());
		return out;
	}

	/** UpdateLead id (the lead), Data {interest, followUp, followUpDate, leadStatus, estimatedValue, currency, assigneeId, …}. */
	public static Object update(Call c) {
		Participant me = c.me();
		return view(LeadService.update(me, c.id("id"), c.data(NoteInput.class)), me);
	}

	/** ExportLeads [scope = mine | company] [format = "" | hubspot | salesforce]: leads as CSV (or in a CRM's import format). */
	public static Object export(Call c) {
		Participant me = c.me();
		String scope = c.str("scope", "mine");
		String format = c.str("format", "");
		boolean company = "company".equals(scope);
		List<MeetingNote> all = leads(me, scope);
		Event e = me.getEvent();
		if ("hubspot".equals(format) || "salesforce".equals(format)) {
			if (company) {
				AuditService.log(me, "export.companyLeads", "company", me.getOrganization().getId(), me.getOrganization().getName(), format);
			}
			return crm(format, all, e).download((company ? "company-leads-" : "my-leads-") + format + ".csv");
		}
		Csv csv = new Csv();
		csv.row("Meeting date", "Time", "Met with", "Their company", "Country", "Subject", "Owner", "Assigned to", "Rating", "Interest", "Lead status",
				"Follow-up", "Follow-up date", "Estimated value", "Currency", "Interests discovered", "Notes");
		for (MeetingNote n : all) {
			Meeting m = n.getMeeting();
			Participant other = otherSide(m, n.getOwner());
			csv.row(EventTime.localDate(e, m.getStartAt()).toString(), EventTime.hhmm(e, m.getStartAt()), other.getFullName(),
					other.getOrganization().getName(), other.getCountry(), m.getSubject(), n.getOwner().getFullName(), n.getAssignee().getFullName(),
					n.getRating() == null ? "" : String.valueOf(n.getRating()), n.getInterest() == null ? "" : n.getInterest().name(),
					n.getLeadStatus().name(), n.getFollowUp(), n.getFollowUpDate() == null ? "" : n.getFollowUpDate().toString(),
					n.getEstimatedValue() == null ? "" : String.valueOf(n.getEstimatedValue()), n.getCurrency(), n.getDiscoveredInterests(), n.getNotes());
		}
		if (company) {
			AuditService.log(me, "export.companyLeads", "company", me.getOrganization().getId(), me.getOrganization().getName(), all.size() + " leads");
		}
		return csv.download(company ? "company-leads.csv" : "my-leads.csv");
	}

	private static List<MeetingNote> leads(Participant me, String scope) {
		return "company".equals(scope) ? LeadService.companyLeads(me) : LeadService.myLeads(me);
	}

	/**
	 * Leads in the import format of a CRM (spec 12.3): HubSpot contacts/leads or Salesforce leads. Contact details are
	 * included because every lead comes from an agreed meeting (the same rule as on screen).
	 */
	private static Csv crm(String format, List<MeetingNote> all, Event e) {
		Csv csv = new Csv();
		boolean hubspot = "hubspot".equals(format);
		if (hubspot) {
			csv.row("First Name", "Last Name", "Email", "Company Name", "Job Title", "Country/Region", "Lead Status", "Lead Source", "Message");
		} else {
			csv.row("FirstName", "LastName", "Company", "Title", "Email", "Country", "LeadSource", "Status", "Rating", "Description");
		}
		for (MeetingNote n : all) {
			Participant other = otherSide(n.getMeeting(), n.getOwner());
			String[] name = other.getFullName().trim().split("\\s+", 2);
			String first = name[0];
			String last = name.length > 1 ? name[1] : name[0];
			String description = String.join(" | ", Stream.of(n.getNotes(), n.getFollowUp() == null ? null : "Next: " + n.getFollowUp(),
					n.getEstimatedValue() == null ? null : "Value: " + n.getEstimatedValue() + " " + (n.getCurrency() == null ? "" : n.getCurrency()),
					"Met at " + e.getName() + " on " + EventTime.localDate(e, n.getMeeting().getStartAt()) + " by " + n.getOwner().getFullName())
					.filter(s -> s != null && !s.isBlank()).toList());
			if (hubspot) {
				String status = switch (n.getLeadStatus()) {
					case NEW -> "NEW";
					case IN_PROGRESS -> "IN_PROGRESS";
					case OPPORTUNITY -> "OPEN_DEAL";
					case CLOSED -> "CONNECTED";
					case NOT_RELEVANT -> "UNQUALIFIED";
				};
				csv.row(first, last, other.getEmail(), other.getOrganization().getName(), other.getTitle(), other.getCountry(), status,
						"ExpoConnect: " + e.getName(), description);
			} else {
				String status = switch (n.getLeadStatus()) {
					case NEW -> "Open - Not Contacted";
					case IN_PROGRESS, OPPORTUNITY -> "Working - Contacted";
					case CLOSED -> "Closed - Converted";
					case NOT_RELEVANT -> "Closed - Not Converted";
				};
				String rating = n.getInterest() == null ? "" : switch (n.getInterest()) {
					case HIGH -> "Hot";
					case MEDIUM -> "Warm";
					case LOW -> "Cold";
				};
				csv.row(first, last, other.getOrganization().getName(), other.getTitle(), other.getEmail(), other.getCountry(), "Trade Show", status,
						rating, description);
			}
		}
		return csv;
	}

	/** The person met: the other side, or (when the owner was a guest) the side that isn't a colleague. */
	static Participant otherSide(Meeting m, Participant owner) {
		if (m.involves(owner)) {
			return m.counterpartOf(owner);
		}
		return owner.isColleagueOf(m.getRequester()) ? m.getRecipient() : m.getRequester();
	}

	private static Map<String, Object> view(MeetingNote n, Participant me) {
		Meeting m = n.getMeeting();
		Event e = m.getEvent();
		LocalDate today = EventTime.localDate(e, App.now());
		boolean owner = n.getOwner().getId().equals(me.getId());
		Map<String, Object> v = new LinkedHashMap<>();
		v.put("id", n.getId());
		v.put("meetingId", m.getId());
		v.put("date", EventTime.localDate(e, m.getStartAt()).toString());
		v.put("start", EventTime.hhmm(e, m.getStartAt()));
		v.put("end", EventTime.hhmm(e, m.getEndAt()));
		v.put("subject", m.getSubject());
		v.put("meetingStatus", m.getStatus().name());
		v.put("with", ViewMapper.brief(otherSide(m, n.getOwner())));
		v.put("owner", ViewMapper.brief(n.getOwner()));
		v.put("assignee", ViewMapper.brief(n.getAssignee()));
		v.put("rating", n.getRating());
		v.put("interest", n.getInterest() == null ? null : n.getInterest().name());
		v.put("notes", n.getNotes());
		v.put("discoveredInterests", n.getDiscoveredInterests());
		v.put("followUp", n.getFollowUp());
		v.put("followUpDate", n.getFollowUpDate() == null ? null : n.getFollowUpDate().toString());
		v.put("followUpDue", LeadService.isDue(n, today));
		v.put("leadStatus", n.getLeadStatus().name());
		v.put("estimatedValue", n.getEstimatedValue());
		v.put("currency", n.getCurrency() == null ? null : n.getCurrency().toUpperCase(Locale.ROOT));
		v.put("updatedAt", ViewMapper.local(e, n.getUpdatedAt()));
		v.put("mine", owner);
		v.put("canAssign", owner || (me.isCompanyAdmin() && me.isColleagueOf(n.getOwner())));
		return v;
	}
}
