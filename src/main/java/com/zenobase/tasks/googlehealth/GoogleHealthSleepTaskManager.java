package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthSleepTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthSleepTask> {

	@Inject
	public GoogleHealthSleepTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthSleepTask.TYPE, credentialsManager, GoogleHealthSleepTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "sleep");
		return new GoogleHealthSleepTask(bucketId, principal, zone, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthSleepTask task, OAuthCredentials credentials) {
		return listSince(
			credentials,
			task,
			"sleep",
			"sleep.interval.end_time",
			new GoogleHealthSleepResult(task.getTag(), task.getPrincipal(), task.getTimezone())
		);
	}
}
