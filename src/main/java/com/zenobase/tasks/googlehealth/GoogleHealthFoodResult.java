package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code nutrition-log} entries: {@code energy.kcal}, tagged with the food and meal type. */
class GoogleHealthFoodResult extends GoogleHealthResultSupport {

	GoogleHealthFoodResult(@Nullable String tag, Identity author, DateTimeZone timezone) {
		super(tag, author, timezone);
	}

	@Override
	protected Event toEvent(JsonNode item) {
		JsonNode log = item.path("nutritionLog");
		Event event = newEvent(dateTimeValue(log.path("interval").path("startTime")), null);
		String food = log.path("foodDisplayName").asText(log.path("food").asText());
		if (!food.isEmpty()) {
			event.addValue(Event.TAG, food.toLowerCase(Locale.ROOT));
		}
		String meal = log.path("mealType").asText();
		if (!meal.isEmpty()) {
			event.addValue(Event.TAG, meal.toLowerCase(Locale.ROOT).replace('_', ' '));
		}
		BigDecimal kcal = positiveValue(log.path("energy").path("kcal"));
		if (kcal != null) {
			event.setValue(Event.ENERGY, Measures.valueOf(kcal.setScale(0, RoundingMode.HALF_UP), Units.KCAL));
		}
		return event;
	}
}
