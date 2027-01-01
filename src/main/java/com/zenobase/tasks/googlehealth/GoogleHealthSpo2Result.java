package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.models.Percentage;
import java.math.BigDecimal;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code daily-oxygen-saturation}: {@code averagePercentage} per date. */
class GoogleHealthSpo2Result extends GoogleHealthResultSupport {

	GoogleHealthSpo2Result(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode spo2 = item.path("dailyOxygenSaturation");
		BigDecimal percent = positiveValue(spo2.path("averagePercentage"));
		if (percent == null) {
			return null;
		}
		Event event = newEvent(dateValue(spo2.path("date")), null);
		event.setValue(Event.PERCENTAGE, Percentage.valueOf(percent));
		return event;
	}
}
