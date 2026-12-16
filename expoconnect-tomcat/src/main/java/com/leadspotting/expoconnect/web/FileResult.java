package com.leadspotting.expoconnect.web;

import java.nio.charset.StandardCharsets;

/**
 * A command's answer that is a file (CSV, calendar .ics, image) instead of JSON.
 *
 * @param fileName    shown as the download name; null = shown in the browser (images)
 * @param cacheSeconds how long browsers may keep it (0 = not at all)
 */
public record FileResult(String contentType, String fileName, byte[] bytes, int cacheSeconds) {

	public static FileResult download(String contentType, String fileName, String text) {
		return new FileResult(contentType, fileName, text.getBytes(StandardCharsets.UTF_8), 0);
	}

	public static FileResult inline(String contentType, byte[] bytes, int cacheSeconds) {
		return new FileResult(contentType, null, bytes, cacheSeconds);
	}
}
