package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthStepsTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthStepsTask> {

	@Inject
	public GoogleHealthStepsTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthStepsTask.TYPE, credentialsManager, GoogleHealthStepsTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "steps");
		boolean hourly = settings.path("hourly").booleanValue();
		return new GoogleHealthStepsTask(bucketId, principal, zone, tag, hourly, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthStepsTask task, OAuthCredentials credentials) {
		String resource = task.isHourly() ? "steps:list" : "steps:dailyRollup";
		return paginate(credentials, task, resource, page ->
			new GoogleHealthStepsResult(page, task.getTag(), task.getPrincipal(), task.getTimezone()).getEvents()
		);
	}
}
