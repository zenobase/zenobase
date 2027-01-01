package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.models.Resource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Duration;
import org.joda.time.LocalDate;
import org.joda.time.format.DateTimeFormatter;
import org.joda.time.format.ISODateTimeFormat;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts the {@code dataPoints} (list) or {@code rollupDataPoints} (rollups) of a Google Health response page into
 * events, one per item that {@link #toEvent} accepts.
 */
abstract class GoogleHealthResultSupport {

	public static final Resource SOURCE = new Resource("Google Health", "https://health.google/");

	private static final Logger logger = LoggerFactory.getLogger(GoogleHealthResultSupport.class);

	private static final DateTimeFormatter PARSER = ISODateTimeFormat.dateTimeParser().withOffsetParsed();

	private final @Nullable String tag;
	private final Identity author;
	private final DateTimeZone timezone;

	protected GoogleHealthResultSupport(@Nullable String tag, Identity author, DateTimeZone timezone) {
		this.tag = tag;
		this.author = author;
		this.timezone = timezone;
	}

	List<Event> getEvents(JsonNode page) {
		List<Event> events = new ArrayList<>();
		for (String field : List.of("dataPoints", "rollupDataPoints")) {
			for (JsonNode item : page.path(field)) {
				Event event;
				try {
					event = toEvent(item);
				} catch (IllegalArgumentException e) {
					// Log only the resource name and error type: the data point itself is health data
					logger.warn(
						"Skipping malformed Google Health data point {}: {}",
						item.path("name").asText(field),
						e.getClass().getSimpleName()
					);
					continue;
				}
				if (event != null) {
					setSources(event, item.path("dataSource"));
					events.add(event);
				}
			}
		}
		return events;
	}

	/** Returns the event for a data point, or null to skip it (e.g. no value). */
	protected abstract @Nullable Event toEvent(JsonNode item);

	/** A new event with the tag, author and timestamps; adds the end and duration when they differ from the begin. */
	protected Event newEvent(DateTime begin, @Nullable DateTime end) {
		Event event = new Event();
		if (tag != null) {
			event.addValue(Event.TAG, tag);
		}
		event.setValue(Event.TIMESTAMP, begin);
		if (end != null && !end.equals(begin)) {
			event.addValue(Event.TIMESTAMP, end);
			event.setValue(Event.DURATION, new Duration(begin, end));
		}
		event.setValue(Event.AUTHOR, author);
		return event;
	}

	/** An event spanning an interval with {@code startTime}/{@code endTime} or {@code civilStartTime}/{@code civilEndTime}. */
	protected Event newIntervalEvent(JsonNode interval) {
		if (interval.has("startTime")) {
			return newEvent(dateTimeValue(interval.path("startTime")), dateTimeValue(interval.path("endTime")));
		}
		return newEvent(civilValue(interval.path("civilStartTime")), civilValue(interval.path("civilEndTime")));
	}

	protected DateTime dateTimeValue(JsonNode node) {
		return PARSER.parseDateTime(node.asText()).withZone(timezone);
	}

	/** A {@code {year, month, day}} date, as the start of that day in the task's timezone. */
	protected DateTime dateValue(JsonNode date) {
		return new LocalDate(
			date.path("year").intValue(),
			date.path("month").intValue(),
			date.path("day").intValue()
		).toDateTimeAtStartOfDay(timezone);
	}

	/** A {@code {date, time}} civil date-time in the task's timezone; the time defaults to midnight. */
	protected DateTime civilValue(JsonNode civil) {
		JsonNode time = civil.path("time");
		return dateValue(civil.path("date")).withTime(
			time.path("hours").asInt(),
			time.path("minutes").asInt(),
			time.path("seconds").asInt(),
			time.path("nanos").asInt() / 1_000_000
		);
	}

	/** A positive number, given as a JSON number or (for int64 fields) a string, or null. */
	protected static @Nullable BigDecimal positiveValue(JsonNode node) {
		BigDecimal value;
		if (node.isNumber()) {
			value = node.decimalValue();
		} else if (node.isTextual() && !node.textValue().isEmpty()) {
			value = new BigDecimal(node.textValue());
		} else {
			return null;
		}
		return value.signum() > 0 ? value : null;
	}

	/** Stamps the event with Google Health and, when known, the recording device. */
	private static void setSources(Event event, JsonNode dataSource) {
		event.addValue(Event.SOURCE, SOURCE);
		String device = dataSource.path("device").path("displayName").textValue();
		if (device != null && !device.isEmpty()) {
			event.addValue(Event.SOURCE, new Resource(device, SOURCE.url()));
		}
	}
}
