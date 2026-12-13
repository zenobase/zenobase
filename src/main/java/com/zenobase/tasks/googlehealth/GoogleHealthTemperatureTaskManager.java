package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthTemperatureTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthTemperatureTask> {

	@Inject
	public GoogleHealthTemperatureTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthTemperatureTask.TYPE, credentialsManager, GoogleHealthTemperatureTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		boolean metric = settings.path("metric").booleanValue();
		String tag = tag(settings, "temperature");
		return new GoogleHealthTemperatureTask(bucketId, principal, zone, metric, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthTemperatureTask task, OAuthCredentials credentials) {
		return listSinceDate(
			credentials,
			task,
			"daily-sleep-temperature-derivations",
			"daily_sleep_temperature_derivations.date",
			new GoogleHealthTemperatureResult(task.getTag(), task.getPrincipal(), task.getTimezone(), task.isMetric())
		);
	}
}
