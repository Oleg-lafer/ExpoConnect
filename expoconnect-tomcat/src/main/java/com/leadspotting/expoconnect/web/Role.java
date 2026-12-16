package com.leadspotting.expoconnect.web;

/** Who may call a command. Checked by {@link Api} before the command runs. */
public enum Role {
	/** Anyone, signed in or not. */
	ANYONE,
	/** Signed in (also an account that hasn't joined an event yet). */
	SIGNED_IN,
	/** Signed in with an event profile (a participant of the current event). */
	PARTICIPANT,
	/** Event staff of the current event: an organizer or meeting coordinator, approved. */
	STAFF,
	/** An organizer of the current event (event setup, people, approvals). */
	ORGANIZER,
	/** A super-admin (creates events, manages everything in them). */
	SUPER_ADMIN
}
