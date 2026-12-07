package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.base.MoreObjects;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Ordering;
import com.zenobase.commands.Command;
import com.zenobase.commands.CompoundCommand;
import com.zenobase.commands.CreateEventsCommand;
import com.zenobase.commands.UpdateCredentialsCommand;
import com.zenobase.commands.UpdateTaskCommand;
import com.zenobase.models.Event;
import com.zenobase.tasks.Credentials;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.OAuthTaskManager;
import com.zenobase.tasks.Task;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;
import org.scribe.model.OAuthRequest;
import org.scribe.model.Token;
import org.scribe.model.Verb;

/** Shared plumbing for Google Health API tasks: token refresh, pagination, and the command that stores events. */
abstract class GoogleHealthTaskManagerSupport<T extends GoogleHealthTaskSupport> extends OAuthTaskManager {

	protected static final String BASE_URL = "https://health.googleapis.com/v4/users/me/";

	private final Class<T> taskClass;

	protected GoogleHealthTaskManagerSupport(
		String type,
		GoogleHealthCredentialsManager credentialsManager,
		Class<T> taskClass
	) {
		super(type, credentialsManager);
		this.taskClass = taskClass;
	}

	@Override
	public @Nullable Command execute(Task task, OAuthCredentials credentials) {
		Token token = Objects.requireNonNull(credentials.getToken());
		if (credentials.isExpired()) {
			reauthorize(credentials);
		}
		T typed = task.as(taskClass);
		List<Event> events = createEvents(typed, credentials);
		return createCommand(typed, credentials, events, token);
	}

	protected abstract List<Event> createEvents(T task, OAuthCredentials credentials);

	/** Fetches every page of {@code resource} from the task's marker until now. */
	protected List<Event> paginate(
		OAuthCredentials credentials,
		T task,
		String resource,
		Function<ObjectNode, List<Event>> parser
	) {
		String startTime = Objects.requireNonNull(task.getFrom(), "task has no marker").toString();
		String endTime = DateTime.now(DateTimeZone.UTC).toString();
		List<Event> events = new ArrayList<>();
		String pageToken = null;
		do {
			var request = new OAuthRequest(Verb.GET, BASE_URL + resource);
			request.addQuerystringParameter("startTime", startTime);
			request.addQuerystringParameter("endTime", endTime);
			if (pageToken != null) {
				request.addQuerystringParameter("pageToken", pageToken);
			}
			ObjectNode page = parseObject(send(request, credentials));
			events.addAll(parser.apply(page));
			pageToken = page.path("nextPageToken").textValue();
		} while (pageToken != null && !pageToken.isEmpty());
		return events;
	}

	protected static DateTimeZone timezone(ObjectNode settings) {
		return DateTimeZone.forID(MoreObjects.firstNonNull(settings.path("timezone").textValue(), "UTC"));
	}

	protected static String marker(ObjectNode settings, DateTimeZone zone) {
		return DateTime.parse(settings.path("marker").textValue()).withZoneRetainFields(zone).toString();
	}

	protected static String tag(ObjectNode settings, String defaultTag) {
		return MoreObjects.firstNonNull(settings.path("tag").textValue(), defaultTag);
	}

	private Command createCommand(Task task, OAuthCredentials credentials, List<Event> events, Token expiredToken) {
		var command = new CompoundCommand(
			task.getPrincipal(),
			"ran " + getType() + " task",
			"reverted " + getType() + " task"
		);
		command.add(
			UpdateTaskCommand.builder(task)
				.set(Task.COMPLETED, task.getCompleted(), DateTime.now(DateTimeZone.UTC))
				.set(Task.STATUS, task.getStatus(), Task.Status.SUCCESS)
				.set(Task.MARKER, task.getMarker(), events.isEmpty() ? task.getMarker() : getMarker(events))
				.set(Task.UNDO, task.getUndoId(), command.getId())
				.build()
		);
		if (!Objects.equals(credentials.getToken(), expiredToken)) {
			command.add(
				UpdateCredentialsCommand.builder(credentials)
					.with(Credentials.CREDENTIALS)
					.set(OAuthCredentials.TOKEN, expiredToken, credentials.getToken())
					.build()
			);
		}
		if (!events.isEmpty()) {
			command.add(new CreateEventsCommand(task.getPrincipal(), task.getBucketId(), events));
		}
		return command;
	}

	private static @Nullable String getMarker(Iterable<Event> events) {
		DateTime latest = null;
		for (Event event : events) {
			ImmutableList<DateTime> timestamps = event.getValues(Event.TIMESTAMP);
			if (timestamps.isEmpty()) {
				continue;
			}
			DateTime end = Objects.requireNonNull(Ordering.natural().max(timestamps));
			if (latest == null || end.isAfter(latest)) {
				latest = end;
			}
		}
		return latest != null ? latest.plusMillis(1).toString() : null;
	}
}
