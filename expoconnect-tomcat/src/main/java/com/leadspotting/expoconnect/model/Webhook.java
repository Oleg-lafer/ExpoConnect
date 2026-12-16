package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * An outgoing webhook (spec 12.3: "CRM via API and webhooks"). An organizer's webhook gets the event's meetings and
 * registrations; a company admin's gets the company's meetings and leads (their own CRM, Zapier, Make…).
 */
public class Webhook implements com.leadspotting.expoconnect.db.Entity {

	public static final String EVENT = "EVENT";
	public static final String COMPANY = "COMPANY";

	private Long id;
	private Event event;
	/** EVENT (organizer) or COMPANY (company admin). */
	private String scope;
	/** The company, for COMPANY webhooks. */
	private Organization organization;
	private Participant createdBy;
	private String url;
	/** Signs every delivery (HMAC-SHA256); shown once when the webhook is created. */
	private String secret;
	/** Comma-separated event types, e.g. "meeting.confirmed,lead.updated"; "*" = all. */
	private String types;
	private Boolean active;
	private Instant createdAt;
	private Instant lastAt;
	private Integer lastStatus;

	public Webhook() {
	}

	public Webhook(Event event, String scope, Organization organization, Participant createdBy, String url, String secret, String types, Instant now) {
		this.event = event;
		this.scope = scope;
		this.organization = organization;
		this.createdBy = createdBy;
		this.url = url;
		this.secret = secret;
		this.types = types;
		this.active = true;
		this.createdAt = now;
	}

	public boolean wants(String type) {
		if (!isActive() || types == null) {
			return false;
		}
		for (String t : types.split(",")) {
			String x = t.trim();
			if (x.equals("*") || x.equals(type) || (x.endsWith(".*") && type.startsWith(x.substring(0, x.length() - 1)))) {
				return true;
			}
		}
		return false;
	}

	public Long getId() { return id; }
	public Event getEvent() { return event; }
	public String getScope() { return scope; }
	public Organization getOrganization() { return organization; }
	public Participant getCreatedBy() { return createdBy; }
	public String getUrl() { return url; }
	public String getSecret() { return secret; }
	public String getTypes() { return types; }
	public void setTypes(String types) { this.types = types; }
	public boolean isActive() { return Boolean.TRUE.equals(active); }
	public void setActive(boolean active) { this.active = active; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getLastAt() { return lastAt; }
	public void setLastAt(Instant lastAt) { this.lastAt = lastAt; }
	public Integer getLastStatus() { return lastStatus; }
	public void setLastStatus(Integer lastStatus) { this.lastStatus = lastStatus; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setEvent(Event event) { this.event = event; }
	public void setScope(String scope) { this.scope = scope; }
	public void setOrganization(Organization organization) { this.organization = organization; }
	public void setCreatedBy(Participant createdBy) { this.createdBy = createdBy; }
	public void setUrl(String url) { this.url = url; }
	public void setSecret(String secret) { this.secret = secret; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
