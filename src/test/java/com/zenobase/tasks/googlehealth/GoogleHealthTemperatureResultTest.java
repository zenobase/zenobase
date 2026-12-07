package com.zenobase.tasks.googlehealth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.json.Nodes;
import com.zenobase.models.Event;
import com.zenobase.tasks.ResultTestSupport;
import java.math.BigDecimal;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

public class GoogleHealthTemperatureResultTest extends ResultTestSupport {

	private static final DateTimeZone TIMEZONE = DateTimeZone.forID("America/Los_Angeles");

	private static Event parse(boolean metric) {
		var node = Nodes.readObject(
			"{\"dailySleepTemperatureDerivationValues\":[{\"startTime\":\"2026-04-18T00:00:00-07:00\",\"celsius\":36.6}]}"
		);
		return new GoogleHealthTemperatureResult(node, null, TESTER, TIMEZONE, metric).getEvents().getFirst();
	}

	@Test
	public void testCelsius() {
		assertThat(parse(true).getValues(Event.TEMPERATURE)).containsExactly(
			Measures.valueOf(new BigDecimal("36.600"), Units.C)
		);
	}

	@Test
	public void testFahrenheit() {
		assertThat(parse(false).getValues(Event.TEMPERATURE)).containsExactly(
			Measures.valueOf(new BigDecimal("97.880"), Units.F)
		);
	}
}
