package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.models.Resource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Duration;
import org.joda.time.format.DateTimeFormatter;
import org.joda.time.format.ISODateTimeFormat;
import org.jspecify.annotations.Nullable;

abstract class GoogleHealthResultSupport {

	public static final Resource SOURCE = new Resource("Google Health", "https://health.google/");

	private static final DateTimeFormatter PARSER = ISODateTimeFormat.dateTimeParser().withOffsetParsed();

	protected final JsonNode node;
	protected final @Nullable String tag;
	protected final Identity author;
	protected final DateTimeZone timezone;

	protected GoogleHealthResultSupport(JsonNode node, @Nullable String tag, Identity author, DateTimeZone timezone) {
		this.node = node;
		this.tag = tag;
		this.author = author;
		this.timezone = timezone;
	}

	protected static DateTime dateTimeValue(JsonNode item, DateTimeZone zone) {
		return PARSER.parseDateTime(item.textValue()).withZone(zone);
	}

	/**
	 * Parse a protobuf-style duration string with fractional seconds (e.g. {@code "90.5s"}).
	 */
	protected static @Nullable Duration durationValue(JsonNode node) {
		if (node.isMissingNode() || node.isNull()) {
			return null;
		}
		String text = node.textValue();
		if (text == null || text.isEmpty()) {
			return null;
		}
		Preconditions.checkArgument(text.endsWith("s"), "unexpected duration format: %s", text);
		double seconds = Double.parseDouble(text.substring(0, text.length() - 1));
		return seconds > 0.0 ? Duration.millis(Math.round(seconds * 1000.0)) : null;
	}

	/**
	 * Stamp {@link Event#SOURCE} with a layered provenance chain, always including the "Google Health" umbrella and
	 * adding the application and device names when the origin node exposes them. The order is most-specific-last so a
	 * consumer reading just the first value still sees "Google Health" at minimum.
	 */
	protected static void setSources(Event event, @Nullable JsonNode origin) {
		for (Resource source : resolveSources(origin)) {
			event.addValue(Event.SOURCE, source);
		}
	}

	private static ImmutableList<Resource> resolveSources(@Nullable JsonNode origin) {
		ImmutableList.Builder<Resource> sources = ImmutableList.builder();
		sources.add(SOURCE);
		if (origin != null && !origin.isMissingNode() && !origin.isNull()) {
			String application = origin.path("applicationName").textValue();
			if (application != null && !application.isEmpty()) {
				sources.add(new Resource(application, SOURCE.url()));
			}
			String device = origin.path("device").path("model").textValue();
			if (device != null && !device.isEmpty()) {
				sources.add(new Resource(device, SOURCE.url()));
			}
		}
		return sources.build();
	}
}
