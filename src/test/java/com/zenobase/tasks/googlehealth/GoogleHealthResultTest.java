package com.zenobase.tasks.googlehealth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zenobase.common.Measures;
import com.zenobase.common.Units;
import com.zenobase.json.Nodes;
import com.zenobase.models.Event;
import com.zenobase.models.Resource;
import com.zenobase.tasks.ResultTestSupport;
import java.math.BigDecimal;
import java.util.List;
import org.joda.time.DateTimeZone;
import org.joda.time.Duration;
import org.junit.jupiter.api.Test;

public class GoogleHealthResultTest extends ResultTestSupport {

	private static final DateTimeZone TIMEZONE = DateTimeZone.forID("America/Los_Angeles");

	@Test
	public void testStepsDailyRollUp() {
		List<Event> events = new GoogleHealthStepsResult("steps", TESTER, TIMEZONE).getEvents(
			readObject("steps-daily-rollup.json")
		);
		assertThat(events).as("events without a value are skipped").hasSize(1);
		Event event = events.getFirst();
		Event expected = new Event(event.getId());
		expected.addValue(Event.TAG, "steps");
		expected.setValue(Event.TIMESTAMP, dateTime("2026-04-18T00:00:00-07:00"));
		expected.addValue(Event.TIMESTAMP, dateTime("2026-04-19T00:00:00-07:00"));
		expected.setValue(Event.DURATION, Duration.standardDays(1));
		expected.setValue(Event.COUNT, 8123);
		expected.setValue(Event.AUTHOR, TESTER);
		expected.addValue(Event.SOURCE, GoogleHealthResultSupport.SOURCE);
		assertThat(event).isEqualTo(expected);
	}

	@Test
	public void testWeightList() {
		List<Event> events = new GoogleHealthWeightResult("weight", TESTER, TIMEZONE, false).getEvents(
			readObject("weight-list.json")
		);
		assertThat(events).hasSize(1);
		Event event = events.getFirst();
		assertThat(event.getValues(Event.TIMESTAMP)).containsExactly(dateTime("2026-04-18T07:30:00-07:00"));
		assertThat(event.getValues(Event.WEIGHT)).containsExactly(Measures.valueOf(new BigDecimal("176.37"), Units.LB));
		assertThat(event.getValues(Event.SOURCE)).containsExactly(
			GoogleHealthResultSupport.SOURCE,
			new Resource("Aria Air", "https://health.google/")
		);
	}

	@Test
	public void testSkipsMalformed() {
		var page = Nodes.readObject(
			"{\"dataPoints\":[{\"weight\":{\"weightGrams\":80000}},{\"weight\":{\"sampleTime\":{\"physicalTime\":\"2026-04-18T14:30:00Z\"},\"weightGrams\":\"NaN\"}}]}"
		);
		assertThat(new GoogleHealthWeightResult(null, TESTER, TIMEZONE, true).getEvents(page)).isEmpty();
	}

	@Test
	public void testTemperatureFahrenheit() {
		var page = Nodes.readObject(
			"{\"dataPoints\":[{\"dailySleepTemperatureDerivations\":{\"date\":{\"year\":2026,\"month\":4,\"day\":18},\"nightlyTemperatureCelsius\":36.6}}]}"
		);
		Event event = new GoogleHealthTemperatureResult(null, TESTER, TIMEZONE, false).getEvents(page).getFirst();
		assertThat(event.getValues(Event.TIMESTAMP)).containsExactly(dateTime("2026-04-18T00:00:00-07:00"));
		assertThat(event.getValues(Event.TEMPERATURE)).containsExactly(
			Measures.valueOf(new BigDecimal("97.880"), Units.F)
		);
	}
}
