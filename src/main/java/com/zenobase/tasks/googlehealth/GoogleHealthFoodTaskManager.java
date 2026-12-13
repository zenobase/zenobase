package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthFoodTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthFoodTask> {

	@Inject
	public GoogleHealthFoodTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthFoodTask.TYPE, credentialsManager, GoogleHealthFoodTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "food");
		return new GoogleHealthFoodTask(bucketId, principal, zone, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthFoodTask task, OAuthCredentials credentials) {
		return listSinceDate(
			credentials,
			task,
			"nutrition-log",
			"nutrition_log.interval.civil_start_time",
			new GoogleHealthFoodResult(task.getTag(), task.getPrincipal(), task.getTimezone())
		);
	}
}
