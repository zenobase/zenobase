package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthRespiratoryTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthRespiratoryTask> {

	@Inject
	public GoogleHealthRespiratoryTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthRespiratoryTask.TYPE, credentialsManager, GoogleHealthRespiratoryTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "respiration");
		return new GoogleHealthRespiratoryTask(bucketId, principal, zone, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthRespiratoryTask task, OAuthCredentials credentials) {
		return listSinceDate(
			credentials,
			task,
			"daily-respiratory-rate",
			"daily_respiratory_rate.date",
			new GoogleHealthRespiratoryResult(task.getTag(), task.getPrincipal(), task.getTimezone())
		);
	}
}
