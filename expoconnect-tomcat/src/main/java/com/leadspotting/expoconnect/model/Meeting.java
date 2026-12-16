package com.leadspotting.expoconnect.model;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;



/**
 * A meeting between two participants. A request is simply a meeting in PENDING status
 * (spec keeps meeting_requests and meetings apart; one row keeps the demo simple).
 */
public class Meeting implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Event event;
	private Participant requester;
	private Participant recipient;
	private Instant startAt;
	private Instant endAt;
	private MeetingStatus status;
	private String subject;
	private String message;
	private LocationPreference locationPreference;
	private MeetingResource resource;
	private String locationLabel;
	private Instant createdAt;
	private Instant updatedAt;
	private Instant expiresAt;
	private Instant proposedStartAt;
	private Instant proposedEndAt;
	private Participant proposedBy;
	private boolean previouslyConfirmed;
	private String idempotencyKey;
	private String cancelReason;
	private Instant requesterCheckedInAt;
	private Instant recipientCheckedInAt;
	/** Staff member who booked this meeting on someone's behalf (spec 13.2), if any. */
	private Participant bookedBy;
	/** Notification bookkeeping: reminders and the "request about to expire" warning are sent once. */
	private Boolean reminded24h;
	private Boolean reminded30m;
	private Boolean expiryWarned;
	/** "How was it?" was asked once the meeting ended. */
	private Boolean feedbackAsked;
	/** Confirmed, but no table was free: waiting for one (spec 9.2). Gets the first table that frees up. */
	private Boolean tableWaitlisted;
	private Instant waitlistedAt;
	/** Requested from the company as a whole; the system picked the colleague (spec 5.4 "meet the company"). */
	private Boolean viaCompany;
	/** Extra people in a group meeting (spec 7.1). */
	private Set<MeetingGuest> guests = new LinkedHashSet<>();
	private long version;

	/** One of the two sides (requester or recipient); guests are not. */
	public boolean involves(Participant p) {
		return requester.getId().equals(p.getId()) || recipient.getId().equals(p.getId());
	}

	public Participant counterpartOf(Participant p) {
		return requester.getId().equals(p.getId()) ? recipient : requester;
	}

	public Optional<MeetingGuest> guest(Participant p) {
		return guests.stream().filter(g -> g.getParticipant().getId().equals(p.getId())).findFirst();
	}

	public boolean isAcceptedGuest(Participant p) {
		return guest(p).map(MeetingGuest::isAccepted).orElse(false);
	}

	/** A side of the meeting or a guest who said yes. */
	public boolean attends(Participant p) {
		return involves(p) || isAcceptedGuest(p);
	}

	/** Two sides plus the guests who said yes. */
	public int headcount() {
		return 2 + (int) guests.stream().filter(MeetingGuest::isAccepted).count();
	}

	/** Who the meeting is "with" from p's point of view (both sides' names for a guest). */
	public String otherSideName(Participant p) {
		return involves(p) ? counterpartOf(p).getFullName() : requester.getFullName() + " & " + recipient.getFullName();
	}

	/** Who has to answer next, or null if nobody. */
	public Participant awaiting() {
		if (status == MeetingStatus.PENDING) {
			return recipient;
		}
		if (status == MeetingStatus.RESCHEDULE_PROPOSED && proposedBy != null) {
			return counterpartOf(proposedBy);
		}
		return null;
	}

	/**
	 * True if the meeting really holds its time slot. A counter-proposal on a request that was never
	 * confirmed holds nothing; a proposal to move a confirmed meeting keeps the original slot until accepted.
	 */
	public boolean occupiesSlot() {
		if (status == MeetingStatus.RESCHEDULE_PROPOSED) {
			return previouslyConfirmed;
		}
		return MeetingStatus.OCCUPYING.contains(status);
	}

	public boolean overlaps(Instant from, Instant to) {
		return startAt.isBefore(to) && endAt.isAfter(from);
	}

	public Long getId() { return id; }
	public Event getEvent() { return event; }
	public void setEvent(Event event) { this.event = event; }
	public Participant getRequester() { return requester; }
	public void setRequester(Participant requester) { this.requester = requester; }
	public Participant getRecipient() { return recipient; }
	public void setRecipient(Participant recipient) { this.recipient = recipient; }
	public Instant getStartAt() { return startAt; }
	public void setStartAt(Instant startAt) { this.startAt = startAt; }
	public Instant getEndAt() { return endAt; }
	public void setEndAt(Instant endAt) { this.endAt = endAt; }
	public MeetingStatus getStatus() { return status; }
	public void setStatus(MeetingStatus status) { this.status = status; }
	public String getSubject() { return subject; }
	public void setSubject(String subject) { this.subject = subject; }
	public String getMessage() { return message; }
	public void setMessage(String message) { this.message = message; }
	public LocationPreference getLocationPreference() { return locationPreference; }
	public void setLocationPreference(LocationPreference locationPreference) { this.locationPreference = locationPreference; }
	public MeetingResource getResource() { return resource; }
	public void setResource(MeetingResource resource) { this.resource = resource; }
	public String getLocationLabel() { return locationLabel; }
	public void setLocationLabel(String locationLabel) { this.locationLabel = locationLabel; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
	public Instant getExpiresAt() { return expiresAt; }
	public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
	public Instant getProposedStartAt() { return proposedStartAt; }
	public void setProposedStartAt(Instant proposedStartAt) { this.proposedStartAt = proposedStartAt; }
	public Instant getProposedEndAt() { return proposedEndAt; }
	public void setProposedEndAt(Instant proposedEndAt) { this.proposedEndAt = proposedEndAt; }
	public Participant getProposedBy() { return proposedBy; }
	public void setProposedBy(Participant proposedBy) { this.proposedBy = proposedBy; }
	public boolean isPreviouslyConfirmed() { return previouslyConfirmed; }
	public void setPreviouslyConfirmed(boolean previouslyConfirmed) { this.previouslyConfirmed = previouslyConfirmed; }
	public String getIdempotencyKey() { return idempotencyKey; }
	public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
	public String getCancelReason() { return cancelReason; }
	public void setCancelReason(String cancelReason) { this.cancelReason = cancelReason; }
	public Instant getRequesterCheckedInAt() { return requesterCheckedInAt; }
	public void setRequesterCheckedInAt(Instant requesterCheckedInAt) { this.requesterCheckedInAt = requesterCheckedInAt; }
	public Instant getRecipientCheckedInAt() { return recipientCheckedInAt; }
	public void setRecipientCheckedInAt(Instant recipientCheckedInAt) { this.recipientCheckedInAt = recipientCheckedInAt; }
	public Participant getBookedBy() { return bookedBy; }
	public void setBookedBy(Participant bookedBy) { this.bookedBy = bookedBy; }
	public boolean isReminded24h() { return Boolean.TRUE.equals(reminded24h); }
	public void setReminded24h(boolean v) { this.reminded24h = v; }
	public boolean isReminded30m() { return Boolean.TRUE.equals(reminded30m); }
	public void setReminded30m(boolean v) { this.reminded30m = v; }
	public boolean isExpiryWarned() { return Boolean.TRUE.equals(expiryWarned); }
	public void setExpiryWarned(boolean v) { this.expiryWarned = v; }
	public boolean isFeedbackAsked() { return Boolean.TRUE.equals(feedbackAsked); }
	public void setFeedbackAsked(boolean v) { this.feedbackAsked = v; }
	public boolean isTableWaitlisted() { return Boolean.TRUE.equals(tableWaitlisted); }
	public void setTableWaitlisted(boolean v) { this.tableWaitlisted = v; }
	public Instant getWaitlistedAt() { return waitlistedAt; }
	public void setWaitlistedAt(Instant waitlistedAt) { this.waitlistedAt = waitlistedAt; }
	public boolean isViaCompany() { return Boolean.TRUE.equals(viaCompany); }
	public void setViaCompany(boolean v) { this.viaCompany = v; }
	public Set<MeetingGuest> getGuests() { return guests; }
	public long getVersion() { return version; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setGuests(Set<MeetingGuest> guests) { this.guests = guests; }
	public void setVersion(long version) { this.version = version; }
}
