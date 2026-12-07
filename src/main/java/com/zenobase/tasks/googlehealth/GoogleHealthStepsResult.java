package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code steps} rollups: {@code steps.countSum} per window. */
class GoogleHealthStepsResult extends GoogleHealthResultSupport {

	GoogleHealthStepsResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		BigDecimal count = positiveValue(item.path("steps").path("countSum"));
		if (count == null) {
			return null;
		}
		Event event = newIntervalEvent(item);
		event.setValue(Event.COUNT, count.intValue());
		return event;
	}
}
