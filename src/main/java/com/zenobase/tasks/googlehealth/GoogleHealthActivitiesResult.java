package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;
import javax.measure.quantity.Length;
import javax.measure.unit.Unit;
import org.joda.time.DateTimeZone;

/** Parses {@code exercise} sessions, tagged with the exercise type, with distance and calories from the summary. */
class GoogleHealthActivitiesResult extends GoogleHealthResultSupport {

	private final Unit<Length> unit;

	GoogleHealthActivitiesResult(Identity author, DateTimeZone timezone, boolean metric) {
		super(null, author, timezone);
		this.unit = metric ? Units.KM : Units.MI;
	}

	@Override
	protected Event toEvent(JsonNode item) {
		JsonNode exercise = item.path("exercise");
		Event event = newIntervalEvent(exercise.path("interval"));
		String type = exercise.path("exerciseType").asText();
		if (!type.isEmpty()) {
			event.addValue(Event.TAG, type.toLowerCase(Locale.ROOT).replace('_', ' '));
		}
		JsonNode summary = exercise.path("metricsSummary");
		BigDecimal millimeters = positiveValue(summary.path("distanceMillimeters"));
		if (millimeters != null) {
			event.setValue(
				Event.DISTANCE,
				Measures.round(Measures.valueOf(millimeters, Units.MM).to(unit, new MathContext(6)), 2)
			);
		}
		BigDecimal kcal = positiveValue(summary.path("caloriesKcal"));
		if (kcal != null) {
			event.setValue(Event.ENERGY, Measures.valueOf(kcal.setScale(0, RoundingMode.HALF_UP), Units.KCAL));
		}
		return event;
	}
}
