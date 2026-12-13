package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.joda.time.DateTimeZone;
import org.joda.time.Duration;
import org.jspecify.annotations.Nullable;

/** Parses {@code daily-heart-rate-variability}: {@code averageHeartRateVariabilityMilliseconds} per date. */
class GoogleHealthHrvResult extends GoogleHealthResultSupport {

	GoogleHealthHrvResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode hrv = item.path("dailyHeartRateVariability");
		BigDecimal ms = positiveValue(hrv.path("averageHeartRateVariabilityMilliseconds"));
		if (ms == null) {
			return null;
		}
		Event event = newEvent(dateValue(hrv.path("date")), null);
		// HRV is stored as a DURATION until there is a dedicated field
		event.setValue(Event.DURATION, Duration.millis(Math.max(1L, ms.setScale(0, RoundingMode.HALF_UP).longValue())));
		return event;
	}
}
