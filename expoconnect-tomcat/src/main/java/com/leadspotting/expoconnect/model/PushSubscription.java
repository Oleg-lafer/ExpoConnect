package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** A browser that asked for push notifications (Web Push, spec 10.1). One person can have several. */
public class PushSubscription implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Participant participant;
	private String endpoint;
	private String p256dh;
	private String auth;
	private String userAgent;
	private Instant createdAt;

	public PushSubscription() {
	}

	public PushSubscription(Participant participant, String endpoint, String p256dh, String auth, String userAgent, Instant createdAt) {
		this.participant = participant;
		this.endpoint = endpoint;
		this.p256dh = p256dh;
		this.auth = auth;
		this.userAgent = userAgent;
		this.createdAt = createdAt;
	}

	public Long getId() { return id; }
	public Participant getParticipant() { return participant; }
	public void setParticipant(Participant participant) { this.participant = participant; }
	public String getEndpoint() { return endpoint; }
	public String getP256dh() { return p256dh; }
	public String getAuth() { return auth; }
	public String getUserAgent() { return userAgent; }
	public Instant getCreatedAt() { return createdAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
	public void setP256dh(String p256dh) { this.p256dh = p256dh; }
	public void setAuth(String auth) { this.auth = auth; }
	public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
