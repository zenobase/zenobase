package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthActivitiesTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthActivitiesTask> {

	@Inject
	public GoogleHealthActivitiesTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthActivitiesTask.TYPE, credentialsManager, GoogleHealthActivitiesTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		boolean metric = settings.path("metric").booleanValue();
		return new GoogleHealthActivitiesTask(bucketId, principal, zone, metric, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthActivitiesTask task, OAuthCredentials credentials) {
		return paginate(credentials, task, "exercise:list", page ->
			new GoogleHealthActivitiesResult(page, task.getPrincipal(), task.getTimezone(), task.isMetric()).getEvents()
		);
	}
}
