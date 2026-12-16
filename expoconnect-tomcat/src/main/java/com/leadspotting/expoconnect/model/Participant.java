package com.leadspotting.expoconnect.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.leadspotting.expoconnect.db.Entity;

/**
 * A person registered to an event (spec: event_participants + users). Their sectors of interest are in
 * participant_interest (save with ParticipantDao.saveInterests). The arrival fields are saved on their own
 * (ParticipantDao.saveArrival), so a profile edit can't undo an arrival marked at the desk in the meantime.
 */
public class Participant implements Entity {

	private Long id;
	private Event event;
	private Organization organization;
	private String fullName;
	private String title;
	private String email;
	private ParticipantType type;
	private String country;
	/** Comma separated, e.g. "English,Hebrew". */
	private String languages;
	private String businessNeed;
	/** LinkedIn username (the part after linkedin.com/in/). Empty for the fictional demo people. */
	private String linkedinUsername;
	private String color;
	/** Featured on the demo login screen (lower = first); null = not featured. */
	private Integer featuredOrder;
	/** Fictional demo person: can be entered from the demo picker (when demo login is on). */
	private boolean demo;
	/** The demo seeder's short name for this person ("tom", "yael"…), used to regenerate demo meetings. */
	private String seedKey;
	/** Self-registered people wait for the organizer; imported and demo people are approved. */
	private ApprovalStatus approval = ApprovalStatus.APPROVED;
	private String rejectionReason;
	private Instant registeredAt;
	/** The sign-in account behind this event profile (one account can join several events). */
	private UserAccount account;
	/** One-time code for the organizer's invite link (invite.html?code=…); cleared once claimed. */
	private String inviteCode;
	/** Language for emails ("en" / "he"). */
	private String locale;
	/** Company admin (spec 5.4): invites colleagues, sees all of the company's meetings and leads. */
	private Boolean companyAdmin;
	/**
	 * Notification categories switched off, comma separated (requests, answers, changes, reminders, messages,
	 * registrations, summary). Null = defaults (chat messages not emailed). In-app notifications always show.
	 */
	private String mutedEmail;
	private String mutedPush;
	/** The day the last "your day" summary was sent (event-local). */
	private LocalDate lastSummaryDate;
	/** Secret in the personal calendar feed URL (Outlook / Apple / Google subscribe to it). */
	private String calendarToken;
	/** Participation package / ticket type (spec 4.1): meeting limits, sponsored listing. */
	private ParticipationPackage participationPackage;
	/** When they chose (bought) their package themselves; null when the organizer gave it to them. */
	private Instant packageBoughtAt;
	/** When they physically arrived at the event (marked by the event team); null = not arrived (yet). */
	private Instant arrivedAt;
	/** The name of the team member who marked the arrival. */
	private String arrivalMarkedBy;
	/** Categories this participant is looking for. */
	private Set<Category> interests = new LinkedHashSet<>();

	public List<String> languageList() {
		if (languages == null || languages.isBlank()) {
			return List.of();
		}
		return Arrays.stream(languages.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
	}

	public String initials() {
		String[] parts = fullName.trim().split("\\s+");
		String first = parts[0].substring(0, 1);
		String last = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
		return (first + last).toUpperCase();
	}

	public String linkedinUrl() {
		return linkedinUsername == null || linkedinUsername.isBlank() ? null : "https://www.linkedin.com/in/" + linkedinUsername + "/";
	}

	/** Same company in the same event (a colleague, or yourself). */
	public boolean isColleagueOf(Participant other) {
		return other != null && event.getId().equals(other.getEvent().getId()) && organization.getId().equals(other.getOrganization().getId());
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public Event getEvent() { return event; }
	public void setEvent(Event event) { this.event = event; }
	public Organization getOrganization() { return organization; }
	public void setOrganization(Organization organization) { this.organization = organization; }
	public String getFullName() { return fullName; }
	public void setFullName(String fullName) { this.fullName = fullName; }
	public String getTitle() { return title; }
	public void setTitle(String title) { this.title = title; }
	public String getEmail() { return email; }
	public void setEmail(String email) { this.email = email; }
	public ParticipantType getType() { return type; }
	public void setType(ParticipantType type) { this.type = type; }
	public String getCountry() { return country; }
	public void setCountry(String country) { this.country = country; }
	public String getLanguages() { return languages; }
	public void setLanguages(String languages) { this.languages = languages; }
	public void setLanguagesList(List<String> list) { this.languages = list == null ? null : String.join(",", list); }
	public String getBusinessNeed() { return businessNeed; }
	public void setBusinessNeed(String businessNeed) { this.businessNeed = businessNeed; }
	public String getLinkedinUsername() { return linkedinUsername; }
	public void setLinkedinUsername(String linkedinUsername) { this.linkedinUsername = linkedinUsername; }
	public String getColor() { return color; }
	public void setColor(String color) { this.color = color; }
	public Integer getFeaturedOrder() { return featuredOrder; }
	public void setFeaturedOrder(Integer featuredOrder) { this.featuredOrder = featuredOrder; }
	public Set<Category> getInterests() { return interests; }
	public boolean hasInterests() { return !interests.isEmpty(); }
	public boolean isDemo() { return demo; }
	public void setDemo(boolean demo) { this.demo = demo; }
	public String getSeedKey() { return seedKey; }
	public void setSeedKey(String seedKey) { this.seedKey = seedKey; }
	public ApprovalStatus getApproval() { return approval; }
	public void setApproval(ApprovalStatus approval) { this.approval = approval; }
	public boolean isApproved() { return approval == ApprovalStatus.APPROVED; }
	public String getRejectionReason() { return rejectionReason; }
	public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
	public Instant getRegisteredAt() { return registeredAt; }
	public void setRegisteredAt(Instant registeredAt) { this.registeredAt = registeredAt; }
	public UserAccount getAccount() { return account; }
	public void setAccount(UserAccount account) { this.account = account; }
	public String getInviteCode() { return inviteCode; }
	public void setInviteCode(String inviteCode) { this.inviteCode = inviteCode; }
	public String getLocale() { return locale == null ? "en" : locale; }
	public String getLocaleValue() { return locale; }
	public void setLocale(String locale) { this.locale = locale; }
	public boolean isCompanyAdmin() { return Boolean.TRUE.equals(companyAdmin); }
	public Boolean getCompanyAdminValue() { return companyAdmin; }
	public void setCompanyAdmin(Boolean companyAdmin) { this.companyAdmin = companyAdmin; }
	public String getMutedEmail() { return mutedEmail; }
	public void setMutedEmail(String mutedEmail) { this.mutedEmail = mutedEmail; }
	public String getMutedPush() { return mutedPush; }
	public void setMutedPush(String mutedPush) { this.mutedPush = mutedPush; }
	public LocalDate getLastSummaryDate() { return lastSummaryDate; }
	public void setLastSummaryDate(LocalDate lastSummaryDate) { this.lastSummaryDate = lastSummaryDate; }
	public String getCalendarToken() { return calendarToken; }
	public void setCalendarToken(String calendarToken) { this.calendarToken = calendarToken; }
	public ParticipationPackage getParticipationPackage() { return participationPackage; }
	public void setParticipationPackage(ParticipationPackage participationPackage) { this.participationPackage = participationPackage; }
	public Instant getPackageBoughtAt() { return packageBoughtAt; }
	public void setPackageBoughtAt(Instant packageBoughtAt) { this.packageBoughtAt = packageBoughtAt; }
	public Instant getArrivedAt() { return arrivedAt; }
	public void setArrivedAt(Instant arrivedAt) { this.arrivedAt = arrivedAt; }
	public String getArrivalMarkedBy() { return arrivalMarkedBy; }
	public void setArrivalMarkedBy(String arrivalMarkedBy) { this.arrivalMarkedBy = arrivalMarkedBy; }
}
