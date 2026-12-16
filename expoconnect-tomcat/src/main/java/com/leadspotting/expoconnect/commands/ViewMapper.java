package com.leadspotting.expoconnect.commands;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.commands.Views.Actions;
import com.leadspotting.expoconnect.commands.Views.BlockView;
import com.leadspotting.expoconnect.commands.Views.CategoryView;
import com.leadspotting.expoconnect.commands.Views.ConflictView;
import com.leadspotting.expoconnect.commands.Views.GuestView;
import com.leadspotting.expoconnect.commands.Views.HistoryView;
import com.leadspotting.expoconnect.commands.Views.MeetingView;
import com.leadspotting.expoconnect.commands.Views.PinView;
import com.leadspotting.expoconnect.commands.Views.ProposalView;
import com.leadspotting.expoconnect.commands.Views.EventView;
import com.leadspotting.expoconnect.commands.Views.OrgView;
import com.leadspotting.expoconnect.commands.Views.PersonBrief;
import com.leadspotting.expoconnect.commands.Views.PersonView;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.Messages;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.web.Links;

/** Model → JSON view conversion, with times shown in the event's time zone. */
public final class ViewMapper {

	private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
	/** Meeting lengths people can pick, in minutes. */
	public static final List<Integer> DURATIONS = List.of(15, 20, 30, 45, 60);
	/** Who may message whom (spec 10.3). */
	public static final List<String> CHAT_MODES = List.of("CONNECTED", "EVERYONE", "OFF");

	private ViewMapper() {
	}

	public static CategoryView category(Category c, String lang) {
		return new CategoryView(c.getId(), c.getCode(), c.name(lang), c.getColor());
	}

	public static List<CategoryView> categories(Collection<Category> cats, String lang) {
		return cats.stream().sorted(Comparator.comparing(Category::getId)).map(c -> category(c, lang)).toList();
	}

	public static OrgView org(Organization o, String lang) {
		return new OrgView(o.getId(), o.getName(), o.getCountry(), o.getCity(), o.getType() == null ? "SERVICES" : o.getType().name(),
				o.getEmployeeRange(), o.getBooth(), o.getWebsite(), o.getDescription(), categories(o.getCategories(), lang), o.targetMarketList(),
				o.getColor(), initials(o.getName()), logoUrl(o), o.productList());
	}

	/** Company logos are public (an image tag can't send the sign-in token). */
	public static String logoUrl(Organization o) {
		return logoUrl(o.getId(), o.getLogoVersion());
	}

	static String logoUrl(Long organizationId, Long version) {
		return version == null ? null : Links.command("GetLogo", "Id", organizationId, "v", version);
	}

	/** The event's logo is public (shown on its sign-up page). */
	public static String eventLogoUrl(Event e) {
		return eventImageUrl("GetEventLogo", e.getId(), e.getLogoVersion());
	}

	public static String mapUrl(Event e) {
		return eventImageUrl("GetVenueMap", e.getId(), e.getMapVersion());
	}

	static String eventImageUrl(String command, Long eventId, Long version) {
		return version == null ? null : Links.command(command, "Id", eventId, "v", version);
	}

	/** CONNECTED (default), EVERYONE or OFF. */
	public static String chatMode(Event e) {
		return e.getChatMode() == null || !CHAT_MODES.contains(e.getChatMode()) ? "CONNECTED" : e.getChatMode();
	}

	public static PersonView person(Participant p, String lang) {
		return new PersonView(p.getId(), p.getFullName(), p.getTitle(), p.getType().name(), p.getCountry(), p.languageList(), p.getColor(),
				p.initials(), org(p.getOrganization(), lang), categories(p.getInterests(), lang), p.getBusinessNeed(), p.getLinkedinUsername(),
				p.linkedinUrl(), p.isCompanyAdmin());
	}

	public static PersonBrief brief(Participant p) {
		Organization o = p.getOrganization();
		return new PersonBrief(p.getId(), p.getFullName(), p.getTitle(), p.getType().name(), p.getColor(), p.initials(), o.getId(), o.getName(),
				o.getColor(), o.getBooth(), p.getCountry(), logoUrl(o));
	}

	public static EventView event(Event e, List<Category> cats, String lang) {
		boolean he = "he".equals(lang);
		return new EventView(e.getId(), he ? e.getNameHe() : e.getName(), he ? e.getVenueHe() : e.getVenue(), he ? e.getCityHe() : e.getCity(),
				e.getCountry(), e.getStartDate().toString(), e.getEndDate().toString(), e.days().stream().map(LocalDate::toString).toList(),
				e.getTimezone(), e.getDayStart().format(EventTime.HHMM), e.getDayEnd().format(EventTime.HHMM), e.getSlotMinutes(),
				e.getDefaultDurationMinutes(), DURATIONS, categories(cats, lang), e.getSlug(), e.getStatus().name(),
				he && e.getDescriptionHe() != null ? e.getDescriptionHe() : e.getDescription(), e.isRegistrationOpen(), e.getBrandColor(),
				eventLogoUrl(e), mapUrl(e), e.isPendingHoldsTime(), chatMode(e),
				e.getRegistrationOpens() == null ? null : e.getRegistrationOpens().toString(),
				e.getRegistrationCloses() == null ? null : e.getRegistrationCloses().toString(), e.registrationState());
	}

	/** Meetings both sides agreed to: people can keep notes / rate them. */
	private static final java.util.EnumSet<MeetingStatus> NOTABLE = java.util.EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN,
			MeetingStatus.COMPLETED, MeetingStatus.NO_SHOW);

	public static ConflictView conflict(AvailabilityService.Conflict c, String lang) {
		return new ConflictView(c.code(), c.level().name(), Messages.get(lang, c.code(), c.params()), c.meetingId());
	}

	public static MeetingView meeting(Meeting m, Participant viewer, String lang) {
		Event e = m.getEvent();
		Instant now = App.now();
		boolean involved = m.involves(viewer);
		Optional<MeetingGuest> asGuest = involved ? Optional.empty() : m.guest(viewer);
		boolean guest = asGuest.isPresent();
		boolean outsider = !involved && !guest; // event staff, or a company admin looking at a colleague's meeting
		Participant other;
		if (involved) {
			other = m.counterpartOf(viewer);
		} else if (guest) {
			other = viewer.isColleagueOf(m.getRequester()) ? m.getRecipient() : m.getRequester();
		} else {
			other = m.getRecipient();
		}
		String role = outsider ? (viewer.getType().isStaff() ? "ORGANIZER" : "COMPANY") : guest ? "GUEST"
				: m.getRequester().getId().equals(viewer.getId()) ? "REQUESTER" : "RECIPIENT";
		MeetingStatus s = m.getStatus();
		boolean live = !s.isFinal() && m.getEndAt().isAfter(now);
		boolean invitedGuest = guest && !asGuest.get().isAccepted();
		Participant awaiting = m.awaiting();
		boolean awaitingMe = guest ? invitedGuest && live && m.getStartAt().isAfter(now) : awaiting != null && awaiting.getId().equals(viewer.getId());
		boolean awaitingThem = !guest && awaiting != null && !awaitingMe;

		ProposalView proposal = null;
		if (m.getProposedStartAt() != null) {
			proposal = new ProposalView(EventTime.localDate(e, m.getProposedStartAt()).toString(), EventTime.hhmm(e, m.getProposedStartAt()),
					EventTime.hhmm(e, m.getProposedEndAt()), EventTime.minutesOfDay(e, m.getProposedStartAt()),
					EventTime.minutesOfDay(e, m.getProposedEndAt()), m.getProposedBy() != null && m.getProposedBy().getId().equals(viewer.getId()),
					m.getProposedBy() == null ? null : m.getProposedBy().getFullName());
		}

		String locationType = null, code = null, zone = null, text = null;
		PinView pin = null;
		if (m.getResource() != null) {
			locationType = "TABLE";
			code = m.getResource().getCode();
			zone = m.getResource().getZone();
			text = Messages.get(lang, "location.table", Map.of("code", code)) + " · " + zone;
			if (e.getMapVersion() != null && m.getResource().getMapX() != null) {
				pin = new PinView(m.getResource().getMapX(), m.getResource().getMapY(), code);
			}
		} else if (m.getLocationLabel() != null) {
			locationType = "BOOTH";
			code = m.getLocationLabel();
			text = Messages.get(lang, "location.booth", Map.of("code", code));
			Organization boothOrg = code.equals(m.getRecipient().getOrganization().getBooth()) ? m.getRecipient().getOrganization()
					: m.getRequester().getOrganization();
			if (e.getMapVersion() != null && boothOrg.getMapX() != null) {
				pin = new PinView(boothOrg.getMapX(), boothOrg.getMapY(), code);
			}
		} else if (m.isTableWaitlisted() && m.occupiesSlot()) {
			locationType = "WAITLIST";
			text = Messages.get(lang, "location.waitlist", Map.of("pos", SchedulingService.waitlistPosition(m)));
		} else if (m.getLocationPreference() != null && m.getLocationPreference().name().equals("ONLINE")) {
			locationType = "ONLINE";
			text = Messages.get(lang, "location.online");
		}

		boolean attends = involved || (guest && asGuest.get().isAccepted());
		boolean agreed = NOTABLE.contains(s) || (s == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed());
		Actions actions;
		if (guest) {
			actions = new Actions(awaitingMe, awaitingMe, live, false, SchedulingService.canCheckIn(m, viewer, now), false, attends && agreed);
		} else {
			actions = new Actions(awaitingMe, awaitingMe,
					involved && s.canMoveTo(MeetingStatus.CANCELLED) && m.getEndAt().isAfter(now),
					involved && (s == MeetingStatus.PENDING || s == MeetingStatus.CONFIRMED || s == MeetingStatus.RESCHEDULE_PROPOSED)
							&& m.getStartAt().isAfter(now),
					involved && SchedulingService.canCheckIn(m, viewer, now),
					involved && SchedulingService.canAddGuests(m, now),
					involved && agreed);
		}

		Instant checkedMe = null, checkedThem = null;
		if (involved) {
			boolean iAmRequester = m.getRequester().getId().equals(viewer.getId());
			checkedMe = iAmRequester ? m.getRequesterCheckedInAt() : m.getRecipientCheckedInAt();
			checkedThem = iAmRequester ? m.getRecipientCheckedInAt() : m.getRequesterCheckedInAt();
		} else if (guest) {
			checkedMe = asGuest.get().getCheckedInAt();
			checkedThem = other.getId().equals(m.getRequester().getId()) ? m.getRequesterCheckedInAt() : m.getRecipientCheckedInAt();
		}

		List<GuestView> guests = m.getGuests().stream()
				.map(g -> new GuestView(brief(g.getParticipant()), g.isAccepted(), g.getAddedBy() == null ? null : g.getAddedBy().getFullName(),
						g.getCheckedInAt() != null))
				.toList();
		Integer myRating = null;
		boolean hasNotes = false;
		if (attends && agreed) {
			Optional<MeetingNote> note = Daos.notes.byMeetingAndOwner(m.getId(), viewer.getId());
			if (note.isPresent()) {
				myRating = note.get().getRating();
				hasNotes = true;
			}
		}

		return new MeetingView(m.getId(), s.name(), EventTime.localDate(e, m.getStartAt()).toString(), EventTime.hhmm(e, m.getStartAt()),
				EventTime.hhmm(e, m.getEndAt()), EventTime.minutesOfDay(e, m.getStartAt()), EventTime.minutesOfDay(e, m.getEndAt()),
				m.getStartAt().toString(), m.getEndAt().toString(), (int) Duration.between(m.getStartAt(), m.getEndAt()).toMinutes(),
				m.getSubject(), m.getMessage(), locationType, code, zone, text, role, brief(m.getRequester()), brief(m.getRecipient()), brief(other),
				awaitingMe, awaitingThem, m.isPreviouslyConfirmed(), proposal, local(e, m.getExpiresAt()), m.getCancelReason(),
				local(e, checkedMe), local(e, checkedThem), actions, local(e, m.getCreatedAt()),
				involved || guest ? AvailabilityService.conflictsFor(m, viewer).stream().map(c -> conflict(c, lang)).toList() : List.of(),
				guests, m.isViaCompany(), pin, myRating, hasNotes, m.getBookedBy() == null ? null : m.getBookedBy().getFullName());
	}

	public static HistoryView history(MeetingHistory h) {
		Event e = h.getMeeting().getEvent();
		return new HistoryView(h.getAction(), h.getFromStatus() == null ? null : h.getFromStatus().name(),
				h.getToStatus() == null ? null : h.getToStatus().name(), h.getActor() == null ? null : h.getActor().getFullName(), local(e, h.getAt()),
				local(e, h.getOldStartAt()), local(e, h.getNewStartAt()), h.getNote());
	}

	public static BlockView block(AvailabilityBlock b) {
		Event e = b.getParticipant().getEvent();
		return new BlockView(b.getId(), EventTime.localDate(e, b.getStartAt()).toString(), EventTime.hhmm(e, b.getStartAt()),
				EventTime.hhmm(e, b.getEndAt()), EventTime.minutesOfDay(e, b.getStartAt()), EventTime.minutesOfDay(e, b.getEndAt()), b.getReason(),
				b.getKind());
	}

	public static String local(Event e, Instant i) {
		return i == null ? null : EventTime.local(e, i).format(LOCAL);
	}

	private static String initials(String name) {
		if (name == null || name.isBlank()) {
			return "?";
		}
		String[] parts = name.trim().split("\\s+");
		return (parts[0].substring(0, 1) + (parts.length > 1 ? parts[1].substring(0, 1) : "")).toUpperCase();
	}
}
