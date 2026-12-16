package com.leadspotting.expoconnect.model;

import java.time.Instant;

import com.leadspotting.expoconnect.db.Entity;

/** One-time link sent by email (password reset, email verification). Only a SHA-256 of the token is stored. */
public class AuthToken implements Entity {

	public enum Purpose {
		RESET_PASSWORD, VERIFY_EMAIL
	}

	private Long id;
	private String tokenHash;
	private Purpose purpose;
	private UserAccount account;
	private Instant expiresAt;
	private Instant usedAt;

	public AuthToken() {
	}

	public AuthToken(String tokenHash, Purpose purpose, UserAccount account, Instant expiresAt) {
		this.tokenHash = tokenHash;
		this.purpose = purpose;
		this.account = account;
		this.expiresAt = expiresAt;
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public String getTokenHash() { return tokenHash; }
	public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
	public Purpose getPurpose() { return purpose; }
	public void setPurpose(Purpose purpose) { this.purpose = purpose; }
	public UserAccount getAccount() { return account; }
	public void setAccount(UserAccount account) { this.account = account; }
	public Instant getExpiresAt() { return expiresAt; }
	public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
	public Instant getUsedAt() { return usedAt; }
	public void setUsedAt(Instant usedAt) { this.usedAt = usedAt; }
}
