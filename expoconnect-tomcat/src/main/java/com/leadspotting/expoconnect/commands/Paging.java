package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Paged answers for long lists (spec 18: thousands of participants). Endpoints that take {@code page} answer
 * {"items": [...], "total", "page", "size"}; without it they keep answering the plain list, as before.
 */
final class Paging {

	static final int MAX_SIZE = 200;

	private Paging() {
	}

	/** Only the requested page is turned into JSON views (that's the expensive part). */
	static <T> Map<String, Object> page(List<T> all, int page, int size, Function<T, ?> view) {
		return pageAtOnce(all, page, size, items -> items.stream().map(view).toList());
	}

	/** Same, but the page's items are turned into views together (e.g. to load them from the database in one go). */
	static <T> Map<String, Object> pageAtOnce(List<T> all, int page, int size, Function<List<T>, List<?>> views) {
		int s = Math.max(1, Math.min(size, MAX_SIZE));
		int p = Math.max(0, page);
		int from = Math.min(all.size(), p * s);
		int to = Math.min(all.size(), from + s);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("items", views.apply(all.subList(from, to)));
		out.put("total", all.size());
		out.put("page", p);
		out.put("size", s);
		out.put("hasMore", to < all.size());
		return out;
	}
}
