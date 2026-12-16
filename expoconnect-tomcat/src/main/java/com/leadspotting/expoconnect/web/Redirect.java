package com.leadspotting.expoconnect.web;

/**
 * A command's answer that sends the browser elsewhere (Google's consent page, back to a page after Google). Called
 * with GET (a browser navigation) the API answers 302 with a Location header; called with POST it answers
 * {@code {"status":"ok","result":{"redirect": url}}} and the page navigates itself.
 */
public record Redirect(String url) {

	public static Redirect to(String url) {
		return new Redirect(url);
	}
}
