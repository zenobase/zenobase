package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.util.Locale;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code sleep} sessions; per-stage minutes from {@code summary.stagesSummary} go in the note. */
class GoogleHealthSleepResult extends GoogleHealthResultSupport {

	GoogleHealthSleepResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected Event toEvent(JsonNode item) {
		JsonNode sleep = item.path("sleep");
		Event event = newIntervalEvent(sleep.path("interval"));
		StringBuilder stages = new StringBuilder();
		for (JsonNode stage : sleep.path("summary").path("stagesSummary")) {
			if (!stages.isEmpty()) {
				stages.append(", ");
			}
			stages
				.append(stage.path("type").asText().toLowerCase(Locale.ROOT))
				.append(": ")
				.append(stage.path("minutes").asText())
				.append("m");
		}
		if (!stages.isEmpty()) {
			event.setValue(Event.NOTE, stages.toString());
		}
		return event;
	}
}
