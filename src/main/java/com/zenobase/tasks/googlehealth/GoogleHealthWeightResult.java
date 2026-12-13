package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.models.Percentage;
import java.math.BigDecimal;
import java.math.MathContext;
import javax.measure.quantity.Mass;
import javax.measure.unit.Unit;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code weight} ({@code weightGrams}) and {@code body-fat} ({@code percentage}) samples. */
class GoogleHealthWeightResult extends GoogleHealthResultSupport {

	private final Unit<Mass> unit;

	GoogleHealthWeightResult(@Nullable String tag, Identity author, DateTimeZone timezone, boolean metric) {
		super(tag, author, timezone);
		this.unit = metric ? Units.KG : Units.LB;
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode weight = item.path("weight");
		if (!weight.isMissingNode()) {
			BigDecimal grams = positiveValue(weight.path("weightGrams"));
			if (grams == null) {
				return null;
			}
			Event event = newEvent(dateTimeValue(weight.path("sampleTime").path("physicalTime")), null);
			event.setValue(
				Event.WEIGHT,
				Measures.round(Measures.valueOf(grams, Units.G).to(unit, new MathContext(6)), 2)
			);
			return event;
		}
		JsonNode bodyFat = item.path("bodyFat");
		BigDecimal percent = positiveValue(bodyFat.path("percentage"));
		if (percent == null) {
			return null;
		}
		Event event = newEvent(dateTimeValue(bodyFat.path("sampleTime").path("physicalTime")), null);
		event.setValue(Event.PERCENTAGE, Percentage.valueOf(percent));
		return event;
	}
}
