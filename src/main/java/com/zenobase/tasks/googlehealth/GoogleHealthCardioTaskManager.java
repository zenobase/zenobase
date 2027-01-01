package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthCardioTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthCardioTask> {

	@Inject
	public GoogleHealthCardioTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthCardioTask.TYPE, credentialsManager, GoogleHealthCardioTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "heart rate");
		boolean hourly = settings.path("hourly").booleanValue();
		return new GoogleHealthCardioTask(bucketId, principal, zone, tag, hourly, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthCardioTask task, OAuthCredentials credentials) {
		var parser = new GoogleHealthCardioResult(task.getTag(), task.getPrincipal(), task.getTimezone());
		return task.isHourly()
			? hourlyRollUp(credentials, task, "heart-rate", parser)
			: listSinceDate(credentials, task, "daily-resting-heart-rate", "daily_resting_heart_rate.date", parser);
	}
}
