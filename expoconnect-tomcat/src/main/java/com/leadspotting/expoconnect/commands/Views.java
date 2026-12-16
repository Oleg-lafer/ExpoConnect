package com.leadspotting.expoconnect.commands;

import java.util.List;

/** JSON shapes returned by the API (Java records are serialized as plain objects). */
public final class Views {

	private Views() {
	}

	public record CategoryView(Long id, String code, String name, String color) {
	}

	public record OrgView(Long id, String name, String country, String city, String type, String employeeRange, String booth, String website,
			String description, List<CategoryView> categories, List<String> targetMarkets, String color, String initials, String logoUrl,
			List<String> products) {
	}

	public record PersonView(Long id, String fullName, String title, String type, String country, List<String> languages, String color,
			String initials, OrgView organization, List<CategoryView> interests, String businessNeed, String linkedinUsername,
			String linkedinUrl, boolean companyAdmin) {
	}

	/** Compact person used inside meetings and lists. */
	public record PersonBrief(Long id, String fullName, String title, String type, String color, String initials, Long orgId, String orgName,
			String orgColor, String booth, String country, String orgLogoUrl) {
	}

	/** brandColor / logoUrl: the organizer's branding (null = LeadSpotting look); mapUrl: the venue map, if uploaded. */
	public record EventView(Long id, String name, String venue, String city, String country, String startDate, String endDate, List<String> days,
			String timezone, String dayStart, String dayEnd, int slotMinutes, int defaultDurationMinutes, List<Integer> durations,
			List<CategoryView> categories, String slug, String status, String description, boolean registrationOpen, String brandColor,
			String logoUrl, String mapUrl, boolean pendingHoldsTime, String chatMode, String registrationOpens, String registrationCloses,
			String registrationState) {
	}

	public record ProposalView(String date, String start, String end, int startMinutes, int endMinutes, boolean byMe, String byName) {
	}

	/** notes: may keep a private note / rating / lead on it. addGuest: may invite someone else to join. */
	public record Actions(boolean accept, boolean decline, boolean cancel, boolean reschedule, boolean checkIn, boolean addGuest, boolean notes) {
	}

	/** Someone else in a group meeting; accepted = said yes (otherwise still invited). */
	public record GuestView(PersonBrief person, boolean accepted, String addedByName, boolean checkedIn) {
	}

	/** Where on the venue map (percent of the map's width / height). */
	public record PinView(double x, double y, String label) {
	}

	/**
	 * role: REQUESTER / RECIPIENT (the two sides), GUEST (invited to join) or ORGANIZER (staff looking at it).
	 * locationType TABLE / BOOTH / ONLINE / WAITLIST (confirmed, waiting for a free table).
	 */
	public record MeetingView(Long id, String status, String date, String start, String end, int startMinutes, int endMinutes, String startAt,
			String endAt, int durationMinutes, String subject, String message, String locationType, String locationCode, String locationZone,
			String locationText, String role, PersonBrief requester, PersonBrief recipient, PersonBrief counterpart, boolean awaitingMe,
			boolean awaitingThem, boolean previouslyConfirmed, ProposalView proposal, String expiresAtLocal, String cancelReason,
			String checkedInMe, String checkedInThem, Actions actions, String createdAtLocal, List<ConflictView> conflicts,
			List<GuestView> guests, boolean viaCompany, PinView pin, Integer myRating, boolean hasNotes, String bookedByName) {
	}

	/** A clash on a meeting. level: BLOCK (cannot accept), CONFIRM (accept only after confirming), INFO (heads-up). */
	public record ConflictView(String code, String level, String text, Long meetingId) {
	}

	public record HistoryView(String action, String fromStatus, String toStatus, String actorName, String at, String oldStart, String newStart,
			String note) {
	}

	/** kind: BUSY (blocked time) or OPEN ("open to meet"). */
	public record BlockView(Long id, String date, String start, String end, int startMinutes, int endMinutes, String reason, String kind) {
	}

	public record BusyView(String date, String start, String end, int startMinutes, int endMinutes) {
	}

	public record RuleView(String date, String start, String end, boolean available) {
	}
}
