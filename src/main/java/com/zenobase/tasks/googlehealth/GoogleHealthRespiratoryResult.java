package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code daily-respiratory-rate}: {@code breathsPerMinute} during the main sleep, per date. */
class GoogleHealthRespiratoryResult extends GoogleHealthResultSupport {

	GoogleHealthRespiratoryResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode rate = item.path("dailyRespiratoryRate");
		BigDecimal breaths = positiveValue(rate.path("breathsPerMinute"));
		if (breaths == null) {
			return null;
		}
		Event event = newEvent(dateValue(rate.path("date")), null);
		event.setValue(Event.FREQUENCY, Measures.valueOf(breaths, Units.BPM));
		return event;
	}
}
