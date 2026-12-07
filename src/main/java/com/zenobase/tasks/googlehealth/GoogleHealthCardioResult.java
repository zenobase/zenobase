package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/**
 * Parses {@code daily-resting-heart-rate} data points ({@code dailyRestingHeartRate.beatsPerMinute} per date) and hourly
 * {@code heart-rate} rollups ({@code heartRate.beatsPerMinuteAvg} per window).
 */
class GoogleHealthCardioResult extends GoogleHealthResultSupport {

	GoogleHealthCardioResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode resting = item.path("dailyRestingHeartRate");
		BigDecimal bpm = positiveValue(
			resting.isMissingNode() ? item.path("heartRate").path("beatsPerMinuteAvg") : resting.path("beatsPerMinute")
		);
		if (bpm == null) {
			return null;
		}
		Event event = resting.isMissingNode()
			? newIntervalEvent(item)
			: newEvent(dateValue(resting.path("date")), null);
		event.setValue(Event.FREQUENCY, Measures.valueOf(bpm.setScale(0, RoundingMode.HALF_UP), Units.BPM));
		return event;
	}
}
