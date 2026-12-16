package com.leadspotting.expoconnect.model;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.leadspotting.expoconnect.db.Entity;

/** An event (table expo_event). Times of day are in the event's time zone. */
public class Event implements Entity {

	private Long id;
	/** Used in the event's sign-up link: index.html?event={slug}. */
	private String slug;
	private EventStatus status = EventStatus.OPEN;
	/** The super-admin who created the event. */
	private UserAccount owner;
	/** New self-registrations wait for an organizer when true. */
	private Boolean requireApproval = Boolean.TRUE;
	private String description;
	private String descriptionHe;
	private String name;
	private String nameHe;
	private String venue;
	private String venueHe;
	private String city;
	private String cityHe;
	private String country;
	private LocalDate startDate;
	private LocalDate endDate;
	private String timezone;
	private LocalTime dayStart;
	private LocalTime dayEnd;
	/** Granularity of suggested slots in minutes. */
	private int slotMinutes = 30;
	private int defaultDurationMinutes = 30;
	/** Minimum gap between two meetings of the same participant. */
	private int bufferMinutes = 0;
	private int maxMeetingsPerDay = 12;
	/** How long a pending request stays valid. */
	private int requestTtlHours = 48;
	/** When true, an unanswered request keeps its time free for nobody else (spec 7.4/7.5). */
	private Boolean pendingHoldsTime;
	/** Event branding (spec US-016): main color (#RRGGBB) and uploaded logo / venue map. */
	private String brandColor;
	private Long logoVersion;
	private Long mapVersion;
	/** Who may message whom (spec 10.3): CONNECTED (default), EVERYONE or OFF. */
	private String chatMode;
	/** Self-registration window: the first day people can sign up and the last day (deadline); null = no limit. */
	private LocalDate registrationOpens;
	private LocalDate registrationCloses;

	public ZoneId zone() {
		return ZoneId.of(timezone);
	}

	/** OPEN, NOT_YET (before the first sign-up day) or CLOSED (after the deadline, or the event isn't taking sign-ups). */
	public String registrationState() {
		if (!getStatus().registrationOpen()) {
			return "CLOSED";
		}
		LocalDate today = LocalDate.now(com.leadspotting.expoconnect.App.clock().withZone(zone()));
		if (registrationOpens != null && today.isBefore(registrationOpens)) {
			return "NOT_YET";
		}
		if (registrationCloses != null && today.isAfter(registrationCloses)) {
			return "CLOSED";
		}
		return "OPEN";
	}

	public boolean isRegistrationOpen() {
		return "OPEN".equals(registrationState());
	}

	public List<LocalDate> days() {
		List<LocalDate> days = new ArrayList<>();
		for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
			days.add(d);
		}
		return days;
	}

	public boolean isEventDay(LocalDate day) {
		return !day.isBefore(startDate) && !day.isAfter(endDate);
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public String getSlug() { return slug; }
	public void setSlug(String slug) { this.slug = slug; }
	public EventStatus getStatus() { return status == null ? EventStatus.OPEN : status; }
	public void setStatus(EventStatus status) { this.status = status; }
	public UserAccount getOwner() { return owner; }
	public void setOwner(UserAccount owner) { this.owner = owner; }
	public boolean isRequireApproval() { return requireApproval == null || requireApproval; }
	public Boolean getRequireApprovalValue() { return requireApproval; }
	public void setRequireApproval(Boolean requireApproval) { this.requireApproval = requireApproval; }
	public String getDescription() { return description; }
	public void setDescription(String description) { this.description = description; }
	public String getDescriptionHe() { return descriptionHe; }
	public void setDescriptionHe(String descriptionHe) { this.descriptionHe = descriptionHe; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getNameHe() { return nameHe; }
	public void setNameHe(String nameHe) { this.nameHe = nameHe; }
	public String getVenue() { return venue; }
	public void setVenue(String venue) { this.venue = venue; }
	public String getVenueHe() { return venueHe; }
	public void setVenueHe(String venueHe) { this.venueHe = venueHe; }
	public String getCity() { return city; }
	public void setCity(String city) { this.city = city; }
	public String getCityHe() { return cityHe; }
	public void setCityHe(String cityHe) { this.cityHe = cityHe; }
	public String getCountry() { return country; }
	public void setCountry(String country) { this.country = country; }
	public LocalDate getStartDate() { return startDate; }
	public void setStartDate(LocalDate startDate) { this.startDate = startDate; }
	public LocalDate getEndDate() { return endDate; }
	public void setEndDate(LocalDate endDate) { this.endDate = endDate; }
	public String getTimezone() { return timezone; }
	public void setTimezone(String timezone) { this.timezone = timezone; }
	public LocalTime getDayStart() { return dayStart; }
	public void setDayStart(LocalTime dayStart) { this.dayStart = dayStart; }
	public LocalTime getDayEnd() { return dayEnd; }
	public void setDayEnd(LocalTime dayEnd) { this.dayEnd = dayEnd; }
	public int getSlotMinutes() { return slotMinutes; }
	public void setSlotMinutes(int slotMinutes) { this.slotMinutes = slotMinutes; }
	public int getDefaultDurationMinutes() { return defaultDurationMinutes; }
	public void setDefaultDurationMinutes(int defaultDurationMinutes) { this.defaultDurationMinutes = defaultDurationMinutes; }
	public int getBufferMinutes() { return bufferMinutes; }
	public void setBufferMinutes(int bufferMinutes) { this.bufferMinutes = bufferMinutes; }
	public int getMaxMeetingsPerDay() { return maxMeetingsPerDay; }
	public void setMaxMeetingsPerDay(int maxMeetingsPerDay) { this.maxMeetingsPerDay = maxMeetingsPerDay; }
	public int getRequestTtlHours() { return requestTtlHours; }
	public void setRequestTtlHours(int requestTtlHours) { this.requestTtlHours = requestTtlHours; }
	public boolean isPendingHoldsTime() { return Boolean.TRUE.equals(pendingHoldsTime); }
	public Boolean getPendingHoldsTimeValue() { return pendingHoldsTime; }
	public void setPendingHoldsTime(Boolean v) { this.pendingHoldsTime = v; }
	public String getBrandColor() { return brandColor; }
	public void setBrandColor(String brandColor) { this.brandColor = brandColor; }
	public Long getLogoVersion() { return logoVersion; }
	public void setLogoVersion(Long logoVersion) { this.logoVersion = logoVersion; }
	public Long getMapVersion() { return mapVersion; }
	public void setMapVersion(Long mapVersion) { this.mapVersion = mapVersion; }
	public String getChatMode() { return chatMode; }
	public void setChatMode(String chatMode) { this.chatMode = chatMode; }
	public LocalDate getRegistrationOpens() { return registrationOpens; }
	public void setRegistrationOpens(LocalDate registrationOpens) { this.registrationOpens = registrationOpens; }
	public LocalDate getRegistrationCloses() { return registrationCloses; }
	public void setRegistrationCloses(LocalDate registrationCloses) { this.registrationCloses = registrationCloses; }
}
