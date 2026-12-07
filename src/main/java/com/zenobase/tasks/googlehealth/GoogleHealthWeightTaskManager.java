package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthWeightTaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthWeightTask> {

	@Inject
	public GoogleHealthWeightTaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthWeightTask.TYPE, credentialsManager, GoogleHealthWeightTask.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		boolean metric = settings.path("metric").booleanValue();
		String tag = tag(settings, "weight");
		return new GoogleHealthWeightTask(bucketId, principal, zone, metric, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthWeightTask task, OAuthCredentials credentials) {
		var parser = new GoogleHealthWeightResult(
			task.getTag(),
			task.getPrincipal(),
			task.getTimezone(),
			task.isMetric()
		);
		List<Event> events = new ArrayList<>(
			listSince(credentials, task, "weight", "weight.sample_time.physical_time", parser)
		);
		events.addAll(listSince(credentials, task, "body-fat", "body_fat.sample_time.physical_time", parser));
		return events;
	}
}
