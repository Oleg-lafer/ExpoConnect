package com.leadspotting.expoconnect.model;

import java.time.Instant;

import com.leadspotting.expoconnect.db.Entity;

/**
 * A sign-in identity: Google and/or email + password. It joins events through {@link Participant}
 * profiles (Participant.account); one account can be in several events.
 */
public class UserAccount implements Entity {

	private Long id;
	/** Always lower case. */
	private String email;
	/** BCrypt; null for Google-only accounts. */
	private String passwordHash;
	/** Google's stable user id ("sub"); null until the person signs in with Google. */
	private String googleSubject;
	private String displayName;
	private String pictureUrl;
	/** Platform role: creates events and their sign-up links, and manages everything in them. */
	private Boolean superAdmin;
	/** Proven by Google or by the link in the verification email. */
	private Boolean emailVerified;
	/** The event profile used last, so signing in returns to the same event. */
	private Long lastParticipantId;
	private Instant createdAt;
	private Instant lastLoginAt;
	/** Two-factor sign-in (TOTP, RFC 6238): base32 secret (encrypted in the database), on/off, hashed recovery codes. */
	private String totpSecret;
	private Boolean totpEnabled;
	private String recoveryCodes;
	/** Consent (spec 17.2): when the terms and privacy policy were accepted, and opt-in to news emails. */
	private Instant termsAcceptedAt;
	private Boolean marketingOptIn;

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public String getEmail() { return email; }
	public void setEmail(String email) { this.email = email; }
	public String getPasswordHash() { return passwordHash; }
	public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
	public String getGoogleSubject() { return googleSubject; }
	public void setGoogleSubject(String googleSubject) { this.googleSubject = googleSubject; }
	public String getDisplayName() { return displayName; }
	public void setDisplayName(String displayName) { this.displayName = displayName; }
	public String getPictureUrl() { return pictureUrl; }
	public void setPictureUrl(String pictureUrl) { this.pictureUrl = pictureUrl; }
	public boolean isSuperAdmin() { return Boolean.TRUE.equals(superAdmin); }
	public Boolean getSuperAdminValue() { return superAdmin; }
	public void setSuperAdmin(Boolean superAdmin) { this.superAdmin = superAdmin; }
	public boolean isEmailVerified() { return Boolean.TRUE.equals(emailVerified); }
	public Boolean getEmailVerifiedValue() { return emailVerified; }
	public void setEmailVerified(Boolean emailVerified) { this.emailVerified = emailVerified; }
	public Long getLastParticipantId() { return lastParticipantId; }
	public void setLastParticipantId(Long lastParticipantId) { this.lastParticipantId = lastParticipantId; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getLastLoginAt() { return lastLoginAt; }
	public void setLastLoginAt(Instant lastLoginAt) { this.lastLoginAt = lastLoginAt; }
	public String getTotpSecret() { return totpSecret; }
	public void setTotpSecret(String totpSecret) { this.totpSecret = totpSecret; }
	public boolean isTotpEnabled() { return Boolean.TRUE.equals(totpEnabled); }
	public Boolean getTotpEnabledValue() { return totpEnabled; }
	public void setTotpEnabled(Boolean v) { this.totpEnabled = v; }
	public String getRecoveryCodes() { return recoveryCodes; }
	public void setRecoveryCodes(String recoveryCodes) { this.recoveryCodes = recoveryCodes; }
	public Instant getTermsAcceptedAt() { return termsAcceptedAt; }
	public void setTermsAcceptedAt(Instant termsAcceptedAt) { this.termsAcceptedAt = termsAcceptedAt; }
	public boolean isMarketingOptIn() { return Boolean.TRUE.equals(marketingOptIn); }
	public Boolean getMarketingOptInValue() { return marketingOptIn; }
	public void setMarketingOptIn(Boolean v) { this.marketingOptIn = v; }
}
