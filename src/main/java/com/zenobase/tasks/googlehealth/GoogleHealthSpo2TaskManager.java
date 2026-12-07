package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.util.List;
import org.joda.time.DateTimeZone;

public class GoogleHealthSpo2TaskManager extends GoogleHealthTaskManagerSupport<GoogleHealthSpo2Task> {

	@Inject
	public GoogleHealthSpo2TaskManager(GoogleHealthCredentialsManager credentialsManager) {
		super(GoogleHealthSpo2Task.TYPE, credentialsManager, GoogleHealthSpo2Task.class);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		DateTimeZone zone = timezone(settings);
		String tag = tag(settings, "spo2");
		return new GoogleHealthSpo2Task(bucketId, principal, zone, tag, marker(settings, zone));
	}

	@Override
	protected List<Event> createEvents(GoogleHealthSpo2Task task, OAuthCredentials credentials) {
		return paginate(credentials, task, "dailyOxygenSaturation:list", page ->
			new GoogleHealthSpo2Result(page, task.getTag(), task.getPrincipal(), task.getTimezone()).getEvents()
		);
	}
}
