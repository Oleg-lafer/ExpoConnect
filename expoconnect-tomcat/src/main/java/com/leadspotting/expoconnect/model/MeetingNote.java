package com.leadspotting.expoconnect.model;

import java.time.Instant;
import java.time.LocalDate;



/**
 * One person's private record of a meeting (spec 12.1): rating, interest, notes, follow-up and the lead it became.
 * Only the owner, the colleague it is assigned to and their company admins can read it; organizers only ever
 * see totals (spec 12.2).
 */
public class MeetingNote implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Meeting meeting;
	private Participant owner;
	/** The colleague who follows the lead up (the owner unless a company admin assigned someone else). */
	private Participant assignee;
	/** 1–5 stars, only once the meeting has started. */
	private Integer rating;
	private InterestLevel interest;
	private String notes;
	private String discoveredInterests;
	private String followUp;
	private LocalDate followUpDate;
	private LeadStatus leadStatus = LeadStatus.NEW;
	private Long estimatedValue;
	private String currency;
	private Boolean followUpReminded;
	private Instant createdAt;
	private Instant updatedAt;

	public MeetingNote() {
	}

	public MeetingNote(Meeting meeting, Participant owner, Instant now) {
		this.meeting = meeting;
		this.owner = owner;
		this.assignee = owner;
		this.createdAt = now;
		this.updatedAt = now;
	}

	public Long getId() { return id; }
	public Meeting getMeeting() { return meeting; }
	public Participant getOwner() { return owner; }
	public Participant getAssignee() { return assignee == null ? owner : assignee; }
	public void setAssignee(Participant assignee) { this.assignee = assignee; }
	public Integer getRating() { return rating; }
	public void setRating(Integer rating) { this.rating = rating; }
	public InterestLevel getInterest() { return interest; }
	public void setInterest(InterestLevel interest) { this.interest = interest; }
	public String getNotes() { return notes; }
	public void setNotes(String notes) { this.notes = notes; }
	public String getDiscoveredInterests() { return discoveredInterests; }
	public void setDiscoveredInterests(String discoveredInterests) { this.discoveredInterests = discoveredInterests; }
	public String getFollowUp() { return followUp; }
	public void setFollowUp(String followUp) { this.followUp = followUp; }
	public LocalDate getFollowUpDate() { return followUpDate; }
	public void setFollowUpDate(LocalDate followUpDate) { this.followUpDate = followUpDate; }
	public LeadStatus getLeadStatus() { return leadStatus == null ? LeadStatus.NEW : leadStatus; }
	public void setLeadStatus(LeadStatus leadStatus) { this.leadStatus = leadStatus; }
	public Long getEstimatedValue() { return estimatedValue; }
	public void setEstimatedValue(Long estimatedValue) { this.estimatedValue = estimatedValue; }
	public String getCurrency() { return currency; }
	public void setCurrency(String currency) { this.currency = currency; }
	public boolean isFollowUpReminded() { return Boolean.TRUE.equals(followUpReminded); }
	public void setFollowUpReminded(boolean v) { this.followUpReminded = v; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setMeeting(Meeting meeting) { this.meeting = meeting; }
	public void setOwner(Participant owner) { this.owner = owner; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
