package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import java.math.MathContext;
import javax.measure.quantity.Temperature;
import javax.measure.unit.Unit;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** Parses {@code daily-sleep-temperature-derivations}: the absolute {@code nightlyTemperatureCelsius} per date. */
class GoogleHealthTemperatureResult extends GoogleHealthResultSupport {

	private final Unit<Temperature> unit;

	GoogleHealthTemperatureResult(@Nullable String tag, Identity author, DateTimeZone timezone, boolean metric) {
		super(tag, author, timezone);
		this.unit = metric ? Units.C : Units.F;
	}

	@Override
	protected @Nullable Event toEvent(JsonNode item) {
		JsonNode temperature = item.path("dailySleepTemperatureDerivations");
		JsonNode celsius = temperature.path("nightlyTemperatureCelsius");
		if (!celsius.isNumber()) {
			return null;
		}
		Event event = newEvent(dateValue(temperature.path("date")), null);
		event.setValue(
			Event.TEMPERATURE,
			Measures.round(Measures.valueOf(celsius.decimalValue(), Units.C).to(unit, new MathContext(5)), 3)
		);
		return event;
	}
}
