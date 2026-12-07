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

/** Parses {@code total-calories} rollups: {@code totalCalories.kcalSum} per window. */
class GoogleHealthBurnResult extends GoogleHealthResultSupport {

	GoogleHealthBurnResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		BigDecimal kcal = positiveValue(item.path("totalCalories").path("kcalSum"));
		if (kcal == null) {
			return null;
		}
		Event event = newIntervalEvent(item);
		event.setValue(Event.ENERGY, Measures.valueOf(kcal.setScale(0, RoundingMode.HALF_UP), Units.KCAL));
		return event;
	}
}
