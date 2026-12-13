package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthBurnTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthBurnTask> {

	@Inject
	public GoogleHealthBurnTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthBurnTask.TYPE, credentialsManager, GoogleHealthBurnTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "burn");
		boolean hourly = settings.path("hourly").booleanValue();
		return new GoogleHealthBurnTask(bucketId, principal, zone, tag, hourly, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthBurnTask task, OAuthCredentials credentials) {
		var parser = new GoogleHealthBurnResult(task.getTag(), task.getPrincipal(), task.getTimezone());
		return task.isHourly()
			? hourlyRollUp(credentials, task, "total-calories", parser)
			: dailyRollUp(credentials, task, "total-calories", parser);
	}
}
