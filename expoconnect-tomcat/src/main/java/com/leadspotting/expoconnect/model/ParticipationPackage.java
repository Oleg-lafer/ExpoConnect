package com.leadspotting.expoconnect.model;

import com.leadspotting.expoconnect.db.Entity;

/**
 * A participation package / ticket type of an event (spec 4.1 "meeting limits by ticket type or package", 20.1):
 * how many meeting requests someone may send, their daily meeting limit, and whether they are listed as
 * "Sponsored" in Discover (always clearly marked, spec 6.2). The price is only shown; there is no payment here.
 */
public class ParticipationPackage implements Entity {

	private Long id;
	private Event event;
	private String name;
	private String nameHe;
	/** Requests this person may send in the whole event (null = no limit). */
	private Integer maxRequests;
	/** Meetings per day (null = the event's limit). */
	private Integer maxMeetingsPerDay;
	/** Shown first in Discover with a "Sponsored" label. */
	private Boolean sponsored;
	/** Display only, e.g. "€490". */
	private String priceLabel;
	private String color;

	public ParticipationPackage() {
	}

	public ParticipationPackage(Event event, String name, String nameHe, Integer maxRequests, Integer maxMeetingsPerDay, boolean sponsored,
			String priceLabel, String color) {
		this.event = event;
		this.name = name;
		this.nameHe = nameHe;
		this.maxRequests = maxRequests;
		this.maxMeetingsPerDay = maxMeetingsPerDay;
		this.sponsored = sponsored;
		this.priceLabel = priceLabel;
		this.color = color;
	}

	public String name(String lang) {
		return "he".equals(lang) && nameHe != null && !nameHe.isBlank() ? nameHe : name;
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public Event getEvent() { return event; }
	public void setEvent(Event event) { this.event = event; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getNameHe() { return nameHe; }
	public void setNameHe(String nameHe) { this.nameHe = nameHe; }
	public Integer getMaxRequests() { return maxRequests; }
	public void setMaxRequests(Integer maxRequests) { this.maxRequests = maxRequests; }
	public Integer getMaxMeetingsPerDay() { return maxMeetingsPerDay; }
	public void setMaxMeetingsPerDay(Integer maxMeetingsPerDay) { this.maxMeetingsPerDay = maxMeetingsPerDay; }
	public boolean isSponsored() { return Boolean.TRUE.equals(sponsored); }
	public Boolean getSponsoredValue() { return sponsored; }
	public void setSponsored(Boolean sponsored) { this.sponsored = sponsored; }
	public String getPriceLabel() { return priceLabel; }
	public void setPriceLabel(String priceLabel) { this.priceLabel = priceLabel; }
	public String getColor() { return color; }
	public void setColor(String color) { this.color = color; }
}
