package com.leadspotting.expoconnect.service;

/** The HTTP status codes the API answers with. */
public enum HttpStatus {
	OK(200), CREATED(201), NO_CONTENT(204), BAD_REQUEST(400), UNAUTHORIZED(401), FORBIDDEN(403), NOT_FOUND(404), METHOD_NOT_ALLOWED(405),
	CONFLICT(409), GONE(410), PAYLOAD_TOO_LARGE(413), TOO_MANY_REQUESTS(429), INTERNAL_SERVER_ERROR(500), SERVICE_UNAVAILABLE(503);

	private final int code;

	HttpStatus(int code) {
		this.code = code;
	}

	public int value() {
		return code;
	}
}
