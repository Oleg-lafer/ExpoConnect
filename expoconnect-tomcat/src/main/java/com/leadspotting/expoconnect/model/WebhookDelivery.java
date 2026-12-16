package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** One message to a webhook, retried with growing pauses until the receiver answers 2xx (or 6 tries fail). */
public class WebhookDelivery implements com.leadspotting.expoconnect.db.Entity {

	public static final String PENDING = "PENDING";
	public static final String SENT = "SENT";
	public static final String FAILED = "FAILED";

	private Long id;
	private Webhook webhook;
	private String type;
	private String payload;
	private String status;
	private int attempts;
	private Integer responseCode;
	private String error;
	private Instant createdAt;
	private Instant nextAttemptAt;
	private Instant sentAt;

	public WebhookDelivery() {
	}

	public WebhookDelivery(Webhook webhook, String type, String payload, Instant now) {
		this.webhook = webhook;
		this.type = type;
		this.payload = payload;
		this.status = PENDING;
		this.createdAt = now;
		this.nextAttemptAt = now;
	}

	public Long getId() { return id; }
	public Webhook getWebhook() { return webhook; }
	public String getType() { return type; }
	public String getPayload() { return payload; }
	public String getStatus() { return status; }
	public void setStatus(String status) { this.status = status; }
	public int getAttempts() { return attempts; }
	public void setAttempts(int attempts) { this.attempts = attempts; }
	public Integer getResponseCode() { return responseCode; }
	public void setResponseCode(Integer responseCode) { this.responseCode = responseCode; }
	public String getError() { return error; }
	public void setError(String error) { this.error = error; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getNextAttemptAt() { return nextAttemptAt; }
	public void setNextAttemptAt(Instant nextAttemptAt) { this.nextAttemptAt = nextAttemptAt; }
	public Instant getSentAt() { return sentAt; }
	public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setWebhook(Webhook webhook) { this.webhook = webhook; }
	public void setType(String type) { this.type = type; }
	public void setPayload(String payload) { this.payload = payload; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
