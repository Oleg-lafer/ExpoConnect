package com.leadspotting.expoconnect.auth;

/**
 * Who is signed in (one row of login_session).
 *
 * @param accountId     the {@code UserAccount}; null for demo sessions of fictional people
 * @param participantId the event profile in use; null until the person joins an event
 * @param method        how they signed in: "google", "password" or "demo"
 * @param superAdmin    platform role: creates events and manages everything in them
 */
public record SignedInUser(Long accountId, Long participantId, String email, String method, boolean superAdmin) {

	public SignedInUser withParticipant(Long id) {
		return new SignedInUser(accountId, id, email, method, superAdmin);
	}
}
