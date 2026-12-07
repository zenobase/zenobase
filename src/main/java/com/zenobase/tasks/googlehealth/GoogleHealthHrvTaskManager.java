package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthHrvTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthHrvTask> {

	@Inject
	public GoogleHealthHrvTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthHrvTask.TYPE, credentialsManager, GoogleHealthHrvTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "hrv");
		return new GoogleHealthHrvTask(bucketId, principal, zone, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthHrvTask task, OAuthCredentials credentials) {
		return listSinceDate(
			credentials,
			task,
			"daily-heart-rate-variability",
			"daily_heart_rate_variability.date",
			new GoogleHealthHrvResult(task.getTag(), task.getPrincipal(), task.getTimezone())
		);
	}
}
